package moe.ouom.neriplayer.ui.viewmodel.tab

import kotlinx.coroutines.test.runTest
import moe.ouom.neriplayer.platform.netease.api.client.NeteaseClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class NeteaseExploreRepositoryTest {

    @Test
    fun `daily resource requires login when signed out and parses when signed in`() = runTest {
        val client = mock(NeteaseClient::class.java)

        val signedOut = loadNeteaseExplorePlaylistPage(
            client = client,
            tag = NeteaseExplorePlaylistTag.DAILY_RESOURCE,
            hasLogin = false
        )
        assertTrue(signedOut.requiresLogin)
        assertTrue(signedOut.playlists.isEmpty())

        `when`(client.getDailyRecommendedPlaylists()).thenReturn(
            """{"code":200,"recommend":[{"id":101,"name":"每日歌单","coverImgUrl":"http://p1.music.126.net/a.jpg","playcount":99,"songCount":20}]}"""
        )
        val signedIn = loadNeteaseExplorePlaylistPage(
            client = client,
            tag = NeteaseExplorePlaylistTag.DAILY_RESOURCE,
            hasLogin = true
        )
        assertFalse(signedIn.requiresLogin)
        assertEquals(listOf(101L), signedIn.playlists.map { it.id })
        assertEquals("https://p1.music.126.net/a.jpg", signedIn.playlists.single().picUrl)
    }

    @Test
    fun `personalized playlists fall back to anonymous request on 301 when signed in`() = runTest {
        val client = mock(NeteaseClient::class.java)
        `when`(client.getRecommendedPlaylists(limit = NETEASE_EXPLORE_PAGE_SIZE, usePersistedCookies = true))
            .thenReturn("""{"code":301}""")
        `when`(client.getRecommendedPlaylists(limit = NETEASE_EXPLORE_PAGE_SIZE, usePersistedCookies = false))
            .thenReturn("""{"code":200,"result":[{"id":202,"name":"匿名推荐","picUrl":"https://p1.music.126.net/b.jpg"}]}""")

        val page = loadNeteaseExplorePlaylistPage(
            client = client,
            tag = NeteaseExplorePlaylistTag.PERSONALIZED,
            hasLogin = true
        )

        assertEquals(listOf(202L), page.playlists.map { it.id })
        verify(client).getRecommendedPlaylists(limit = NETEASE_EXPLORE_PAGE_SIZE, usePersistedCookies = false)
    }

    @Test
    fun `high quality hot and acg playlist tags expose pagination cursors`() = runTest {
        val client = mock(NeteaseClient::class.java)
        `when`(client.getHighQualityPlaylistsCancellable(cat = "全部", limit = NETEASE_EXPLORE_HIGH_QUALITY_LIMIT, before = 0L))
            .thenReturn("""{"code":200,"more":true,"lasttime":1700001234,"playlists":[{"id":301,"name":"精品 1"}]}""")
        `when`(client.getTopPlaylistsCancellable(cat = "全部", order = "hot", limit = NETEASE_EXPLORE_PAGE_SIZE, offset = 0, usePersistedCookies = false))
            .thenReturn("""{"code":200,"more":true,"total":60,"playlists":[{"id":401,"name":"热门 1"}]}""")
        `when`(client.getTopPlaylistsCancellable(cat = "ACG", order = "hot", limit = NETEASE_EXPLORE_PAGE_SIZE, offset = 30, usePersistedCookies = true))
            .thenReturn("""{"code":200,"more":false,"total":31,"playlists":[{"id":501,"name":"ACG 末页"}]}""")

        val hq = loadNeteaseExplorePlaylistPage(client, NeteaseExplorePlaylistTag.HIGH_QUALITY, hasLogin = false)
        assertTrue(hq.hasMore)
        assertEquals(1700001234L, hq.nextLastTime)

        val hot = loadNeteaseExplorePlaylistPage(client, NeteaseExplorePlaylistTag.HOT_PLAYLISTS, hasLogin = false, offset = 0)
        assertTrue(hot.hasMore)
        assertEquals(1, hot.nextOffset)

        val acgLast = loadNeteaseExplorePlaylistPage(client, NeteaseExplorePlaylistTag.ACG_PLAYLISTS, hasLogin = true, offset = 30)
        assertFalse(acgLast.hasMore)
        assertEquals(listOf(501L), acgLast.playlists.map { it.id })
    }

    @Test
    fun `toplist directory uses v2 groups and falls back cleanly to legacy toplist detail`() = runTest {
        val client = mock(NeteaseClient::class.java)
        `when`(client.getToplistDetailV2()).thenReturn(
            """{"code":200,"data":[{"categoryCode":"OFFICIAL","name":"官方榜","list":[{"id":19723756,"name":"飙升榜"}]}]}"""
        )

        val v2 = loadNeteaseToplistDirectory(client, fallbackGroupName = "全部榜单")
        assertEquals(listOf("官方榜"), v2.map { it.name })

        `when`(client.getToplistDetailV2()).thenReturn("""{"code":500}""")
        `when`(client.getToplistDetail()).thenReturn(
            """{"code":200,"list":[{"id":3778678,"name":"热歌榜"}]}"""
        )

        val fallback = loadNeteaseToplistDirectory(client, fallbackGroupName = "All Charts")
        assertEquals(listOf("All Charts"), fallback.map { it.name })
        assertEquals(3778678L, fallback.single().charts.single().id)
    }
}
