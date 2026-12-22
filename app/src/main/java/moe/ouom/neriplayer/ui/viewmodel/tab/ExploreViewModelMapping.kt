package moe.ouom.neriplayer.ui.viewmodel.tab

import android.content.Context
import moe.ouom.neriplayer.common.R as CoreCommonR
import moe.ouom.neriplayer.common.logging.NPLogger
import moe.ouom.neriplayer.data.model.BiliUploaderSummary
import moe.ouom.neriplayer.data.model.NeteaseArtistSummary
import moe.ouom.neriplayer.data.model.SongItem
import moe.ouom.neriplayer.data.model.bilibili.search.SearchVideoItem
import moe.ouom.neriplayer.data.model.bilibili.search.SearchVideoPage
import moe.ouom.neriplayer.data.model.bilibili.video.VideoBasicInfo
import moe.ouom.neriplayer.data.model.youtube.music.YouTubeMusicSearchResult
import moe.ouom.neriplayer.data.model.youtube.music.YouTubeMusicSearchResultType
import moe.ouom.neriplayer.platform.bilibili.api.client.BiliClient
import moe.ouom.neriplayer.platform.bilibili.playback.resolver.buildBiliSongAlbum
import moe.ouom.neriplayer.platform.youtube.api.transport.buildYouTubeMusicMediaUri
import moe.ouom.neriplayer.platform.youtube.api.transport.stableYouTubeMusicId
import moe.ouom.neriplayer.platform.youtube.api.transport.youtubeMusicThumbnailUrl
import org.json.JSONObject

private const val TAG = "NERI-ExploreVM"

internal data class HighQualityPlaylistsPage(
    val playlists: List<PlaylistSummary>,
    val hasMore: Boolean = false,
    val lastTime: Long = 0L
)

internal fun parseExploreHighQualityPage(raw: String): HighQualityPlaylistsPage {
    val root = JSONObject(raw)
    val code = root.optInt("code", -1)
    if (code != 200) {
        NPLogger.w(TAG, "parsePlaylists unexpected code=$code")
        return HighQualityPlaylistsPage(playlists = emptyList())
    }
    val arr = root.optJSONArray("playlists") ?: return HighQualityPlaylistsPage(playlists = emptyList())
    val result = ArrayList<PlaylistSummary>(arr.length())
    for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        result.add(
            PlaylistSummary(
                id = obj.optLong("id"),
                name = obj.optString("name"),
                picUrl = obj.optString("coverImgUrl").replace("http://", "https://"),
                playCount = obj.optLong("playCount"),
                trackCount = obj.optInt("trackCount")
            )
        )
    }
    val more = root.optBoolean("more", false)
    val lastTime = root.optLong("lasttime", 0L).coerceAtLeast(0L)
    return HighQualityPlaylistsPage(
        playlists = result,
        hasMore = more && result.isNotEmpty() && lastTime > 0L,
        lastTime = lastTime
    )
}

internal fun parseExploreHighQualityPlaylists(raw: String): List<PlaylistSummary> =
    parseExploreHighQualityPage(raw).playlists

internal fun mergeUniquePlaylists(
    existing: List<PlaylistSummary>,
    incoming: List<PlaylistSummary>
): List<PlaylistSummary> {
    if (existing.isEmpty() && incoming.isEmpty()) return emptyList()
    val seen = HashSet<Long>(existing.size + incoming.size)
    val merged = ArrayList<PlaylistSummary>(existing.size + incoming.size)
    existing.forEach { if (seen.add(it.id)) merged += it }
    incoming.forEach { if (seen.add(it.id)) merged += it }
    return merged
}

internal fun parseLinkedNeteaseArtist(
    raw: String,
    fallbackId: Long,
    fallbackName: String
): NeteaseSearchArtistResult {
    val root = JSONObject(raw)
    val artist = root.optJSONObject("data")?.optJSONObject("artist")
        ?: root.optJSONObject("artist")
    if (artist == null) {
        return NeteaseSearchArtistResult(
            artist = NeteaseArtistSummary(id = fallbackId, name = fallbackName),
            picUrl = null,
            musicSize = 0,
            albumSize = 0
        )
    }
    return NeteaseSearchArtistResult(
        artist = NeteaseArtistSummary(
            id = artist.optLong("id", fallbackId),
            name = artist.optString("name", fallbackName).ifBlank { fallbackName }
        ),
        picUrl = artist.linkedNeteaseArtistPicUrl(),
        musicSize = artist.optInt("musicSize", 0),
        albumSize = artist.optInt("albumSize", 0)
    )
}

private fun JSONObject.linkedNeteaseArtistPicUrl(): String? {
    return optString("cover", "")
        .ifBlank { optString("picUrl", "") }
        .ifBlank { optString("avatar", "") }
        .ifBlank { optString("img1v1Url", "") }
        .replaceFirst("http://", "https://")
        .takeIf { it.isNotBlank() }
}

