package moe.ouom.neriplayer.platform.scrobble

import kotlinx.coroutines.runBlocking
import moe.ouom.neriplayer.data.model.SongItem
import moe.ouom.neriplayer.data.model.music.MusicPlatform
import moe.ouom.neriplayer.platform.netease.api.client.NeteaseClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NeteaseLocalSongMatcherTest {

    @Test
    fun `returns null without network calls when duration is non positive`() = runBlocking {
        val requests = mutableListOf<Request>()
        val matcher = NeteaseLocalSongMatcher(clientFor(requests) { """{"code":200}""" })

        val result = matcher.matchLocalSong(
            localSong(
                name = "晴天",
                artist = "周杰伦",
                album = "叶惠美",
                durationMs = 0L
            )
        )

        assertNull(result)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `returns null without network calls when fewer than two dimensions exist`() = runBlocking {
        val requests = mutableListOf<Request>()
        val matcher = NeteaseLocalSongMatcher(clientFor(requests) { """{"code":200}""" })

        val result = matcher.matchLocalSong(
            localSong(
                name = "晴天",
                artist = "",
                album = "",
                durationMs = 269_000L
            )
        )

        assertNull(result)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `verifies existing netease matchedSongId via detail without calling search`() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = clientFor(requests) { path ->
            if (path.contains("song/detail")) {
                """{"code":200,"songs":[{"id":186016,"name":"晴天","dt":269400,"ar":[{"name":"周杰伦"}],"al":{"name":"叶惠美"}}]}"""
            } else {
                error("Unexpected path: $path")
            }
        }
        val matcher = NeteaseLocalSongMatcher(client)

        val result = matcher.matchLocalSong(
            localSong(
                name = "晴天",
                artist = "周杰伦",
                album = "叶惠美",
                durationMs = 269_000L,
                matchedLyricSource = MusicPlatform.CLOUD_MUSIC,
                matchedSongId = "186016"
            )
        )

        assertEquals(186016L, result)
        assertEquals(listOf("/weapi/v3/song/detail"), requests.map { it.url.encodedPath })
    }

    @Test
    fun `falls back to search on detail mismatch and respects version and duration guards`() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = clientFor(requests) { path ->
            if (path.contains("song/detail")) {
                """{"code":200,"songs":[{"id":999,"name":"晴天","dt":260000,"ar":[{"name":"周杰伦"}],"al":{"name":"叶惠美"}}]}"""
            } else {
                """
                {
                  "code": 200,
                  "result": {
                    "songs": [
                      {"id": 1001, "name": "晴天 (Live)", "dt": 269000, "ar": [{"name": "周杰伦"}], "al": {"name": "叶惠美"}},
                      {"id": 1002, "name": "晴天", "dt": 265500, "ar": [{"name": "周杰伦"}], "al": {"name": "叶惠美"}},
                      {"id": 1003, "name": "晴天", "dt": 270500, "ar": [{"name": "周杰伦"}], "al": {"name": "叶惠美"}}
                    ]
                  }
                }
                """.trimIndent()
            }
        }
        val matcher = NeteaseLocalSongMatcher(client)

        val result = matcher.matchLocalSong(
            localSong(
                name = "晴天",
                artist = "周杰伦",
                album = "叶惠美",
                durationMs = 269_000L,
                matchedLyricSource = MusicPlatform.CLOUD_MUSIC,
                matchedSongId = "999"
            )
        )

        assertEquals(1003L, result)
        assertTrue(requests.first().url.encodedPath.contains("song/detail"))
        assertTrue(requests.drop(1).any { it.url.encodedPath.contains("search") })
    }

    @Test
    fun `matches traditional Chinese and kana variants and caches hits and misses`() = runBlocking {
        val requests = mutableListOf<Request>()
        val hitSong = localSong(
            name = "テスト (feat. Guest)",
            artist = "周杰倫",
            album = "葉惠美",
            durationMs = 269_000L
        )
        val missSong = localSong(
            name = "Missing Song",
            artist = "Unknown Track Artist",
            album = "Missing Album",
            durationMs = 210_000L
        )
        val client = clientFor(requests) {
            if (requests.size == 1) {
                """{"code":200,"result":{"songs":[{"id":555,"name":"てすと","dt":269800,"ar":[{"name":"周杰伦"}],"al":{"name":"叶惠美"}}]}}"""
            } else {
                """{"code":200,"result":{"songs":[]}}"""
            }
        }
        val matcher = NeteaseLocalSongMatcher(client)

        assertEquals(555L, matcher.matchLocalSong(hitSong))
        assertEquals(555L, matcher.matchLocalSong(hitSong))
        assertEquals(1, requests.size)

        assertNull(matcher.matchLocalSong(missSong))
        val countAfterFirstMiss = requests.size
        assertTrue(countAfterFirstMiss > 1)
        assertNull(matcher.matchLocalSong(missSong))
        assertEquals(countAfterFirstMiss, requests.size)
    }

    private fun clientFor(
        requests: MutableList<Request>,
        responder: (path: String) -> String
    ): NeteaseClient {
        val client = NeteaseClient { error("Comment token is outside this test") }
        client.sessionStoreForTest().currentSession().setOkHttpClientForTest(
            OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                requests += request
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(responder(request.url.encodedPath).toResponseBody("application/json".toMediaType()))
                    .build()
            }.build()
        )
        return client
    }

    private fun localSong(
        name: String,
        artist: String,
        album: String,
        durationMs: Long,
        matchedLyricSource: MusicPlatform? = null,
        matchedSongId: String? = null
    ): SongItem = SongItem(
        id = 1L,
        name = name,
        artist = artist,
        album = album,
        albumId = 0L,
        durationMs = durationMs,
        coverUrl = null,
        matchedLyricSource = matchedLyricSource,
        matchedSongId = matchedSongId
    )
}
