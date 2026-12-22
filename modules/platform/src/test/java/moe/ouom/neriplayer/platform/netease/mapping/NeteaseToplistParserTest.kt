package moe.ouom.neriplayer.platform.netease.mapping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NeteaseToplistParserTest {

    @Test
    fun `parseToplistGroups parses v2 groups skips promo entries without id and upgrades covers`() {
        val raw = """
            {
              "code": 200,
              "data": [
                {
                  "categoryCode": "OFFICIAL",
                  "name": "官方榜",
                  "list": [
                    {
                      "id": 19723756,
                      "name": "飙升榜",
                      "coverUrl": "http://p1.music.126.net/soar.jpg",
                      "updateFrequency": "每天更新",
                      "description": "飙升歌曲",
                      "trackCount": 100
                    },
                    {
                      "id": 0,
                      "name": "实体专辑促销活动",
                      "coverUrl": "http://p1.music.126.net/promo.jpg"
                    }
                  ]
                },
                {
                  "categoryCode": "PROMO_ONLY",
                  "name": "空分组",
                  "list": [
                    {
                      "id": 0,
                      "name": "无 ID 推广"
                    }
                  ]
                },
                {
                  "categoryCode": "MUSIC_STYLE",
                  "name": "曲风榜",
                  "list": [
                    {
                      "id": 71385702,
                      "name": "云音乐ACG榜",
                      "coverImgUrl": "//p2.music.126.net/acg.jpg",
                      "updateFrequency": "每周四更新"
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val groups = NeteaseToplistParser.parseToplistGroups(raw)

        assertEquals(2, groups.size)
        assertEquals("OFFICIAL", groups[0].categoryCode)
        assertEquals("官方榜", groups[0].name)
        assertEquals(1, groups[0].charts.size)
        assertEquals(19723756L, groups[0].charts.single().id)
        assertEquals("https://p1.music.126.net/soar.jpg", groups[0].charts.single().coverUrl)
        assertEquals("每天更新", groups[0].charts.single().updateFrequency)
        assertEquals(100, groups[0].charts.single().trackCount)

        assertEquals("曲风榜", groups[1].name)
        assertEquals(71385702L, groups[1].charts.single().id)
        assertEquals("https://p2.music.126.net/acg.jpg", groups[1].charts.single().coverUrl)
    }

    @Test
    fun `parseToplistGroups falls back to legacy flat list with custom fallback group name`() {
        val legacyRaw = """
            {
              "code": 200,
              "list": [
                {
                  "id": 3778678,
                  "name": "热歌榜",
                  "coverImgUrl": "http://p1.music.126.net/hot.jpg",
                  "updateFrequency": "每周四更新",
                  "trackCount": 200
                }
              ]
            }
        """.trimIndent()

        val groups = NeteaseToplistParser.parseToplistGroups(
            rawJson = legacyRaw,
            fallbackGroupName = "All Charts"
        )

        assertEquals(1, groups.size)
        assertEquals("All Charts", groups.single().name)
        assertEquals(3778678L, groups.single().charts.single().id)
        assertTrue(NeteaseToplistParser.parseToplistGroups("""{"code":500}""").isEmpty())
    }
}
