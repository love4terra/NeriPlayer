package moe.ouom.neriplayer.core.player.url

import moe.ouom.neriplayer.core.player.PlayerManager
import moe.ouom.neriplayer.core.player.media.PlaybackMediaItemFactory
import moe.ouom.neriplayer.data.model.netease.playback.GdMusicServiceLine
import moe.ouom.neriplayer.data.model.netease.playback.NeteaseAudioSourcePreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PlayerManagerNeteaseCacheKeyTest {

    @Test
    fun fallbackNamespaceDoesNotReuseLegacyNeteaseCache() {
        val legacyKey = PlayerManager.buildNeteasePlaybackCacheKey(
            songId = 123L,
            preferredQuality = "exhigh",
            useFallbackNamespace = false
        )
        val fallbackKey = PlayerManager.buildNeteasePlaybackCacheKey(
            songId = 123L,
            preferredQuality = "exhigh",
            useFallbackNamespace = true
        )

        assertEquals("netease-123-exhigh", legacyKey)
        assertEquals("netease-123-exhigh-fallback-v1", fallbackKey)
        assertNotEquals(legacyKey, fallbackKey)
    }

    @Test
    fun blankQualityUsesStableDefaultInBothNamespaces() {
        assertEquals(
            "netease-123-exhigh",
            PlayerManager.buildNeteasePlaybackCacheKey(
                songId = 123L,
                preferredQuality = "   ",
                useFallbackNamespace = false
            )
        )
        assertEquals(
            "netease-123-exhigh-fallback-v1",
            PlayerManager.buildNeteasePlaybackCacheKey(
                songId = 123L,
                preferredQuality = "   ",
                useFallbackNamespace = true
            )
        )
    }

    @Test
    fun previewCacheKeyDoesNotReusePlaybackCacheNamespaces() {
        val previewKey = PlayerManager.buildNeteasePreviewCacheKey(
            songId = 123L,
            preferredQuality = "exhigh"
        )

        assertEquals("netease-preview-v1-123-exhigh", previewKey)
        assertNotEquals(
            previewKey,
            PlayerManager.buildNeteasePlaybackCacheKey(
                songId = 123L,
                preferredQuality = "exhigh",
                useFallbackNamespace = false
            )
        )
        assertNotEquals(
            previewKey,
            PlayerManager.buildNeteasePlaybackCacheKey(
                songId = 123L,
                preferredQuality = "exhigh",
                useFallbackNamespace = true
            )
        )
    }

    @Test
    fun gdMusicSourceAndServiceLineNamespacesIsolatePlaybackCaches() {
        val keys = NeteaseAudioSourcePreference.entries.map { pref ->
            PlaybackMediaItemFactory.neteaseCacheKey(
                songId = 123L,
                preferredQuality = "exhigh",
                useFallbackNamespace = false,
                sourceNamespace = pref.cacheNamespace()
            )
        }

        assertEquals(keys.size, keys.toSet().size)
        assertEquals("netease-123-exhigh-gd_first_v1", keys[NeteaseAudioSourcePreference.GD_MUSIC_FIRST.ordinal])
        assertEquals("netease-123-exhigh", keys[NeteaseAudioSourcePreference.OFFICIAL_ONLY.ordinal])

        val domestic = NeteaseAudioSourcePreference.GD_MUSIC_FIRST.cacheNamespace(GdMusicServiceLine.DOMESTIC_WEB)
        val international = NeteaseAudioSourcePreference.GD_MUSIC_FIRST.cacheNamespace(GdMusicServiceLine.INTERNATIONAL_WEB)
        val api = NeteaseAudioSourcePreference.GD_MUSIC_FIRST.cacheNamespace(GdMusicServiceLine.DEVELOPER_API)

        assertEquals("gd_first_v1", api)
        assertEquals("gd_first_v1-gd_web_domestic_v1", domestic)
        assertEquals("gd_first_v1-gd_web_international_v1", international)
        assertEquals("", NeteaseAudioSourcePreference.OFFICIAL_ONLY.cacheNamespace(GdMusicServiceLine.DOMESTIC_WEB))
        assertNotEquals(
            PlaybackMediaItemFactory.neteaseCacheKey(123L, "exhigh", false, domestic),
            PlaybackMediaItemFactory.neteaseCacheKey(123L, "exhigh", false, international)
        )
    }
}
