package moe.ouom.neriplayer.data.model.netease.toplist

/** 网易云音乐官方排行榜单个榜单卡片摘要 */
data class NeteaseToplistChart(
    val id: Long,
    val name: String,
    val coverUrl: String,
    val updateFrequency: String = "",
    val description: String = "",
    val trackCount: Int = 0
)

/** 网易云音乐官方排行榜分类分组（如 官方榜 / 精选榜 / 曲风榜 等） */
data class NeteaseToplistGroup(
    val categoryCode: String,
    val name: String,
    val charts: List<NeteaseToplistChart>
)
