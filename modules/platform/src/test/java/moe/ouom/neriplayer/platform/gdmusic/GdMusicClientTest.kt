package moe.ouom.neriplayer.platform.gdmusic

import kotlinx.coroutines.test.runTest
import moe.ouom.neriplayer.data.model.netease.playback.GdMusicServiceLine
import moe.ouom.neriplayer.platform.gdmusic.GdMusicRateLimiter.RequestTier
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class GdMusicClientTest {

    private fun jsonResponse(request: Request, code: Int, body: String, retryAfter: String? = null): Response {
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "ERR")
            .body(body.toResponseBody("application/json".toMediaType()))
        if (retryAfter != null) {
            builder.header("Retry-After", retryAfter)
        }
        return builder.build()
    }

    @Test
    fun `direct netease request attaches gdstudio headers and upgrades netease cdn url to https`() = runTest {
        val captured = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            captured += request
            jsonResponse(
                request,
                200,
                """{"url":"http://m701.music.126.net/2026/track.mp3","br":320,"size":10485760}"""
            )
        }.build()

        val gdClient = GdMusicClient(client)
        val resolved = gdClient.resolveNeteaseUrl(
            songId = 186016L,
            title = "晴天",
            artist = "周杰伦",
            durationMs = 269_000L,
            preferredQuality = "exhigh"
        )

        assertNotNull(resolved)
        assertEquals("https://m701.music.126.net/2026/track.mp3", resolved!!.url)
        assertEquals("netease", resolved.source)
        assertEquals(320, resolved.actualBitrate)
        assertEquals("exhigh", resolved.qualityLevel)
        assertEquals(GdMusicClient.NETEASE_MEDIA_REFERER, resolved.headers["Referer"])
        assertEquals(1, captured.size)
        assertEquals(GdMusicClient.DEFAULT_REFERER, captured[0].header("Referer"))
        assertEquals("netease", captured[0].url.queryParameter("source"))
        assertEquals("320", captured[0].url.queryParameter("br"))

        val cached = gdClient.resolveNeteaseUrl(
            songId = 186016L,
            title = "晴天",
            artist = "周杰伦",
            preferredQuality = "exhigh"
        )
        assertEquals(resolved, cached)
        assertEquals(1, captured.size)
    }

    @Test
    fun `cascades bitrates and falls back to joox match when direct netease url is unavailable`() = runTest {
        val requestedCalls = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val types = request.url.queryParameter("types")
            val source = request.url.queryParameter("source")
            val br = request.url.queryParameter("br")
            requestedCalls += "$types:$source:$br"
            val body = when {
                types == "url" && source == "netease" -> """{"url":""}"""
                types == "search" && source == "joox" ->
                    """[{"id":"jx-100","name":"晴天 (Live)","artist":["周杰伦"]},{"id":"jx-200","name":"晴天","artist":["周杰倫"]}]"""
                types == "url" && source == "joox" && request.url.queryParameter("id") == "jx-200" && br == "320" ->
                    """{"url":"https://joox-cdn.example.com/qingtian.mp3","br":320,"size":8888888}"""
                else -> """{"url":""}"""
            }
            jsonResponse(request, 200, body)
        }.build()

        val gdClient = GdMusicClient(client)
        val resolved = gdClient.resolveNeteaseUrl(
            songId = 186016L,
            title = "晴天",
            artist = "周杰伦",
            preferredQuality = "lossless",
            allowJooxFallback = true
        )

        assertNotNull(resolved)
        assertEquals("https://joox-cdn.example.com/qingtian.mp3", resolved!!.url)
        assertEquals("joox", resolved.source)
        assertTrue(resolved.headers.isEmpty())
        assertEquals(
            listOf(
                "url:netease:999",
                "url:netease:320",
                "url:netease:192",
                "search:joox:null",
                "url:joox:320"
            ),
            requestedCalls
        )
    }

    @Test
    fun `rate limiter enforces 429 cooldown prefetch ceiling and 5 minute window`() = runTest {
        var nowMs = 1_000_000L
        val limiter = GdMusicRateLimiter(clockMs = { nowMs })

        val client = OkHttpClient.Builder().addInterceptor { chain ->
            jsonResponse(chain.request(), 429, """{"error":"rate limit"}""", retryAfter = "20")
        }.build()
        val gdClient = GdMusicClient(client, rateLimiter = limiter)

        val blocked = gdClient.resolveNeteaseUrl(
            songId = 100L,
            title = "稻香",
            artist = "周杰伦",
            preferredQuality = "exhigh"
        )
        assertNull(blocked)
        assertTrue(limiter.isInCooldown())
        assertFalse(limiter.tryAcquireSlot(RequestTier.PRIMARY))

        nowMs += 20_000L
        assertFalse(limiter.isInCooldown())

        val remainingPrefetch = limiter.remainingWindowSlots(RequestTier.PREFETCH)
        assertEquals(GdMusicRateLimiter.PREFETCH_CEILING - 1, remainingPrefetch)
        repeat(remainingPrefetch) {
            assertTrue(limiter.tryAcquireSlot(RequestTier.PREFETCH))
        }
        assertFalse(limiter.tryAcquireSlot(RequestTier.PREFETCH))
        assertTrue(limiter.tryAcquireSlot(RequestTier.SECONDARY_FALLBACK))

        nowMs += GdMusicRateLimiter.WINDOW_MS + 1L
        assertEquals(GdMusicRateLimiter.MAX_CALLS_PER_WINDOW, limiter.remainingWindowSlots(RequestTier.PRIMARY))
    }

    @Test
    fun `domestic web line signs requests and caches the site metadata`() = runTest {
        val captured = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            captured += request
            when (request.url.encodedPath) {
                "/js/player.js" -> jsonResponse(request, 200, """var mkPlayer={api:"api.php",version:"2026.11.22"};""")
                "/time" -> jsonResponse(request, 200, "1700000000")
                "/api.php" -> jsonResponse(
                    request,
                    200,
                    """{"url":"https://m1.music.126.net/web.mp3","br":320,"size":1024}"""
                )
                else -> error("Unexpected path: ${request.url}")
            }
        }.build()

        val gdClient = GdMusicClient(
            okHttpClient = client,
            serviceLineProvider = { GdMusicServiceLine.DOMESTIC_WEB },
            clockMs = { 1_700_000_000_000L }
        )
        val resolved = gdClient.resolveNeteaseUrl(
            songId = 186016L,
            title = "晴天",
            artist = "周杰伦",
            durationMs = 269_000L,
            preferredQuality = "exhigh"
        )

        assertNotNull(resolved)
        assertEquals("https://m1.music.126.net/web.mp3", resolved!!.url)
        assertEquals(listOf("/js/player.js", "/time", "/api.php"), captured.map { it.url.encodedPath })
        val api = captured.single { it.url.encodedPath == "/api.php" }
        assertEquals("music.gdstudio.org", api.url.host)
        assertEquals("url", api.url.queryParameter("types"))
        assertEquals("netease", api.url.queryParameter("source"))
        assertEquals("186016", api.url.queryParameter("id"))
        assertEquals("320", api.url.queryParameter("br"))
        assertEquals("F821BB10", api.url.queryParameter("s"))
        assertEquals("https://music.gdstudio.org/", api.header("Referer"))

        gdClient.resolveNeteaseUrl(186016L, "晴天", "周杰伦", 269_000L, "exhigh")
        assertEquals(3, captured.size)
        gdClient.resolveNeteaseUrl(186017L, "晴天 2", "周杰伦", 269_000L, "exhigh")
        assertEquals(4, captured.size)
        assertEquals(1, captured.count { it.url.encodedPath == "/js/player.js" })
    }

    @Test
    fun `international web line uses its own host and signature`() = runTest {
        val captured = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            captured += request
            val body = when (request.url.encodedPath) {
                "/js/player.js" -> """var mkPlayer={version:"2026.11.22"};"""
                "/time" -> "1700000000"
                "/api.php" -> """{"url":"https://m1.music.126.net/intl.flac","br":999}"""
                else -> error("Unexpected path: ${request.url}")
            }
            jsonResponse(request, 200, body)
        }.build()
        val gdClient = GdMusicClient(
            okHttpClient = client,
            serviceLineProvider = { GdMusicServiceLine.INTERNATIONAL_WEB },
            clockMs = { 1_700_000_000_000L }
        )

        val resolved = gdClient.resolveNeteaseUrl(186016L, "晴天", "周杰伦", 269_000L, "lossless")

        assertNotNull(resolved)
        val api = captured.single { it.url.encodedPath == "/api.php" }
        assertEquals("music.gdstudio.xyz", api.url.host)
        assertEquals("999", api.url.queryParameter("br"))
        assertEquals("59EEACA8", api.url.queryParameter("s"))
        assertEquals("https://music.gdstudio.xyz/", api.header("Referer"))
    }

    @Test
    fun `web line refreshes site metadata once after 401 and adapts to a changed checksum script`() = runTest {
        val standard = GdMusicWebDigest.standardConstants()
        val checksumScript = buildString {
            for (i in standard.indices) {
                if (i > 0) append('\n')
                append("f(a,b,c,d,e,s,")
                append(if (i == 59) 12345 else standard[i])
                append(");")
            }
        }
        var apiCalls = 0
        var playerCalls = 0
        var timeCalls = 0
        var checksumCalls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            when (request.url.encodedPath) {
                "/js/player.js" -> {
                    playerCalls++
                    jsonResponse(request, 200, """var mkPlayer={version:"2026.11.22"};""")
                }
                "/time" -> {
                    timeCalls++
                    jsonResponse(request, 200, "1700000000")
                }
                "/js/crc32.min.js" -> {
                    checksumCalls++
                    jsonResponse(request, 200, checksumScript)
                }
                "/api.php" -> {
                    apiCalls++
                    if (request.url.queryParameter("s") == "2E23BA81") {
                        jsonResponse(request, 200, """{"url":"https://m1.music.126.net/adapted.mp3","br":320,"size":1024}""")
                    } else {
                        jsonResponse(request, 401, """{"error":"invalid signature"}""")
                    }
                }
                else -> error("Unexpected path: ${request.url}")
            }
        }.build()
        val gdClient = GdMusicClient(
            okHttpClient = client,
            serviceLineProvider = { GdMusicServiceLine.DOMESTIC_WEB },
            clockMs = { 1_700_000_000_000L }
        )

        val resolved = gdClient.resolveNeteaseUrl(186016L, "晴天", "周杰伦", 269_000L, "exhigh")

        assertNotNull(resolved)
        assertEquals("https://m1.music.126.net/adapted.mp3", resolved!!.url)
        assertEquals(3, apiCalls)
        assertEquals(2, playerCalls)
        assertEquals(2, timeCalls)
        assertEquals(1, checksumCalls)
    }

    @Test
    fun `cloudflare 403 switches a web line to WebView for the rest of the run`() = runTest {
        var apiViaOkHttp = 0
        val fetchedUrls = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            when (request.url.encodedPath) {
                "/js/player.js" -> jsonResponse(request, 200, """var mkPlayer={version:"2026.11.22"};""")
                "/time" -> jsonResponse(request, 200, "1700000000")
                "/api.php" -> {
                    apiViaOkHttp++
                    jsonResponse(request, 403, "<html>Just a moment...</html>")
                }
                else -> error("Unexpected path: ${request.url}")
            }
        }.build()
        val gdClient = GdMusicClient(
            okHttpClient = client,
            serviceLineProvider = { GdMusicServiceLine.DOMESTIC_WEB },
            clockMs = { 1_700_000_000_000L },
            webFetcher = object : GdMusicWebFetcher {
                override suspend fun fetch(url: String): GdMusicWebFetchResult {
                    fetchedUrls += url
                    return GdMusicWebFetchResult(
                        200,
                        """{"url":"https://m1.music.126.net/from-webview.mp3","br":320,"size":1024}"""
                    )
                }
            }
        )

        val first = gdClient.resolveNeteaseUrl(186016L, "晴天", "周杰伦", 269_000L, "exhigh")
        assertNotNull(first)
        assertEquals("https://m1.music.126.net/from-webview.mp3", first!!.url)
        assertEquals(1, apiViaOkHttp)
        assertEquals(1, fetchedUrls.size)
        assertEquals("/api.php", URI(fetchedUrls.single()).path)
        assertTrue(fetchedUrls.single().contains("s="))

        val second = gdClient.resolveNeteaseUrl(186017L, "晴天 2", "周杰伦", 269_000L, "exhigh")
        assertNotNull(second)
        assertEquals("https://m1.music.126.net/from-webview.mp3", second!!.url)
        assertEquals(1, apiViaOkHttp)
        assertEquals(2, fetchedUrls.size)
        assertTrue(fetchedUrls.last().contains("id=186017"))
    }

    @Test
    fun `webview fallback also carries the site metadata requests after Cloudflare 403`() = runTest {
        val okHttpPaths = mutableListOf<String>()
        val fetchedPaths = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            okHttpPaths += request.url.encodedPath
            when (request.url.encodedPath) {
                "/js/player.js" -> jsonResponse(request, 403, "<html>Verify you are human</html>")
                else -> error("Unexpected path: ${request.url}")
            }
        }.build()
        val gdClient = GdMusicClient(
            okHttpClient = client,
            serviceLineProvider = { GdMusicServiceLine.INTERNATIONAL_WEB },
            clockMs = { 1_700_000_000_000L },
            webFetcher = object : GdMusicWebFetcher {
                override suspend fun fetch(url: String): GdMusicWebFetchResult {
                    val path = URI(url).path
                    fetchedPaths += path
                    val body = when (path) {
                        "/js/player.js" -> """var mkPlayer={version:"2026.11.22"};"""
                        "/time" -> "1700000000"
                        "/api.php" -> """{"url":"https://m1.music.126.net/intl-webview.mp3","br":320,"size":1024}"""
                        else -> error("Unexpected WebView path: ${path}")
                    }
                    return GdMusicWebFetchResult(200, body)
                }
            }
        )

        val resolved = gdClient.resolveNeteaseUrl(186016L, "晴天", "周杰伦", 269_000L, "exhigh")

        assertNotNull(resolved)
        assertEquals("https://m1.music.126.net/intl-webview.mp3", resolved!!.url)
        assertEquals(listOf("/js/player.js"), okHttpPaths)
        assertEquals(listOf("/js/player.js", "/time", "/api.php"), fetchedPaths)
        assertTrue(fetchedPaths.last() == "/api.php")
    }
}
