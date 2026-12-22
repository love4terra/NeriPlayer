package moe.ouom.neriplayer.ui.viewmodel.tab

import moe.ouom.neriplayer.common.R as CoreCommonR
import moe.ouom.neriplayer.common.coroutines.runCatchingNonCancellation
import moe.ouom.neriplayer.data.model.netease.toplist.NeteaseToplistChart
import moe.ouom.neriplayer.data.model.netease.toplist.NeteaseToplistGroup
import moe.ouom.neriplayer.platform.netease.api.client.NeteaseClient
import moe.ouom.neriplayer.platform.netease.mapping.NeteaseToplistParser
import org.json.JSONObject

internal const val DEFAULT_NETEASE_EXPLORE_SECTION = "playlists"
internal const val DEFAULT_NETEASE_PLAYLIST_TAG = "personalized"
internal const val NETEASE_EXPLORE_PAGE_SIZE = 30
internal const val NETEASE_EXPLORE_HIGH_QUALITY_LIMIT = 50

internal enum class NeteaseExploreSection(val key: String) {
    PLAYLISTS(DEFAULT_NETEASE_EXPLORE_SECTION),
    SONGS("songs");

    companion object {
        fun fromKey(key: String?): NeteaseExploreSection =
            entries.firstOrNull { it.key == key } ?: PLAYLISTS
    }
}

internal enum class NeteaseExplorePlaylistTag(
    val key: String,
    val titleRes: Int,
    val requiresLogin: Boolean,
    val supportsPagination: Boolean
) {
    PERSONALIZED(
        key = DEFAULT_NETEASE_PLAYLIST_TAG,
        titleRes = CoreCommonR.string.recommend_for_you,
        requiresLogin = false,
        supportsPagination = false
    ),
    DAILY_RESOURCE(
        key = "daily_resource",
        titleRes = CoreCommonR.string.home_netease_daily_playlists,
        requiresLogin = true,
        supportsPagination = false
    ),
    HIGH_QUALITY(
        key = "high_quality",
        titleRes = CoreCommonR.string.home_netease_high_quality_playlists,
        requiresLogin = false,
        supportsPagination = true
    ),
    HOT_PLAYLISTS(
        key = "hot_playlists",
        titleRes = CoreCommonR.string.home_netease_hot_playlists,
        requiresLogin = false,
        supportsPagination = true
    ),
    ACG_PLAYLISTS(
        key = "acg_playlists",
        titleRes = CoreCommonR.string.home_netease_acg_playlists,
        requiresLogin = false,
        supportsPagination = true
    );

    companion object {
        fun fromKey(key: String?): NeteaseExplorePlaylistTag =
            entries.firstOrNull { it.key == key } ?: PERSONALIZED
    }
}

internal data class NeteaseExplorePlaylistFetchResult(
    val playlists: List<PlaylistSummary>,
    val hasMore: Boolean = false,
    val nextOffset: Int = 0,
    val nextLastTime: Long = 0L,
    val requiresLogin: Boolean = false
)

internal fun parseExploreTopPlaylistsPage(
    raw: String,
    offset: Int,
    pageSize: Int = NETEASE_EXPLORE_PAGE_SIZE
): NeteaseExplorePlaylistFetchResult {
    val root = JSONObject(raw)
    val code = root.optInt("code", -1)
    if (code != 200) {
        throw ApiCodeException(code)
    }
    val arr = root.optJSONArray("playlists") ?: return NeteaseExplorePlaylistFetchResult(
        playlists = emptyList(),
        hasMore = false,
        nextOffset = offset
    )
    val playlists = ArrayList<PlaylistSummary>(arr.length())
    val seen = HashSet<Long>(arr.length())
    for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val id = obj.optLong("id")
        if (id <= 0L || !seen.add(id)) continue
        playlists.add(
            PlaylistSummary(
                id = id,
                name = obj.optString("name"),
                picUrl = obj.optString("coverImgUrl").replace("http://", "https://"),
                playCount = obj.optLong("playCount"),
                trackCount = obj.optInt("trackCount")
            )
        )
    }
    val nextOffset = offset + arr.length()
    val total = root.optInt("total", -1)
    val hasMoreFromFlag = root.optBoolean("more", false)
    val hasMore = playlists.isNotEmpty() && (
        hasMoreFromFlag ||
            (total > 0 && nextOffset < total) ||
            arr.length() >= pageSize
        )
    return NeteaseExplorePlaylistFetchResult(
        playlists = playlists,
        hasMore = hasMore,
        nextOffset = nextOffset
    )
}

