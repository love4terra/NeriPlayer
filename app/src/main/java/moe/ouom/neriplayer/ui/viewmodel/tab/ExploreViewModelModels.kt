package moe.ouom.neriplayer.ui.viewmodel.tab

import moe.ouom.neriplayer.common.search.SearchTextMatcher
import moe.ouom.neriplayer.data.model.BiliUploaderSummary
import moe.ouom.neriplayer.data.model.NeteaseArtistSummary
import moe.ouom.neriplayer.data.model.SongItem
import moe.ouom.neriplayer.data.model.auth.SavedCookieAuthState
import moe.ouom.neriplayer.data.model.bilibili.music.BiliMusicHotVideo
import moe.ouom.neriplayer.data.model.netease.toplist.NeteaseToplistGroup
import moe.ouom.neriplayer.data.model.youtube.music.YouTubeMusicCreatorSummary
import moe.ouom.neriplayer.data.model.youtube.music.YouTubeMusicSearchCursor
import moe.ouom.neriplayer.data.model.youtube.music.YouTubeMusicSearchFilter
import moe.ouom.neriplayer.ui.i18n.UiText
import moe.ouom.neriplayer.util.search.searchValues

/** 定义搜索源 */
enum class SearchSource {
    YOUTUBE_MUSIC,
    NETEASE,
    BILIBILI,
    MUSIC_SERVER,
    LINK_RECOGNITION
}

/**
 * 探索页搜索类型标签的统一槽位
 * 各平台的类型枚举都按这里的先后声明, 平台没有的槽位直接跳过,
 * 这样切换平台时同一种类型始终排在相同的相对位置
 */
enum class ExploreSearchTypeSlot {
    SONG,
    VIDEO,
    AUTHOR,
    ALBUM,
    PLAYLIST,
    COMMUNITY_PLAYLIST
}

enum class NeteaseExploreSearchType(val apiType: Int, val slot: ExploreSearchTypeSlot) {
    SONG(apiType = 1, slot = ExploreSearchTypeSlot.SONG),
    ARTIST(apiType = 100, slot = ExploreSearchTypeSlot.AUTHOR),
    PLAYLIST(apiType = 1000, slot = ExploreSearchTypeSlot.PLAYLIST)
}

enum class BilibiliExploreSearchType(val slot: ExploreSearchTypeSlot) {
    SONG(ExploreSearchTypeSlot.SONG),
    VIDEO(ExploreSearchTypeSlot.VIDEO),
    CREATOR(ExploreSearchTypeSlot.AUTHOR)
}

enum class YouTubeExploreSearchType(
    val filter: YouTubeMusicSearchFilter?,
    val slot: ExploreSearchTypeSlot
) {
    SONG(YouTubeMusicSearchFilter.Song, ExploreSearchTypeSlot.SONG),
    VIDEO(YouTubeMusicSearchFilter.Video, ExploreSearchTypeSlot.VIDEO),
    CREATOR(null, ExploreSearchTypeSlot.AUTHOR),
    ALBUM(YouTubeMusicSearchFilter.Album, ExploreSearchTypeSlot.ALBUM),
    FEATURED_PLAYLIST(YouTubeMusicSearchFilter.FeaturedPlaylist, ExploreSearchTypeSlot.PLAYLIST),
    COMMUNITY_PLAYLIST(YouTubeMusicSearchFilter.CommunityPlaylist, ExploreSearchTypeSlot.COMMUNITY_PLAYLIST)
}

data class NeteaseSearchArtistResult(
    val artist: NeteaseArtistSummary,
    val picUrl: String?,
    val musicSize: Int,
    val albumSize: Int
)

sealed class ExploreSearchResult {
    abstract val stableKey: String

    data class Song(val song: SongItem) : ExploreSearchResult() {
        override val stableKey: String = listOfNotNull(
            "song",
            song.channelId,
            song.audioId,
            song.subAudioId,
            song.mediaUri,
            song.id.toString()
        ).joinToString("|")
    }

    data class Playlist(val playlist: PlaylistSummary) : ExploreSearchResult() {
        override val stableKey: String = "netease|playlist|${playlist.id}"
    }

