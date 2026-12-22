package moe.ouom.neriplayer.platform.netease.mapping

import moe.ouom.neriplayer.data.model.netease.toplist.NeteaseToplistChart
import moe.ouom.neriplayer.data.model.netease.toplist.NeteaseToplistGroup
import org.json.JSONArray
import org.json.JSONObject

/** 解析网易云排行榜分组（优先 `/api/toplist/detail/v2`，异常结构时回退 `/api/toplist/detail`） */
object NeteaseToplistParser {
    private const val FALLBACK_GROUP_CODE = "ALL"

    fun parseToplistGroups(
        rawJson: String,
        fallbackGroupName: String = "全部榜单"
    ): List<NeteaseToplistGroup> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        if (root.optInt("code", 200) != 200) return emptyList()

        val groups = parseV2Groups(root.optJSONArray("data"))
        if (groups.isNotEmpty()) return groups

        val legacyCharts = parseLegacyList(root.optJSONArray("list"))
        if (legacyCharts.isEmpty()) return emptyList()
        return listOf(
            NeteaseToplistGroup(
                categoryCode = FALLBACK_GROUP_CODE,
                name = fallbackGroupName,
                charts = legacyCharts
            )
        )
    }

    private fun parseV2Groups(dataArray: JSONArray?): List<NeteaseToplistGroup> {
        if (dataArray == null) return emptyList()
        val groups = ArrayList<NeteaseToplistGroup>(dataArray.length())
        for (i in 0 until dataArray.length()) {
            val groupObj = dataArray.optJSONObject(i) ?: continue
            val groupName = groupObj.optString("name").trim()
            if (groupName.isEmpty()) continue
            val categoryCode = groupObj.optString("categoryCode").trim().ifBlank { groupName }
            val charts = parseChartArray(groupObj.optJSONArray("list"))
            if (charts.isNotEmpty()) {
                groups += NeteaseToplistGroup(
                    categoryCode = categoryCode,
                    name = groupName,
                    charts = charts
                )
            }
        }
        return groups
    }

    private fun parseLegacyList(listArray: JSONArray?): List<NeteaseToplistChart> =
        parseChartArray(listArray)

    private fun parseChartArray(array: JSONArray?): List<NeteaseToplistChart> {
        if (array == null) return emptyList()
        val charts = ArrayList<NeteaseToplistChart>(array.length())
        val seenIds = HashSet<Long>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optLong("id", 0L)
            if (id <= 0L || !seenIds.add(id)) continue
            val name = item.optString("name").trim()
            if (name.isEmpty()) continue
            val coverUrl = normalizeCoverUrl(
                item.optString("coverUrl")
                    .ifBlank { item.optString("coverImgUrl") }
                    .ifBlank { item.optString("firstCoverUrl") }
                    .ifBlank { item.optString("songCoverImgUrl") }
            )
            charts += NeteaseToplistChart(
                id = id,
                name = name,
                coverUrl = coverUrl,
                updateFrequency = item.optString("updateFrequency").trim(),
                description = item.optString("description").trim(),
                trackCount = item.optInt("trackCount", 0).coerceAtLeast(0)
            )
        }
        return charts
    }

    private fun normalizeCoverUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true)) {
            "https://${trimmed.substring(7)}"
        } else {
            trimmed
        }
    }
}