internal suspend fun loadNeteaseExplorePlaylistPage(
    client: NeteaseClient,
    tag: NeteaseExplorePlaylistTag,
    hasLogin: Boolean,
    offset: Int = 0,
    lastTime: Long = 0L
): NeteaseExplorePlaylistFetchResult {
    if (tag.requiresLogin && !hasLogin) {
        return NeteaseExplorePlaylistFetchResult(
            playlists = emptyList(),
            hasMore = false,
            requiresLogin = true
        )
    }
    return when (tag) {
        NeteaseExplorePlaylistTag.PERSONALIZED -> {
            val raw = try {
                client.getRecommendedPlaylists(
                    limit = NETEASE_EXPLORE_PAGE_SIZE,
                    usePersistedCookies = hasLogin
                )
            } catch (e: ApiCodeException) {
                if (hasLogin && shouldFallbackRecommend(e.code)) {
                    client.getRecommendedPlaylists(
                        limit = NETEASE_EXPLORE_PAGE_SIZE,
                        usePersistedCookies = false
                    )
                } else {
                    throw e
                }
            }
            val parsed = try {
                parseNeteaseHomePlaylists(raw, limit = NETEASE_EXPLORE_PAGE_SIZE)
            } catch (e: ApiCodeException) {
                if (hasLogin && shouldFallbackRecommend(e.code)) {
                    val fallbackRaw = client.getRecommendedPlaylists(
                        limit = NETEASE_EXPLORE_PAGE_SIZE,
                        usePersistedCookies = false
                    )
                    parseNeteaseHomePlaylists(fallbackRaw, limit = NETEASE_EXPLORE_PAGE_SIZE)
                } else {
                    throw e
                }
            }
            NeteaseExplorePlaylistFetchResult(
                playlists = parsed,
                hasMore = false
            )
        }
        NeteaseExplorePlaylistTag.DAILY_RESOURCE -> {
            val raw = client.getDailyRecommendedPlaylists()
            NeteaseExplorePlaylistFetchResult(
                playlists = parseNeteaseHomePlaylists(raw),
                hasMore = false
            )
        }
        NeteaseExplorePlaylistTag.HIGH_QUALITY -> {
            val raw = client.getHighQualityPlaylistsCancellable(
                cat = "全部",
                limit = NETEASE_EXPLORE_HIGH_QUALITY_LIMIT,
                before = lastTime
            )
            val page = parseExploreHighQualityPage(raw)
            NeteaseExplorePlaylistFetchResult(
                playlists = page.playlists,
                hasMore = page.hasMore,
                nextLastTime = page.lastTime
            )
        }
        NeteaseExplorePlaylistTag.HOT_PLAYLISTS -> {
            val raw = client.getTopPlaylistsCancellable(
                cat = "全部",
                order = "hot",
                limit = NETEASE_EXPLORE_PAGE_SIZE,
                offset = offset,
                usePersistedCookies = hasLogin
            )
            parseExploreTopPlaylistsPage(raw, offset = offset)
        }
        NeteaseExplorePlaylistTag.ACG_PLAYLISTS -> {
            val raw = client.getTopPlaylistsCancellable(
                cat = "ACG",
                order = "hot",
                limit = NETEASE_EXPLORE_PAGE_SIZE,
                offset = offset,
                usePersistedCookies = hasLogin
            )
            parseExploreTopPlaylistsPage(raw, offset = offset)
        }
    }
}

internal suspend fun loadNeteaseToplistDirectory(
    client: NeteaseClient,
    fallbackGroupName: String
): List<NeteaseToplistGroup> {
    val v2Groups = runCatchingNonCancellation {
        NeteaseToplistParser.parseToplistGroups(
            rawJson = client.getToplistDetailV2(),
            fallbackGroupName = fallbackGroupName
        )
    }.getOrDefault(emptyList())
    if (v2Groups.isNotEmpty()) {
        return v2Groups
    }
    return NeteaseToplistParser.parseToplistGroups(
        rawJson = client.getToplistDetail(),
        fallbackGroupName = fallbackGroupName
    )
}

internal fun NeteaseToplistChart.toPlaylistSummary(): PlaylistSummary = PlaylistSummary(
    id = id,
    name = name,
    picUrl = coverUrl,
    playCount = 0L,
    trackCount = trackCount
)

internal fun resolveSelectedNeteaseToplistGroup(
    groups: List<NeteaseToplistGroup>,
    preferredGroupName: String
): String {
    if (groups.isEmpty()) return ""
    return groups.firstOrNull { it.name == preferredGroupName }?.name ?: groups.first().name
}