    data class YouTubePlaylist(val playlist: YouTubeMusicPlaylist) : ExploreSearchResult() {
        override val stableKey: String = "youtubeMusic|playlist|${playlist.playlistId.ifBlank { playlist.browseId }}"
    }

    data class BilibiliPlaylist(val playlist: BiliPlaylist) : ExploreSearchResult() {
        override val stableKey: String =
            "bilibili|playlist|${playlist.kind}|${playlist.mediaId}|${playlist.mid}"
    }

    data class BilibiliCreator(val creator: BiliUploaderSummary) : ExploreSearchResult() {
        override val stableKey: String = "bilibili|creator|${creator.mid}"
    }

    data class Artist(val result: NeteaseSearchArtistResult) : ExploreSearchResult() {
        override val stableKey: String = "netease|artist|${result.artist.id}"
    }

    data class YouTubeCreator(val creator: YouTubeMusicCreatorSummary) : ExploreSearchResult() {
        override val stableKey: String = "youtubeMusic|creator|${creator.browseId}"
    }

    data class Notice(
        val title: String,
        val message: String
    ) : ExploreSearchResult() {
        override val stableKey: String = "notice|$title|$message"
    }
}

data class ExploreUiState(
    val loading: Boolean = false,
    val error: UiText? = null,
    val playlists: List<PlaylistSummary> = emptyList(),
    val selectedTag: String = "tag_all",  // String resource key
    val neteaseBrowseInitialized: Boolean = false,
    val neteaseSelectedSection: String = DEFAULT_NETEASE_EXPLORE_SECTION,
    val neteaseSelectedPlaylistTag: String = DEFAULT_NETEASE_PLAYLIST_TAG,
    val neteaseExplorePlaylists: List<PlaylistSummary> = emptyList(),
    val neteaseToplistGroups: List<NeteaseToplistGroup> = emptyList(),
    val neteaseSelectedToplistGroup: String = "",
    val neteaseExploreLoading: Boolean = false,
    val neteaseExploreRefreshing: Boolean = false,
    val neteaseExploreLoadingMore: Boolean = false,
    val neteaseExploreHasMore: Boolean = false,
    val neteaseExploreOffset: Int = 0,
    val neteaseExploreLastTime: Long = 0L,
    val neteaseExploreLoginRequired: Boolean = false,
    val neteaseExploreError: UiText? = null,
    val searching: Boolean = false,
    val searchError: UiText? = null,
    val searchResults: List<SongItem> = emptyList(),
    val searchItems: List<ExploreSearchResult> = emptyList(),
    val searchHasMore: Boolean = false,
    val searchLoadingMore: Boolean = false,
    val searchLoadMoreError: UiText? = null,
    val searchPage: Int = 0,
    val searchKeyword: String = "",
    val searchDisplayQuery: String = "",
    val selectedSearchSource: SearchSource = SearchSource.NETEASE,
    // 首个浏览默认来源应用前, selectedSearchSource 只是构造时的临时值, 国际版随后会切走
    val browseSourceSettled: Boolean = false,
    val selectedNeteaseSearchType: NeteaseExploreSearchType = NeteaseExploreSearchType.SONG,
    val selectedBilibiliSearchType: BilibiliExploreSearchType = BilibiliExploreSearchType.SONG,
    val selectedYouTubeMusicSearchType: YouTubeExploreSearchType = YouTubeExploreSearchType.SONG,
    val isNeteaseLoggedIn: Boolean = false,
    val ytMusicPlaylists: List<YouTubeMusicPlaylist> = emptyList(),
    val ytMusicPlaylistsLoading: Boolean = false,
    val ytMusicPlaylistsError: UiText? = null,
    val biliSelectedSection: String = DEFAULT_BILI_EXPLORE_SECTION,
    val biliSelectedTag: String = DEFAULT_BILI_EXPLORE_TAG,
    val biliVideos: List<BiliMusicHotVideo> = emptyList(),
    val biliSongs: List<SongItem> = emptyList(),
    val biliLoading: Boolean = false,
    val biliLoadingMore: Boolean = false,
    val biliRefreshing: Boolean = false,
    val biliHasMore: Boolean = false,
    val biliPage: Int = 1,
    val biliDynamicOffset: String = "",
    val biliPersonalized: Boolean = false,
    val biliLoginRequired: Boolean = false,
    val biliError: UiText? = null
)