internal suspend fun BiliClient.fetchExplorePage(
    keyword: String,
    matchQuery: String,
    page: Int,
    type: BilibiliExploreSearchType
): ExploreSearchFetchResult {
    return when (type) {
        BilibiliExploreSearchType.SONG -> searchMusicVideos(keyword, page).toExplorePage(matchQuery)
        BilibiliExploreSearchType.VIDEO -> searchVideos(keyword, page).toExplorePage()
        BilibiliExploreSearchType.CREATOR -> {
            val results = searchUploaders(keyword, page)
            val items = results.items.distinctBy { it.mid }.map {
                ExploreSearchResult.BilibiliCreator(BiliUploaderSummary(it.mid, it.name, it.faceUrl))
            }
            ExploreSearchFetchResult(
                items = items,
                page = results.page,
                hasMore = results.page < results.numPages && items.isNotEmpty()
            )
        }
    }
}

private fun SearchVideoPage.toExplorePage(rankBy: String? = null): ExploreSearchFetchResult {
    val songs = items.distinctBy { it.aid }.map { it.toSongItem() }
    val ordered = if (rankBy == null) songs else rankExploreSongSearchResults(rankBy, songs)
    return ExploreSearchFetchResult(
        items = ordered.map(ExploreSearchResult::Song),
        page = page,
        hasMore = page < numPages && songs.isNotEmpty()
    )
}

/** Bilibili 搜索结果到通用 SongItem 的转换器 */
private fun SearchVideoItem.toSongItem(): SongItem {
    return SongItem(
        id = this.aid, // 使用 avid 作为唯一ID
        name = this.titlePlain,
        artist = this.author,
        album = buildBiliSongAlbum(bvid = this.bvid), // 标记来源
        albumId = 0L,
        durationMs = this.durationSec * 1000L,
        coverUrl = this.coverUrl,
        channelId = "bilibili",
        audioId = this.aid.toString()
    )
}

private fun VideoBasicInfo.toSongItem(): SongItem {
    return SongItem(
        id = aid,
        name = title,
        artist = ownerName,
        album = buildBiliSongAlbum(bvid = bvid),
        albumId = 0L,
        durationMs = durationSec * 1000L,
        coverUrl = coverUrl,
        channelId = "bilibili",
        audioId = aid.toString()
    )
}

internal fun VideoBasicInfo.toExploreLinkSong(
    target: ExploreLinkTarget.BiliVideo
): SongItem {
    val selectedPage = target.cid
        ?.let { cid -> pages.firstOrNull { page -> page.cid == cid } }
        ?: target.page?.let { pageNumber ->
            pages.firstOrNull { page -> page.page == pageNumber }
        }
    return selectedPage?.let { page ->
        toSongItem().copy(
            album = buildBiliSongAlbum(cid = page.cid, bvid = bvid),
            durationMs = page.durationSec * 1_000L,
            subAudioId = page.cid.toString()
        )
    } ?: toSongItem()
}

internal fun VideoBasicInfo.toExploreLinkCollectionTarget(
    target: ExploreLinkTarget.BiliVideo
): ExploreLinkTarget.BiliCollection? {
    if (!target.isCollectionShare) return null
    val seasonId = target.seasonId ?: ugcSeason?.id ?: return null
    val collectionOwnerMid = collectionOwnerMid() ?: return null
    return ExploreLinkTarget.BiliCollection(
        ownerMid = collectionOwnerMid,
        seasonId = seasonId
    )
}

private fun VideoBasicInfo.collectionOwnerMid(): Long? {
    val seasonMid = ugcSeason?.mid ?: 0L
    return when {
        seasonMid > 0L -> seasonMid
        ownerMid > 0L -> ownerMid
        else -> null
    }
}

internal fun YouTubeMusicSearchResult.toSongItem(app: Context): SongItem {
    val displayArtist = artist.ifBlank { "YouTube" }
    val displayAlbum = album.ifBlank {
        when (type) {
            YouTubeMusicSearchResultType.Song -> app.getString(CoreCommonR.string.youtube_search_type_song)
            YouTubeMusicSearchResultType.Video -> app.getString(CoreCommonR.string.youtube_search_type_video)
        }
    }
    return SongItem(
        youtubeContentLabel = contentLabel,
        id = stableYouTubeMusicId(videoId),
        name = title,
        artist = displayArtist,
        album = displayAlbum,
        albumId = stableYouTubeMusicId("$videoId|$displayAlbum"),
        durationMs = durationMs,
        coverUrl = coverUrl.ifBlank { youtubeMusicThumbnailUrl(videoId) },
        mediaUri = buildYouTubeMusicMediaUri(videoId),
        originalName = title,
        originalArtist = displayArtist,
        originalCoverUrl = coverUrl.ifBlank { youtubeMusicThumbnailUrl(videoId) },
        channelId = "youtubeMusic",
        audioId = videoId
    )
}
