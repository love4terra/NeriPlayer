package moe.ouom.neriplayer.platform.gdmusic

import moe.ouom.neriplayer.data.model.netease.playback.GdMusicServiceLine
import moe.ouom.neriplayer.data.model.netease.playback.GdMusicServiceLinePreferencePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GdMusicWebDigestTest {
    private fun scriptWithConstant(standard: IntArray, index: Int, value: Int): String =
        buildString {
            for (i in standard.indices) {
                if (i > 0) append('\n')
                append("f(a,b,c,d,e,s,")
                append(if (i == index) value else standard[i])
                append(");")
            }
        }

    @Test
    fun `adapted md5 and standard md5 match their known vectors`() {
        assertEquals(
            "1634c1657af051dbb717ee86ac4bb7c2",
            GdMusicWebDigest.digest("abc")
        )
        assertEquals(
            "900150983cd24fb0d6963f7d28e17f72",
            GdMusicWebDigest.digest("abc", GdMusicWebDigest.standardConstants())
        )
    }

    @Test
    fun `domestic and international signatures match recorded site vectors`() {
        assertEquals(
            "F821BB10",
            GdMusicWebDigest.signature(
                "186016", "music.gdstudio.org", "2026.11.22", 1_700_000_000L
            )
        )
        assertEquals(
            "59EEACA8",
            GdMusicWebDigest.signature(
                "186016", "music.gdstudio.xyz", "2026.11.22", 1_700_000_000L
            )
        )
    }

    @Test
    fun `site encode percent-encodes like the site urlEncode`() {
        assertEquals(
            "%E6%99%B4%E5%A4%A9%21%27%28%29%2A~%20a",
            GdMusicWebDigest.encodeComponent("晴天!'()*~ a")
        )
        assertEquals(
            "%E6%99%B4%E5%A4%A9%20%E5%91%A8%E6%9D%B0%E4%BC%A6",
            GdMusicWebDigest.encodeComponent("晴天 周杰伦")
        )
        assertEquals("abc-_.~", GdMusicWebDigest.encodeComponent("abc-_.~"))
    }

    @Test
    fun `learns one replaced md5 constant from a checksum-shaped script`() {
        val standard = GdMusicWebDigest.standardConstants()
        val learned = GdMusicWebDigest.learnConstantsFromScript(
            scriptWithConstant(standard, 59, 0xaeac5804.toInt())
        )
        assertNotNull(learned)
        assertEquals(0xaeac5804.toInt(), learned!![59])

        val future = GdMusicWebDigest.learnConstantsFromScript(
            scriptWithConstant(standard, 59, 12345)
        )
        assertNotNull(future)
        assertEquals(12345, future!![59])
        assertEquals(
            "2E23BA81",
            GdMusicWebDigest.signature(
                "186016", "music.gdstudio.org", "2026.11.22", 1_700_000_000L, future
            )
        )
    }

    @Test
    fun `learn returns standard constants for an unmodified checksum script and null for junk`() {
        val standard = GdMusicWebDigest.standardConstants()
        val unchanged = GdMusicWebDigest.learnConstantsFromScript(scriptWithConstant(standard, 0, standard[0]))
        assertNotNull(unchanged)
        assertEquals(standard.toList(), unchanged!!.toList())
        assertNull(GdMusicWebDigest.learnConstantsFromScript("not a checksum script"))
        assertNull(GdMusicWebDigest.learnConstantsFromScript(""))
    }

    @Test
    fun `service line policy defaults to developer api and normalizes web aliases`() {
        assertEquals("api", GdMusicServiceLinePreferencePolicy.normalize(null))
        assertEquals(
            GdMusicServiceLine.DOMESTIC_WEB,
            GdMusicServiceLinePreferencePolicy.fromStorage("domestic_web")
        )
        assertEquals(
            GdMusicServiceLine.INTERNATIONAL_WEB,
            GdMusicServiceLinePreferencePolicy.fromStorage("international")
        )
        assertEquals(GdMusicServiceLine.DEVELOPER_API, GdMusicServiceLinePreferencePolicy.fromStorage("other"))
        assertEquals("gd_web_domestic_v1", GdMusicServiceLine.DOMESTIC_WEB.cacheNamespace())
        assertEquals("", GdMusicServiceLine.DEVELOPER_API.cacheNamespace())
    }
}