internal fun isNeteaseExploreSearchAvailable(authState: SavedCookieAuthState): Boolean {
    return authState != SavedCookieAuthState.Missing
}

internal fun ExploreUiState.withNeteaseAuthRequired(error: UiText): ExploreUiState = copy(
    searching = false,
    searchError = error,
    searchResults = emptyList(),
    searchItems = emptyList(),
    searchHasMore = false,
    searchLoadingMore = false,
    searchLoadMoreError = null,
    searchPage = 0
)

internal fun ExploreUiState.withYouTubeDisabled(): ExploreUiState {
    val searchState = if (selectedSearchSource == SearchSource.YOUTUBE_MUSIC) {
        copy(
            selectedSearchSource = SearchSource.NETEASE,
            searching = false,
            searchResults = emptyList(),
            searchItems = emptyList(),
            searchHasMore = false,
            searchLoadingMore = false,
            searchLoadMoreError = null,
            searchPage = 0,
            searchKeyword = "",
            searchDisplayQuery = "",
            searchError = null
        )
    } else {
        this
    }
    return searchState.copy(
        ytMusicPlaylists = emptyList(),
        ytMusicPlaylistsLoading = false,
        ytMusicPlaylistsError = null
    )
}

internal fun rankExploreSongSearchResults(
    query: String,
    songs: List<SongItem>
): List<SongItem> {
    val normalizedQuery = query.trim()
    if (normalizedQuery.isBlank() || songs.size <= 1) return songs

    val scoredSongs = songs.mapIndexed { index, song ->
        RankedSongSearchResult(
            song = song,
            index = index,
            score = SearchTextMatcher.score(normalizedQuery, song.searchTokens())
        )
    }
    val matchedSongs = scoredSongs.filter { it.score != null }
    if (matchedSongs.isEmpty()) return songs

    return matchedSongs
        .sortedWith(
            compareBy<RankedSongSearchResult> { it.score ?: Int.MAX_VALUE }
                .thenBy { it.index }
        )
        .map { it.song } +
        scoredSongs
            .filter { it.score == null }
            .map { it.song }
}

private data class RankedSongSearchResult(
    val song: SongItem,
    val index: Int,
    val score: Int?
)

private fun SongItem.searchTokens(): List<Any?> {
    return searchValues()
}

internal fun mergeExploreSearchResults(
    existing: List<ExploreSearchResult>,
    incoming: List<ExploreSearchResult>
): List<ExploreSearchResult> {
    if (existing.isEmpty()) return incoming.distinctBy { it.stableKey }
    if (incoming.isEmpty()) return existing

    val seen = existing.mapTo(mutableSetOf()) { it.stableKey }
    val merged = ArrayList<ExploreSearchResult>(existing.size + incoming.size)
    merged += existing
    incoming.forEach { item ->
        if (seen.add(item.stableKey)) {
            merged += item
        }
    }
    return merged
}

internal fun searchSongItems(items: List<ExploreSearchResult>): List<SongItem> {
    return items.mapNotNull { (it as? ExploreSearchResult.Song)?.song }
}

internal fun hasMoreExploreSearchResults(
    totalCount: Int?,
    loadedCount: Int,
    pageItemCount: Int,
    pageSize: Int
): Boolean {
    return if (totalCount != null) {
        loadedCount < totalCount
    } else {
        pageItemCount >= pageSize
    }
}

internal fun shouldLoadExploreSearchMore(
    resultCount: Int,
    lastVisibleItemIndex: Int?,
    hasMore: Boolean,
    searching: Boolean,
    loadingMore: Boolean,
    loadMoreFailed: Boolean = false,
    prefetchDistance: Int = 6
): Boolean {
    if (!hasMore || searching || loadingMore || loadMoreFailed || resultCount <= 0) return false
    val lastVisible = lastVisibleItemIndex ?: return false
    return lastVisible >= resultCount - prefetchDistance
}

internal data class ExploreSearchFetchResult(
    val items: List<ExploreSearchResult>,
    val page: Int,
    val hasMore: Boolean,
    val nextYouTubeCursor: YouTubeMusicSearchCursor? = null
) {
    val songs: List<SongItem> = searchSongItems(items)
}
