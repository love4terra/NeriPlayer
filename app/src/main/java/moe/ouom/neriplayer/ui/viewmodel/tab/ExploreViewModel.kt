package moe.ouom.neriplayer.ui.viewmodel.tab

/*
 * NeriPlayer - A unified Android player for streaming music and videos from multiple online platforms.
 * Copyright (C) 2025-2025 NeriPlayer developers
 * https://github.com/cwuom/NeriPlayer
 *
 * This software is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 3 of the License, or
 * (at your option) any later version.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this software.
 * If not, see <https://www.gnu.org/licenses/>.
 *
 * File: moe.ouom.neriplayer.ui.viewmodel.tab/ExploreViewModel
 * Created: 2025/8/11
 */

import android.app.Application
import android.content.Context
import moe.ouom.neriplayer.common.locale.LanguageManager
import moe.ouom.neriplayer.common.logging.logFallback
import moe.ouom.neriplayer.ui.i18n.UiText
import moe.ouom.neriplayer.ui.viewmodel.feedbackText
import moe.ouom.neriplayer.core.player.persistence.toSongItem
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import moe.ouom.neriplayer.platform.youtube.settings.YouTubeContentSettings
import moe.ouom.neriplayer.platform.youtube.api.transport.buildYouTubeMusicMediaUri
import moe.ouom.neriplayer.platform.youtube.api.transport.stableYouTubeMusicId
import moe.ouom.neriplayer.platform.youtube.api.transport.youtubeMusicThumbnailUrl
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.ouom.neriplayer.common.R as CoreCommonR
import moe.ouom.neriplayer.data.model.bilibili.collection.FavFolder
import moe.ouom.neriplayer.data.model.bilibili.video.VideoBasicInfo
import moe.ouom.neriplayer.data.model.bilibili.video.VideoPage
import moe.ouom.neriplayer.platform.bilibili.playback.resolver.buildBiliPartSong
import moe.ouom.neriplayer.platform.bilibili.auth.BiliCookieRepository
import moe.ouom.neriplayer.ui.viewmodel.artist.toCreatorPlaylist
import moe.ouom.neriplayer.data.model.youtube.music.YouTubeMusicSearchCursor
import moe.ouom.neriplayer.data.model.youtube.music.YouTubeMusicSearchPage
import moe.ouom.neriplayer.core.di.AppContainer
import moe.ouom.neriplayer.common.logging.NPLogger
import moe.ouom.neriplayer.core.player.PlayerManager.biliClient
import moe.ouom.neriplayer.core.player.PlayerManager.neteaseClient
import moe.ouom.neriplayer.data.model.NeteaseArtistSummary
import moe.ouom.neriplayer.data.model.SongItem
import moe.ouom.neriplayer.platform.bilibili.api.client.BiliClient
import moe.ouom.neriplayer.platform.netease.api.client.NeteaseClient
import moe.ouom.neriplayer.platform.netease.auth.NeteaseCookieRepository
import moe.ouom.neriplayer.platform.netease.mapping.parseNeteaseSongDetail
import moe.ouom.neriplayer.platform.youtube.config.YouTubeFeatureGate
import org.json.JSONObject

private const val TAG = "NERI-ExploreVM"
private const val NETEASE_SEARCH_PAGE_SIZE = 30
private const val BILI_RESOURCE_TYPE_COLLECTION = 21

/**
 * Tag key to Chinese API category mapping
 */
val TAG_TO_API_CATEGORY = mapOf(
    "tag_all" to "全部",
    "tag_pop" to "流行",
    "tag_soundtrack" to "影视原声",
    "tag_chinese" to "华语",
    "tag_nostalgia" to "怀旧",
    "tag_rock" to "摇滚",
    "tag_acg" to "ACG",
    "tag_western" to "欧美",
    "tag_fresh" to "清新",
    "tag_night" to "夜晚",
    "tag_children" to "儿童",
    "tag_folk" to "民谣",
    "tag_japanese" to "日语",
    "tag_romantic" to "浪漫",
    "tag_study" to "学习",
    "tag_korean" to "韩语",
    "tag_work" to "工作",
    "tag_electronic" to "电子",
    "tag_cantonese" to "粤语",
    "tag_dance" to "舞曲",
    "tag_sad" to "伤感",
    "tag_game" to "游戏",
    "tag_afternoon_tea" to "下午茶",
    "tag_healing" to "治愈",
    "tag_rap" to "说唱",
    "tag_light_music" to "轻音乐"
)

class ExploreViewModel @JvmOverloads constructor(
    application: Application,
    neteaseCookieRepository: () -> NeteaseCookieRepository = { AppContainer.neteaseCookieRepo },
    youtubeEnabledFlow: () -> Flow<Boolean> = { AppContainer.settingsRepo.youtubeEnabledFlow },
    private val highQualityClient: () -> NeteaseClient = { neteaseClient },
    private val biliCookieRepository: () -> BiliCookieRepository? = {
        runCatching { AppContainer.biliCookieRepo }.getOrNull()
    },
    private val biliExploreClient: () -> BiliClient = { biliClient }
) : AndroidViewModel(application) {
    private val baseApplication = application
    private val app: Context get() = LanguageManager.applyLanguage(baseApplication)
    private val neteaseRepo = neteaseCookieRepository()
    private var highQualityLoadJob: Job? = null
    private var neteaseExploreJob: Job? = null
    private var neteaseExploreLoadMoreJob: Job? = null
    private var neteaseExploreRequestVersion = 0L
    private var neteaseExploreActive = false
    private var neteaseExploreLastCookies: Map<String, String>? = null
    private var biliExploreJob: Job? = null
    private var biliExploreLoadMoreJob: Job? = null
    private var biliExploreRequestVersion = 0L
    private var biliExploreInitialized = false

    @VisibleForTesting
    internal fun highQualityLoadJobForTest(): Job? = highQualityLoadJob

    private var browseDefault: SearchSource? = null
    private var lastBrowseCatalog: Pair<String, String>? = null
    private var highQualityLoadCookies: Map<String, String>? = null
    private var searchJob: Job? = null
    private var searchMoreJob: Job? = null
    private var ytMusicPlaylistsJob: Job? = null
    private var ytMusicPlaylistsPending = false
    private var searchRequestVersion = 0L
    private var nextYouTubeSearchCursor: YouTubeMusicSearchCursor? = null
    private var youtubeEnabled = YouTubeFeatureGate.isEnabled()

    private val _uiState = MutableStateFlow(ExploreUiState())
    val uiState: StateFlow<ExploreUiState> = _uiState

    init {
        viewModelScope.launch {
            neteaseRepo.authHealthFlow.collect { health ->
                val isLoggedIn = isNeteaseExploreSearchAvailable(health.state)
                val currentState = _uiState.value
                if (
                    !isLoggedIn &&
                    currentState.selectedSearchSource == SearchSource.NETEASE &&
                    currentState.searchKeyword.isNotBlank()
                ) {
                    clearNeteaseSearchForAuthRequired()
                }
                _uiState.value = _uiState.value.copy(isNeteaseLoggedIn = isLoggedIn)
            }
        }
        viewModelScope.launch {
            neteaseRepo.cookieFlow.drop(1).collect {
                if (_uiState.value.selectedSearchSource != SearchSource.NETEASE) {
                    highQualityLoadJob?.cancel()
                    neteaseExploreJob?.cancel()
                    neteaseExploreLoadMoreJob?.cancel()
                    _uiState.value = _uiState.value.copy(
                        playlists = emptyList(),
                        loading = false,
                        neteaseBrowseInitialized = false,
                        neteaseExplorePlaylists = emptyList(),
                        neteaseExploreLoading = false,
                        neteaseExploreRefreshing = false,
                        neteaseExploreLoadingMore = false,
                        neteaseExploreLoginRequired = false
                    )
                    return@collect
                }
                if (neteaseExploreActive) {
                    NPLogger.d(TAG, "cookieFlow updated, reload netease explore section=${_uiState.value.neteaseSelectedSection}")
                    loadNeteaseExplore(force = true)
                } else {
                    NPLogger.d(TAG, "cookieFlow updated, reload high quality playlists tag=${_uiState.value.selectedTag}")
                    loadHighQuality()
                }
            }
        }
        biliCookieRepository()?.let { biliRepo ->
            viewModelScope.launch {
                biliRepo.cookieFlow.drop(1).collect {
                    if (biliExploreInitialized && _uiState.value.selectedSearchSource == SearchSource.BILIBILI) {
                        loadBiliExplore(
                            tagKey = _uiState.value.biliSelectedTag,
                            sectionKey = _uiState.value.biliSelectedSection,
                            force = true
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            youtubeEnabledFlow().collect { enabled ->
                youtubeEnabled = enabled
                if (!enabled) {
                    disableYouTubeSource()
                }
            }
        }
    }

    fun applyBrowseDefault(source: SearchSource, searchQuery: String) {
        if (browseDefault == source) return
        val previous = browseDefault
        browseDefault = source
        if (searchQuery.isBlank() && (previous == null || _uiState.value.selectedSearchSource == previous)) {
            setSearchSource(source)
        }
        if (!_uiState.value.browseSourceSettled) {
            _uiState.value = _uiState.value.copy(browseSourceSettled = true)
        }
    }

    fun updateYouTubeBrowseContext(catalogKey: String, accountKey: String) {
        val current = catalogKey to accountKey
        if (current == lastBrowseCatalog) return
        val hadContext = lastBrowseCatalog != null
        lastBrowseCatalog = current
        val state = _uiState.value
        val hideSelectedVideos = state.selectedYouTubeMusicSearchType == YouTubeExploreSearchType.VIDEO &&
            YouTubeContentSettings.preferences.value.hideMusicVideos
        if (!hadContext && !hideSelectedVideos) return
        ytMusicPlaylistsJob?.cancel()
        ytMusicPlaylistsJob = null
        ytMusicPlaylistsPending = false
        _uiState.value = state.copy(
            selectedYouTubeMusicSearchType = if (hideSelectedVideos) YouTubeExploreSearchType.SONG else state.selectedYouTubeMusicSearchType,
            ytMusicPlaylists = emptyList(),
            ytMusicPlaylistsLoading = false,
            ytMusicPlaylistsError = null
        )
        if (youtubeEnabled && state.selectedSearchSource == SearchSource.YOUTUBE_MUSIC && state.searchKeyword.isNotBlank()) {
            search(state.searchKeyword, state.searchDisplayQuery)
        }
    }

    /** 设置当前搜索源 */
    fun setSearchSource(source: SearchSource) {
        if (source == SearchSource.YOUTUBE_MUSIC && !youtubeEnabled) return
        if (source == _uiState.value.selectedSearchSource) return
        NPLogger.d(TAG, "setSearchSource: ${_uiState.value.selectedSearchSource} -> $source")
        clearSearch(_uiState.value.copy(selectedSearchSource = source))
    }

    fun setNeteaseSearchType(type: NeteaseExploreSearchType) {
        if (type == _uiState.value.selectedNeteaseSearchType) return
        NPLogger.d(TAG, "setNeteaseSearchType: ${_uiState.value.selectedNeteaseSearchType} -> $type")
        clearSearch(_uiState.value.copy(selectedNeteaseSearchType = type))
    }

    fun setBilibiliSearchType(type: BilibiliExploreSearchType) {
        val state = _uiState.value
        if (type == state.selectedBilibiliSearchType) return
        clearSearch(state.copy(selectedBilibiliSearchType = type))
    }

    fun setYouTubeMusicSearchType(type: YouTubeExploreSearchType) {
        if (type == _uiState.value.selectedYouTubeMusicSearchType) return
        NPLogger.d(TAG, "setYouTubeMusicSearchType: ${_uiState.value.selectedYouTubeMusicSearchType} -> $type")
        clearSearch(_uiState.value.copy(selectedYouTubeMusicSearchType = type))
    }

    private fun clearSearch(state: ExploreUiState = _uiState.value) {
        searchJob?.cancel()
        searchMoreJob?.cancel()
        invalidateSearchRequest()
        _uiState.value = state.copy(
            searching = false,
            searchError = null,
            searchResults = emptyList(),
            searchItems = emptyList(),
            searchHasMore = false,
            searchLoadingMore = false,
            searchLoadMoreError = null,
            searchPage = 0,
            searchKeyword = "",
            searchDisplayQuery = ""
        )
    }

    /** 统一搜索入口 */
    fun search(keyword: String, displayQuery: String = keyword) {
        val apiKeyword = keyword.trim()
        val matchQuery = displayQuery.trim().ifBlank { apiKeyword }
        if (apiKeyword.isBlank()) {
            NPLogger.d(TAG, "search cleared because keyword is blank")
            clearSearch()
            return
        }
        val source = _uiState.value.selectedSearchSource
        if (source == SearchSource.MUSIC_SERVER) {
            clearSearch()
            return
        }
        val requestVersion = beginSearchRequest(apiKeyword, matchQuery)
        NPLogger.d(
            TAG,
            "search start: source=$source, request=$requestVersion, keyword=$apiKeyword, display=$matchQuery"
        )
        when (source) {
            SearchSource.NETEASE -> searchNetease(apiKeyword, matchQuery, requestVersion)
            SearchSource.BILIBILI -> searchBilibili(apiKeyword, matchQuery, requestVersion)
            SearchSource.YOUTUBE_MUSIC -> searchYouTubeMusic(apiKeyword, matchQuery, requestVersion)
            SearchSource.MUSIC_SERVER -> Unit
            SearchSource.LINK_RECOGNITION -> searchRecognizedLink(apiKeyword, requestVersion)
        }
    }

    fun loadMoreSearchResults() {
        val state = _uiState.value
        val source = state.selectedSearchSource
        if (source == SearchSource.MUSIC_SERVER) return
        if (source == SearchSource.NETEASE && !isNeteaseSearchAllowed()) {
            clearNeteaseSearchForAuthRequired()
            return
        }
        if (
            state.searchKeyword.isBlank() ||
            !state.searchHasMore ||
            state.searching ||
            state.searchLoadingMore ||
            searchMoreJob?.isActive == true
        ) {
            return
        }

        val neteaseType = state.selectedNeteaseSearchType
        val youtubeCursor = nextYouTubeSearchCursor
        if (source == SearchSource.YOUTUBE_MUSIC && youtubeCursor == null) return
        val keyword = state.searchKeyword
        val matchQuery = state.searchDisplayQuery.ifBlank { keyword }
        val nextPage = state.searchPage + 1
        val requestVersion = searchRequestVersion
        _uiState.value = state.copy(searchLoadingMore = true, searchLoadMoreError = null)
        NPLogger.d(
            TAG,
            "search load more: source=$source, request=$requestVersion, keyword=$keyword, page=$nextPage"
        )
        searchMoreJob = viewModelScope.launch {
            try {
                if (source == SearchSource.NETEASE && !isNeteaseSearchAllowed()) {
                    clearNeteaseSearchForAuthRequired()
                    return@launch
                }
                val result = when (source) {
                    SearchSource.NETEASE -> fetchNeteaseSearchPage(
                        keyword = keyword,
                        matchQuery = matchQuery,
                        page = nextPage,
                        type = neteaseType
                    )
                    SearchSource.BILIBILI -> fetchBilibiliSearchPage(
                        keyword = keyword,
                        matchQuery = matchQuery,
                        page = nextPage,
                        type = state.selectedBilibiliSearchType
                    )
                    SearchSource.YOUTUBE_MUSIC -> fetchYouTubeSearchPage(
                        keyword, matchQuery, state.selectedYouTubeMusicSearchType, nextPage, youtubeCursor
                    )
                    SearchSource.MUSIC_SERVER,
                    SearchSource.LINK_RECOGNITION -> return@launch
                }
                if (source == SearchSource.NETEASE && !isNeteaseSearchAllowed()) {
                    clearNeteaseSearchForAuthRequired()
                    return@launch
                }
                updateSearchStateIfCurrent(requestVersion, source) {
                    val merged = mergeExploreSearchResults(it.searchItems, result.items)
                    nextYouTubeSearchCursor = result.nextYouTubeCursor
                    it.copy(
                        searching = false,
                        searchLoadingMore = false,
                        searchLoadMoreError = null,
                        searchError = null,
                        searchItems = merged,
                        searchResults = searchSongItems(merged),
                        searchPage = result.page,
                        searchHasMore = result.hasMore
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                NPLogger.e(
                    TAG,
                    "search load more failed: source=$source, request=$requestVersion, keyword=$keyword, page=$nextPage",
                    e
                )
                updateSearchStateIfCurrent(requestVersion, source) {
                    it.copy(
                        searchLoadingMore = false,
                        searchLoadMoreError = searchErrorMessage(source, e),
                        searchHasMore = true
                    )
                }
            }
        }
    }

    private fun searchBilibili(keyword: String, matchQuery: String, requestVersion: Long) {
        val type = _uiState.value.selectedBilibiliSearchType
        searchJob = viewModelScope.launch {
            try {
                val result = fetchBilibiliSearchPage(keyword, matchQuery, page = 1, type = type)
                NPLogger.d(
                    TAG,
                    "search Bilibili success: request=$requestVersion, keyword=$keyword, count=${result.items.size}, page=${result.page}, hasMore=${result.hasMore}"
                )
                updateSearchStateIfCurrent(requestVersion, SearchSource.BILIBILI) {
                    it.copy(
                        searching = false,
                        searchError = null,
                        searchLoadMoreError = null,
                        searchResults = result.songs,
                        searchItems = result.items,
                        searchPage = result.page,
                        searchHasMore = result.hasMore
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                NPLogger.e(
                    TAG,
                    "search Bilibili failed: request=$requestVersion, keyword=$keyword",
                    e
                )
                updateSearchStateIfCurrent(requestVersion, SearchSource.BILIBILI) {
                    it.copy(
                        searching = false,
                        searchError = feedbackText(
                            CoreCommonR.string.error_bilibili_search,
                            e.message ?: feedbackText(CoreCommonR.string.github_sync_failed_message)
                        ),
                        searchResults = emptyList(),
                        searchItems = emptyList(),
                        searchHasMore = false,
                        searchLoadingMore = false,
                        searchLoadMoreError = null,
                        searchPage = 0
                    )
                }
            }
        }
    }

    private suspend fun fetchBilibiliSearchPage(
        keyword: String,
        matchQuery: String,
        page: Int,
        type: BilibiliExploreSearchType
    ): ExploreSearchFetchResult = withContext(Dispatchers.IO) {
        biliClient.fetchExplorePage(keyword, matchQuery, page, type)
    }

    private fun beginSearchRequest(keyword: String, displayQuery: String): Long {
        searchJob?.cancel()
        searchMoreJob?.cancel()
        val requestVersion = invalidateSearchRequest()
        _uiState.value = _uiState.value.copy(
            searching = true,
            searchError = null,
            searchResults = emptyList(),
            searchItems = emptyList(),
            searchHasMore = false,
            searchLoadingMore = false,
            searchLoadMoreError = null,
            searchPage = 0,
            searchKeyword = keyword,
            searchDisplayQuery = displayQuery
        )
        return requestVersion
    }

    private fun invalidateSearchRequest(): Long {
        nextYouTubeSearchCursor = null
        searchRequestVersion += 1
        return searchRequestVersion
    }

    private fun isSearchRequestCurrent(requestVersion: Long, source: SearchSource): Boolean {
        val currentState = _uiState.value
        return searchRequestVersion == requestVersion && currentState.selectedSearchSource == source
    }

    private inline fun updateSearchStateIfCurrent(
        requestVersion: Long,
        source: SearchSource,
        transform: (ExploreUiState) -> ExploreUiState
    ) {
        if (!isSearchRequestCurrent(requestVersion, source)) {
            val currentState = _uiState.value
            NPLogger.d(
                TAG,
                "drop stale search update: source=$source, request=$requestVersion, currentRequest=$searchRequestVersion, currentSource=${currentState.selectedSearchSource}"
            )
            return
        }
        _uiState.value = transform(_uiState.value)
    }

    fun loadHighQuality(cat: String? = null) {
        val currentState = _uiState.value
        val realCat = cat ?: currentState.selectedTag
        val cookies = neteaseRepo.getCookiesOnce()
        if (
            highQualityLoadJob?.isActive == true &&
            currentState.loading &&
            currentState.selectedTag == realCat &&
            highQualityLoadCookies == cookies
        ) {
            return
        }
        val previousTag = currentState.selectedTag
        val previousPlaylists = currentState.playlists

        highQualityLoadJob?.cancel()
        highQualityLoadCookies = cookies.toMap()
        _uiState.value = currentState.copy(
            loading = true,
            error = null,
            selectedTag = realCat
        )
        NPLogger.d(
            TAG,
            "loadHighQuality start: tag=$realCat, apiCategory=${TAG_TO_API_CATEGORY[realCat] ?: realCat}, previousCount=${previousPlaylists.size}"
        )
        highQualityLoadJob = viewModelScope.launch {
            try {
                // Convert tag key to Chinese API category
                val apiCategory = TAG_TO_API_CATEGORY[realCat] ?: realCat
                val raw = withContext(Dispatchers.IO) {
                    highQualityClient().getHighQualityPlaylists(apiCategory, 50, 0L)
                }
                val mapped = parseExploreHighQualityPlaylists(raw)
                NPLogger.d(TAG, "loadHighQuality success: tag=$realCat, count=${mapped.size}")

                _uiState.value = _uiState.value.copy(
                    loading = false,
                    error = null,
                    playlists = mapped,
                    selectedTag = realCat
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val shouldRestorePreviousContent = previousPlaylists.isNotEmpty() && realCat != previousTag
                NPLogger.e(
                    TAG,
                    "loadHighQuality failed: tag=$realCat, restorePrevious=$shouldRestorePreviousContent",
                    e
                )
                _uiState.value = _uiState.value.copy(
                    loading = false,
                    error = feedbackText(
                        CoreCommonR.string.error_load_playlist,
                        e.message ?: feedbackText(CoreCommonR.string.github_sync_failed_message)
                    ),
                    playlists = if (shouldRestorePreviousContent) previousPlaylists else emptyList(),
                    selectedTag = if (shouldRestorePreviousContent) previousTag else realCat
                )
            }
        }
    }

    /** 搜索网易云歌曲 */
    private fun searchNetease(keyword: String, matchQuery: String, requestVersion: Long) {
        if (!isNeteaseSearchAllowed()) {
            clearNeteaseSearchForAuthRequired()
            return
        }
        val type = _uiState.value.selectedNeteaseSearchType
        searchJob = viewModelScope.launch {
            try {
                if (!isNeteaseSearchAllowed()) {
                    clearNeteaseSearchForAuthRequired()
                    return@launch
                }
                val result = fetchNeteaseSearchPage(keyword, matchQuery, page = 1, type = type)
                if (!isNeteaseSearchAllowed()) {
                    clearNeteaseSearchForAuthRequired()
                    return@launch
                }
                NPLogger.d(
                    TAG,
                    "search Netease success: request=$requestVersion, keyword=$keyword, type=$type, count=${result.items.size}, hasMore=${result.hasMore}"
                )
                updateSearchStateIfCurrent(requestVersion, SearchSource.NETEASE) {
                    it.copy(
                        searching = false,
                        searchError = null,
                        searchLoadMoreError = null,
                        searchResults = result.songs,
                        searchItems = result.items,
                        searchPage = result.page,
                        searchHasMore = result.hasMore
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                NPLogger.e(
                    TAG,
                    "search Netease failed: request=$requestVersion, keyword=$keyword",
                    e
                )
                updateSearchStateIfCurrent(requestVersion, SearchSource.NETEASE) {
                    it.copy(
                        searching = false,
                        searchError = searchErrorMessage(SearchSource.NETEASE, e),
                        searchResults = emptyList(),
                        searchItems = emptyList(),
                        searchHasMore = false,
                        searchLoadingMore = false,
                        searchLoadMoreError = null,
                        searchPage = 0
                    )
                }
            }
        }
    }

    private fun isNeteaseSearchAllowed(): Boolean {
        return isNeteaseExploreSearchAvailable(neteaseRepo.getAuthHealthOnce().state)
    }

    private fun clearNeteaseSearchForAuthRequired() {
        searchJob?.cancel()
        searchMoreJob?.cancel()
        invalidateSearchRequest()
        _uiState.value = _uiState.value.withNeteaseAuthRequired(
            error = feedbackText(CoreCommonR.string.netease_login_required_search)
        )
    }

    private fun searchRecognizedLink(input: String, requestVersion: Long) {
        searchJob = viewModelScope.launch {
            try {
                val target = recognizeExploreLink(input)
                if (target == null) {
                    NPLogger.w(TAG, "link not recognized: request=$requestVersion, inputLength=${input.length}")
                    updateSearchStateIfCurrent(requestVersion, SearchSource.LINK_RECOGNITION) {
                        it.copy(
                            searching = false,
                            searchError = feedbackText(CoreCommonR.string.explore_link_invalid),
                            searchResults = emptyList(),
                            searchItems = emptyList(),
                            searchHasMore = false,
                            searchPage = 0
                        )
                    }
                    return@launch
                }

                val item = withContext(Dispatchers.IO) {
                    resolveExploreLinkTarget(target)
                }
                NPLogger.d(TAG, "link recognized: request=$requestVersion, target=$target, item=${item.stableKey}")
                updateSearchStateIfCurrent(requestVersion, SearchSource.LINK_RECOGNITION) {
                    val items = listOf(item)
                    it.copy(
                        searching = false,
                        searchError = null,
                        searchLoadMoreError = null,
                        searchResults = searchSongItems(items),
                        searchItems = items,
                        searchPage = 1,
                        searchHasMore = false
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                NPLogger.e(TAG, "link recognition failed: request=$requestVersion, input=$input", e)
                updateSearchStateIfCurrent(requestVersion, SearchSource.LINK_RECOGNITION) {
                    it.copy(
                        searching = false,
                        searchError = feedbackText(
                            CoreCommonR.string.error_link_recognition,
                            e.message ?: feedbackText(CoreCommonR.string.github_sync_failed_message)
                        ),
                        searchResults = emptyList(),
                        searchItems = emptyList(),
                        searchHasMore = false,
                        searchLoadingMore = false,
                        searchLoadMoreError = null,
                        searchPage = 0
                    )
                }
            }
        }
    }

    private suspend fun resolveExploreLinkTarget(target: ExploreLinkTarget): ExploreSearchResult {
        return when (target) {
            is ExploreLinkTarget.NeteaseSong -> ExploreSearchResult.Song(
                fetchLinkedNeteaseSong(target.id)
            )
            is ExploreLinkTarget.NeteasePlaylist -> ExploreSearchResult.Playlist(
                fetchLinkedNeteasePlaylist(target.id)
            )
            is ExploreLinkTarget.NeteaseArtist -> ExploreSearchResult.Artist(
                fetchLinkedNeteaseArtist(target.id)
            )
            is ExploreLinkTarget.NeteaseShortLink -> resolveExploreLinkTarget(
                resolveNeteaseShortLink(target.url)
            )
            is ExploreLinkTarget.BiliVideo -> fetchLinkedBiliVideo(target)
            is ExploreLinkTarget.BiliFavoriteFolder -> ExploreSearchResult.BilibiliPlaylist(
                fetchLinkedBiliFavoriteFolder(target.mediaId)
            )
            is ExploreLinkTarget.BiliFavoriteFolderByOwner -> ExploreSearchResult.BilibiliPlaylist(
                fetchLinkedBiliFavoriteFolder(target.ownerMid, target.folderId)
            )
            is ExploreLinkTarget.BiliCollection -> ExploreSearchResult.BilibiliPlaylist(
                fetchLinkedBiliCollection(target.ownerMid, target.seasonId)
            )
            is ExploreLinkTarget.BiliShortLink -> resolveExploreLinkTarget(
                resolveBiliShortLink(target.url)
            )
            is ExploreLinkTarget.YouTubeVideo -> ExploreSearchResult.Song(
                fetchLinkedYouTubeVideo(target)
            )
            is ExploreLinkTarget.YouTubePlaylist -> ExploreSearchResult.YouTubePlaylist(
                fetchLinkedYouTubePlaylist(target.playlistId)
            )
            is ExploreLinkTarget.Unsupported -> ExploreSearchResult.Notice(
                title = app.getString(CoreCommonR.string.explore_link_unsupported_title),
                message = app.getString(
                    CoreCommonR.string.explore_link_unsupported_message,
                    target.platform,
                    target.type
                )
            )
        }
    }

    private suspend fun resolveBiliShortLink(url: String): ExploreLinkTarget {
        val finalUrl = expandExploreRedirectUrl(url, AppContainer.sharedOkHttpClient)
        return recognizeExploreLink(finalUrl)
            ?.takeIf { it !is ExploreLinkTarget.BiliShortLink }
            ?: error(app.getString(CoreCommonR.string.explore_link_invalid))
    }

    private suspend fun resolveNeteaseShortLink(url: String): ExploreLinkTarget {
        val finalUrl = expandExploreRedirectUrl(url, AppContainer.sharedOkHttpClient)
        return recognizeExploreLink(finalUrl)
            ?.takeIf { it !is ExploreLinkTarget.NeteaseShortLink }
            ?: error(app.getString(CoreCommonR.string.explore_link_invalid))
    }

    private fun fetchLinkedNeteaseSong(songId: Long): SongItem {
        val raw = neteaseClient.getSongDetail(listOf(songId))
        return parseNeteaseSongDetail(raw) ?: SongItem(
            id = songId,
            name = app.getString(CoreCommonR.string.explore_link_netease_song_fallback, songId),
            artist = "",
            album = "",
            albumId = 0L,
            durationMs = 0L,
            coverUrl = null,
            mediaUri = "https://music.163.com/#/song?id=$songId",
            channelId = "netease",
            audioId = songId.toString()
        )
    }

    private fun fetchLinkedNeteasePlaylist(playlistId: Long): PlaylistSummary {
        return runCatching {
            parseLinkedNeteasePlaylist(
                raw = neteaseClient.getPlaylistDetail(playlistId),
                fallbackId = playlistId
            )
        }.logFallback(TAG) { "linked NetEase playlist metadata failed: id=$playlistId" }.getOrElse {
            PlaylistSummary(
                id = playlistId,
                name = app.getString(CoreCommonR.string.explore_link_netease_playlist_fallback, playlistId),
                picUrl = "",
                playCount = 0L,
                trackCount = 0
            )
        }
    }

    private fun fetchLinkedNeteaseArtist(artistId: Long): NeteaseSearchArtistResult {
        return runCatching {
            parseLinkedNeteaseArtist(
                raw = neteaseClient.getArtistDetail(artistId),
                fallbackId = artistId,
                fallbackName = app.getString(CoreCommonR.string.explore_link_netease_artist_fallback, artistId)
            )
        }.logFallback(TAG) { "linked NetEase artist metadata failed: id=$artistId" }.getOrElse {
            NeteaseSearchArtistResult(
                artist = NeteaseArtistSummary(
                    id = artistId,
                    name = app.getString(CoreCommonR.string.explore_link_netease_artist_fallback, artistId)
                ),
                picUrl = null,
                musicSize = 0,
                albumSize = 0
            )
        }
    }

    private suspend fun fetchLinkedBiliVideo(
        target: ExploreLinkTarget.BiliVideo
    ): ExploreSearchResult {
        val info = target.bvid
            ?.let { biliClient.getVideoBasicInfoByBvid(it) }
            ?: target.avid
                ?.let { biliClient.getVideoBasicInfoByAvid(it) }
            ?: error(app.getString(CoreCommonR.string.explore_link_invalid))
        val collectionTarget = info.toExploreLinkCollectionTarget(target)
        if (collectionTarget != null) {
            return ExploreSearchResult.BilibiliPlaylist(
                fetchLinkedBiliCollection(
                    ownerMid = collectionTarget.ownerMid,
                    seasonId = collectionTarget.seasonId
                )
            )
        }
        return ExploreSearchResult.Song(info.toExploreLinkSong(target))
    }

    private suspend fun fetchLinkedBiliFavoriteFolder(mediaId: Long): BiliPlaylist {
        val folder = biliClient.getFavFolderInfo(mediaId)
        return folder.toExploreBiliPlaylist(BiliPlaylistKind.CREATED_FAVORITE)
    }

    private suspend fun fetchLinkedBiliFavoriteFolder(
        ownerMid: Long,
        folderId: Long
    ): BiliPlaylist {
        val created = biliClient.getUserCreatedFavFolders(ownerMid)
        created.firstOrNull { it.fid == folderId || it.mediaId == folderId }?.let { folder ->
            return hydrateLinkedBiliFolder(folder, BiliPlaylistKind.CREATED_FAVORITE)
        }

        val collected = runCatching {
            biliClient.getUserCollectedFavFolders(ownerMid)
        }.logFallback(TAG) { "linked Bilibili collected folders failed: mid=$ownerMid" }.getOrDefault(emptyList())
        collected.firstOrNull { it.fid == folderId || it.mediaId == folderId }?.let { folder ->
            return hydrateLinkedBiliFolder(folder, BiliPlaylistKind.COLLECTED_FAVORITE)
        }
        error(app.getString(CoreCommonR.string.explore_link_invalid))
    }

    private suspend fun hydrateLinkedBiliFolder(
        folder: FavFolder,
        fallbackKind: BiliPlaylistKind
    ): BiliPlaylist {
        if (folder.itemType == BILI_RESOURCE_TYPE_COLLECTION) {
            return fetchLinkedBiliCollection(folder.mid, folder.mediaId)
        }
        val detail = runCatching {
            biliClient.getFavFolderInfo(folder.mediaId)
        }.logFallback(TAG) { "linked Bilibili folder detail failed: mediaId=${folder.mediaId}" }.getOrDefault(folder)
        return detail.toExploreBiliPlaylist(fallbackKind)
    }

    private suspend fun fetchLinkedBiliCollection(
        ownerMid: Long,
        seasonId: Long
    ): BiliPlaylist {
        val page = biliClient.getCollectionArchives(
            mid = ownerMid,
            seasonId = seasonId,
            page = 1
        )
        val meta = page.meta
        return BiliPlaylist(
            mediaId = meta.seasonId.takeIf { it > 0L } ?: seasonId,
            fid = 0L,
            mid = meta.mid.takeIf { it > 0L } ?: ownerMid,
            title = meta.title.ifBlank {
                app.getString(CoreCommonR.string.explore_link_bili_playlist_fallback, seasonId)
            },
            count = meta.total,
            coverUrl = meta.coverUrl,
            kind = BiliPlaylistKind.COLLECTION
        )
    }

    private fun FavFolder.toExploreBiliPlaylist(
        fallbackKind: BiliPlaylistKind
    ): BiliPlaylist {
        val resolvedKind = if (itemType == BILI_RESOURCE_TYPE_COLLECTION) {
            BiliPlaylistKind.COLLECTION
        } else {
            fallbackKind
        }
        return BiliPlaylist(
            mediaId = mediaId,
            fid = fid,
            mid = mid,
            title = title.ifBlank {
                app.getString(CoreCommonR.string.explore_link_bili_playlist_fallback, mediaId)
            },
            count = count,
            coverUrl = coverUrl.replaceFirst("http://", "https://"),
            kind = resolvedKind,
            subtitle = upperName
        )
    }

    private suspend fun fetchLinkedYouTubeVideo(target: ExploreLinkTarget.YouTubeVideo): SongItem {
        val matched = runCatching {
            AppContainer.youtubeMusicClient.search(target.videoId, limit = 5)
                .firstOrNull { it.videoId == target.videoId }
        }.logFallback(TAG) { "linked YouTube video search failed: videoId=${target.videoId}" }.getOrNull()
        if (matched != null) {
            val matchedSong = matched.toSongItem(app)
            return matchedSong.copy(
                coverUrl = matchedSong.coverUrl ?: youtubeMusicThumbnailUrl(matched.videoId),
                originalCoverUrl = matchedSong.originalCoverUrl
                    ?: youtubeMusicThumbnailUrl(matched.videoId),
                mediaUri = buildYouTubeMusicMediaUri(
                    videoId = matched.videoId,
                    playlistId = target.playlistId
                ),
                playlistContextId = target.playlistId
            )
        }

        val metadata = runCatching {
            AppContainer.youtubeMusicClient.getVideoMetadata(target.videoId)
        }.logFallback(TAG) { "linked YouTube video metadata failed: videoId=${target.videoId}" }.getOrNull()
        val displayAlbum = app.getString(CoreCommonR.string.youtube_search_type_video)
        val displayName = metadata?.title.orEmpty().ifBlank {
            app.getString(CoreCommonR.string.explore_link_youtube_video_fallback, target.videoId)
        }
        val displayArtist = metadata?.authorName.orEmpty().ifBlank { "YouTube" }
        val coverUrl = metadata?.thumbnailUrl.orEmpty().ifBlank {
            youtubeMusicThumbnailUrl(target.videoId)
        }
        return SongItem(
            id = stableYouTubeMusicId(target.videoId),
            name = displayName,
            artist = displayArtist,
            album = displayAlbum,
            albumId = stableYouTubeMusicId("${target.videoId}|$displayAlbum"),
            durationMs = 0L,
            coverUrl = coverUrl,
            mediaUri = buildYouTubeMusicMediaUri(
                videoId = target.videoId,
                playlistId = target.playlistId
            ),
            originalName = displayName,
            originalArtist = displayArtist,
            originalCoverUrl = coverUrl,
            channelId = "youtubeMusic",
            audioId = target.videoId,
            playlistContextId = target.playlistId
        )
    }

    private suspend fun fetchLinkedYouTubePlaylist(playlistId: String): YouTubeMusicPlaylist {
        val browseId = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
        return runCatching {
            val detail = AppContainer.youtubeMusicClient.getPlaylistDetailPreview(browseId)
            YouTubeMusicPlaylist(
                browseId = detail.browseId.ifBlank { browseId },
                playlistId = detail.playlistId.ifBlank { playlistId.removePrefix("VL") },
                title = detail.title.ifBlank {
                    app.getString(CoreCommonR.string.explore_link_youtube_playlist_fallback, playlistId)
                },
                subtitle = detail.subtitle,
                coverUrl = detail.coverUrl,
                trackCount = detail.trackCount ?: detail.tracks.size
            )
        }.logFallback(TAG) { "linked YouTube playlist metadata failed: browseId=$browseId" }.getOrElse {
            YouTubeMusicPlaylist(
                browseId = browseId,
                playlistId = playlistId.removePrefix("VL"),
                title = app.getString(CoreCommonR.string.explore_link_youtube_playlist_fallback, playlistId),
                subtitle = "",
                coverUrl = "",
                trackCount = 0
            )
        }
    }

    private fun parseLinkedNeteasePlaylist(
        raw: String,
        fallbackId: Long
    ): PlaylistSummary {
        val root = JSONObject(raw)
        val playlist = root.optJSONObject("playlist")
            ?: return PlaylistSummary(
                id = fallbackId,
                name = app.getString(CoreCommonR.string.explore_link_netease_playlist_fallback, fallbackId),
                picUrl = "",
                playCount = 0L,
                trackCount = 0
            )
        return PlaylistSummary(
            id = playlist.optLong("id", fallbackId),
            name = playlist.optString(
                "name",
                app.getString(CoreCommonR.string.explore_link_netease_playlist_fallback, fallbackId)
            ),
            picUrl = playlist.optString("coverImgUrl", "")
                .replaceFirst("http://", "https://"),
            playCount = playlist.optLong("playCount", 0L),
            trackCount = playlist.optInt("trackCount", 0)
        )
    }

    private suspend fun fetchNeteaseSearchPage(
        keyword: String,
        matchQuery: String,
        page: Int,
        type: NeteaseExploreSearchType
    ): ExploreSearchFetchResult {
        val offset = (page - 1).coerceAtLeast(0) * NETEASE_SEARCH_PAGE_SIZE
        val raw = withContext(Dispatchers.IO) {
            neteaseClient.searchSongs(
                keyword = keyword,
                limit = NETEASE_SEARCH_PAGE_SIZE,
                offset = offset,
                type = type.apiType,
                usePersistedCookies = true
            )
        }
        val parsed = parseNeteaseSearchResults(raw, type)
        val items = if (type == NeteaseExploreSearchType.SONG) {
            rankExploreSongSearchResults(matchQuery, parsed.items.mapNotNull {
                (it as? ExploreSearchResult.Song)?.song
            }).map { ExploreSearchResult.Song(it) }
        } else {
            parsed.items
        }
        return ExploreSearchFetchResult(
            items = items,
            page = page,
            hasMore = hasMoreExploreSearchResults(
                totalCount = parsed.totalCount,
                loadedCount = offset + parsed.items.size,
                pageItemCount = parsed.items.size,
                pageSize = NETEASE_SEARCH_PAGE_SIZE
            )
        )
    }

    suspend fun getVideoInfoByAvid(avid: Long): VideoBasicInfo {
        return withContext(Dispatchers.IO) {
            biliClient.getVideoBasicInfoByAvid(avid)
        }
    }

    /**
     * 将 Bilibili 视频的分P转换为通用的 SongItem
     * @param page 分P信息
     * @param basicInfo 视频的基本信息
     * @param coverUrl 视频封面
     * @return 转换后的 SongItem
     */
    fun toSongItem(page: VideoPage, basicInfo: VideoBasicInfo, coverUrl: String): SongItem {
        return buildBiliPartSong(page, basicInfo, coverUrl)
    }

    private suspend fun fetchYouTubeSearchPage(
        keyword: String,
        matchQuery: String,
        type: YouTubeExploreSearchType,
        page: Int,
        cursor: YouTubeMusicSearchCursor? = null
    ): ExploreSearchFetchResult = withContext(Dispatchers.IO) {
        val client = AppContainer.youtubeMusicClient
        fun <T> YouTubeMusicSearchPage<T>.asExplorePage(items: List<ExploreSearchResult>) =
            ExploreSearchFetchResult(items, page, next != null, next)

        when (type) {
            YouTubeExploreSearchType.SONG,
            YouTubeExploreSearchType.VIDEO -> {
                val response = client.searchPage(keyword, requireNotNull(type.filter), cursor)
                val songs = rankExploreSongSearchResults(matchQuery, response.items.map { it.toSongItem(app) })
                response.asExplorePage(songs.map(ExploreSearchResult::Song))
            }
            YouTubeExploreSearchType.ALBUM,
            YouTubeExploreSearchType.FEATURED_PLAYLIST,
            YouTubeExploreSearchType.COMMUNITY_PLAYLIST -> {
                val response = client.searchCollectionsPage(keyword, requireNotNull(type.filter), cursor)
                response.asExplorePage(response.items.mapNotNull { it.toCreatorPlaylist() }.map(ExploreSearchResult::YouTubePlaylist))
            }
            YouTubeExploreSearchType.CREATOR -> {
                val response = client.searchCreatorsPage(keyword, cursor)
                response.asExplorePage(response.items.map(ExploreSearchResult::YouTubeCreator))
            }
        }
    }

    private fun searchYouTubeMusic(keyword: String, matchQuery: String, requestVersion: Long) {
        if (!youtubeEnabled) return
        val searchType = _uiState.value.selectedYouTubeMusicSearchType
        searchJob = viewModelScope.launch {
            try {
                val result = fetchYouTubeSearchPage(keyword, matchQuery, searchType, page = 1)
                NPLogger.d(TAG, "search YouTube success: request=$requestVersion, type=$searchType, count=${result.items.size}, hasMore=${result.hasMore}")
                updateSearchStateIfCurrent(requestVersion, SearchSource.YOUTUBE_MUSIC) {
                    nextYouTubeSearchCursor = result.nextYouTubeCursor
                    it.copy(
                        searching = false,
                        searchError = null,
                        searchLoadMoreError = null,
                        searchResults = result.songs,
                        searchItems = result.items,
                        searchPage = result.page,
                        searchHasMore = result.hasMore
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                NPLogger.e(TAG, "search YouTube failed: request=$requestVersion, type=$searchType, keyword=$keyword", e)
                updateSearchStateIfCurrent(requestVersion, SearchSource.YOUTUBE_MUSIC) {
                    it.copy(searching = false, searchError = searchErrorMessage(SearchSource.YOUTUBE_MUSIC, e))
                }
            }
        }
    }

    /** 加载 YouTube Music 歌单列表 */
    fun loadYtMusicPlaylists() {
        if (!youtubeEnabled) return
        if (ytMusicPlaylistsJob?.isActive == true) {
            ytMusicPlaylistsPending = true
            NPLogger.d(TAG, "loadYtMusicPlaylists coalesced while loading")
            return
        }
        ytMusicPlaylistsPending = false
        _uiState.value = _uiState.value.copy(ytMusicPlaylistsLoading = true, ytMusicPlaylistsError = null)
        NPLogger.d(TAG, "loadYtMusicPlaylists start")
        ytMusicPlaylistsJob = viewModelScope.launch {
            try {
                val library = withContext(Dispatchers.IO) {
                    AppContainer.youtubeMusicClient.getExplorePlaylists()
                }
                val playlists = library.map { pl ->
                    YouTubeMusicPlaylist(
                        browseId = pl.browseId,
                        playlistId = pl.playlistId,
                        title = pl.title,
                        subtitle = pl.subtitle,
                        coverUrl = pl.coverUrl,
                        trackCount = pl.trackCount ?: 0
                    )
                }
                NPLogger.d(TAG, "loadYtMusicPlaylists success: count=${playlists.size}")
                _uiState.value = _uiState.value.copy(
                    ytMusicPlaylistsLoading = false,
                    ytMusicPlaylists = playlists,
                    ytMusicPlaylistsError = null
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                NPLogger.e(TAG, "loadYtMusicPlaylists failed", e)
                _uiState.value = _uiState.value.copy(
                    ytMusicPlaylistsLoading = false,
                    ytMusicPlaylistsError = feedbackText(CoreCommonR.string.error_youtube_search,
                        e.message ?: feedbackText(CoreCommonR.string.github_sync_failed_message))
                )
            } finally {
                val completedJob = coroutineContext[Job]
                if (ytMusicPlaylistsJob === completedJob) {
                    ytMusicPlaylistsJob = null
                    if (ytMusicPlaylistsPending && youtubeEnabled) {
                        ytMusicPlaylistsPending = false
                        loadYtMusicPlaylists()
                    }
                }
            }
        }
    }

    private fun disableYouTubeSource() {
        if (_uiState.value.selectedSearchSource == SearchSource.YOUTUBE_MUSIC) {
            searchJob?.cancel()
            searchMoreJob?.cancel()
            invalidateSearchRequest()
        }
        ytMusicPlaylistsJob?.cancel()
        ytMusicPlaylistsJob = null
        ytMusicPlaylistsPending = false
        _uiState.value = _uiState.value.withYouTubeDisabled()
    }

    private fun searchErrorMessage(source: SearchSource, error: Exception): UiText {
        val fallback = error.message ?: feedbackText(CoreCommonR.string.github_sync_failed_message)
        return when (source) {
            SearchSource.NETEASE -> feedbackText(CoreCommonR.string.error_netease_search, neteaseSearchFailureReason(error))
            SearchSource.BILIBILI -> feedbackText(CoreCommonR.string.error_bilibili_search, fallback)
            SearchSource.YOUTUBE_MUSIC -> feedbackText(CoreCommonR.string.error_youtube_search, fallback)
            SearchSource.MUSIC_SERVER -> feedbackText(CoreCommonR.string.server_action_failed)
            SearchSource.LINK_RECOGNITION -> feedbackText(CoreCommonR.string.error_link_recognition, fallback)
        }
    }

    /** 切换网易云探索一级栏目（「歌单」 / 「歌曲」排行榜） */
    fun setNeteaseExploreSection(sectionKey: String) {
        val target = NeteaseExploreSection.fromKey(sectionKey)
        val current = _uiState.value
        val hasCached = when (target) {
            NeteaseExploreSection.PLAYLISTS ->
                current.neteaseExplorePlaylists.isNotEmpty() || current.neteaseExploreLoginRequired
            NeteaseExploreSection.SONGS -> current.neteaseToplistGroups.isNotEmpty()
        }
        if (current.neteaseSelectedSection == target.key && (hasCached || current.neteaseExploreLoading)) {
            return
        }
        if (hasCached) {
            neteaseExploreJob?.cancel()
            neteaseExploreLoadMoreJob?.cancel()
            _uiState.value = current.copy(
                neteaseSelectedSection = target.key,
                neteaseExploreLoading = false,
                neteaseExploreRefreshing = false,
                neteaseExploreLoadingMore = false,
                neteaseExploreError = null
            )
            return
        }
        loadNeteaseExplore(sectionKey = target.key, force = true)
    }

    /** 选择网易云歌单二级标签 */
    fun selectNeteasePlaylistTag(tagKey: String) {
        val target = NeteaseExplorePlaylistTag.fromKey(tagKey)
        val current = _uiState.value
        if (
            current.neteaseSelectedSection == NeteaseExploreSection.PLAYLISTS.key &&
            current.neteaseSelectedPlaylistTag == target.key &&
            current.neteaseExploreLoading &&
            !current.neteaseExploreRefreshing
        ) {
            return
        }
        loadNeteaseExplore(
            sectionKey = NeteaseExploreSection.PLAYLISTS.key,
            playlistTagKey = target.key,
            force = true
        )
    }

    /** 选择网易云排行榜分类标签 */
    fun selectNeteaseToplistGroup(groupName: String) {
        val current = _uiState.value
        val resolved = resolveSelectedNeteaseToplistGroup(current.neteaseToplistGroups, groupName)
        if (resolved == current.neteaseSelectedToplistGroup && current.neteaseSelectedSection == NeteaseExploreSection.SONGS.key) {
            return
        }
        _uiState.value = current.copy(
            neteaseSelectedSection = NeteaseExploreSection.SONGS.key,
            neteaseSelectedToplistGroup = resolved
        )
    }

    fun refreshNeteaseExplore() = loadNeteaseExplore(isRefresh = true, force = true)

    fun loadNeteaseExplore(
        sectionKey: String? = null,
        playlistTagKey: String? = null,
        force: Boolean = false,
        isRefresh: Boolean = false
    ) {
        neteaseExploreActive = true
        val current = _uiState.value
        val targetSection = NeteaseExploreSection.fromKey(sectionKey ?: current.neteaseSelectedSection)
        val targetTag = NeteaseExplorePlaylistTag.fromKey(playlistTagKey ?: current.neteaseSelectedPlaylistTag)
        val cookies = neteaseRepo.getCookiesOnce()
        val hasLogin = !cookies["MUSIC_U"].isNullOrBlank()
        if (!force && current.neteaseBrowseInitialized && neteaseExploreLastCookies == cookies) {
            return
        }
        if (
            !isRefresh &&
            neteaseExploreJob?.isActive == true &&
            current.neteaseSelectedSection == targetSection.key &&
            (targetSection == NeteaseExploreSection.SONGS || current.neteaseSelectedPlaylistTag == targetTag.key) &&
            neteaseExploreLastCookies == cookies
        ) {
            return
        }
        neteaseExploreLastCookies = cookies.toMap()
        val requestVersion = ++neteaseExploreRequestVersion
        neteaseExploreJob?.cancel()
        neteaseExploreLoadMoreJob?.cancel()
        when (targetSection) {
            NeteaseExploreSection.PLAYLISTS -> launchNeteasePlaylistExploreLoad(
                targetTag = targetTag,
                hasLogin = hasLogin,
                isRefresh = isRefresh,
                requestVersion = requestVersion
            )
            NeteaseExploreSection.SONGS -> launchNeteaseToplistExploreLoad(
                isRefresh = isRefresh,
                requestVersion = requestVersion
            )
        }
    }

    private fun launchNeteasePlaylistExploreLoad(
        targetTag: NeteaseExplorePlaylistTag,
        hasLogin: Boolean,
        isRefresh: Boolean,
        requestVersion: Long
    ) {
        val current = _uiState.value
        val sameContext = current.neteaseSelectedSection == NeteaseExploreSection.PLAYLISTS.key &&
            current.neteaseSelectedPlaylistTag == targetTag.key
        val previousPlaylists = current.neteaseExplorePlaylists
        _uiState.value = current.copy(
            neteaseBrowseInitialized = true,
            neteaseSelectedSection = NeteaseExploreSection.PLAYLISTS.key,
            neteaseSelectedPlaylistTag = targetTag.key,
            neteaseExplorePlaylists = if (sameContext && isRefresh) previousPlaylists else emptyList(),
            neteaseExploreLoading = !isRefresh,
            neteaseExploreRefreshing = isRefresh,
            neteaseExploreLoadingMore = false,
            neteaseExploreHasMore = if (sameContext && isRefresh) current.neteaseExploreHasMore else false,
            neteaseExploreOffset = if (sameContext && isRefresh) current.neteaseExploreOffset else 0,
            neteaseExploreLastTime = if (sameContext && isRefresh) current.neteaseExploreLastTime else 0L,
            neteaseExploreLoginRequired = false,
            neteaseExploreError = null
        )
        neteaseExploreJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    loadNeteaseExplorePlaylistPage(
                        client = highQualityClient(),
                        tag = targetTag,
                        hasLogin = hasLogin,
                        offset = 0,
                        lastTime = 0L
                    )
                }
                if (requestVersion != neteaseExploreRequestVersion) return@launch
                if (result.requiresLogin) {
                    _uiState.value = _uiState.value.copy(
                        neteaseExplorePlaylists = emptyList(),
                        neteaseExploreLoading = false,
                        neteaseExploreRefreshing = false,
                        neteaseExploreHasMore = false,
                        neteaseExploreLoginRequired = true,
                        neteaseExploreError = null
                    )
                    return@launch
                }
                val unique = mergeUniquePlaylists(emptyList(), result.playlists)
                _uiState.value = _uiState.value.copy(
                    neteaseExplorePlaylists = unique,
                    neteaseExploreLoading = false,
                    neteaseExploreRefreshing = false,
                    neteaseExploreLoadingMore = false,
                    neteaseExploreHasMore = result.hasMore,
                    neteaseExploreOffset = result.nextOffset,
                    neteaseExploreLastTime = result.nextLastTime,
                    neteaseExploreLoginRequired = false,
                    neteaseExploreError = null
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestVersion != neteaseExploreRequestVersion) return@launch
                NPLogger.e(TAG, "loadNeteasePlaylists failed: tag=${targetTag.key}", e)
                val keepPrevious = isRefresh && sameContext && previousPlaylists.isNotEmpty()
                _uiState.value = _uiState.value.copy(
                    neteaseExplorePlaylists = if (keepPrevious) previousPlaylists else emptyList(),
                    neteaseExploreLoading = false,
                    neteaseExploreRefreshing = false,
                    neteaseExploreLoadingMore = false,
                    neteaseExploreError = buildHomeErrorText(e)
                )
            }
        }
    }

    private fun launchNeteaseToplistExploreLoad(
        isRefresh: Boolean,
        requestVersion: Long
    ) {
        val current = _uiState.value
        val previousGroups = current.neteaseToplistGroups
        val fallbackGroupName = app.getString(moe.ouom.neriplayer.R.string.explore_netease_toplist_fallback_group)
        _uiState.value = current.copy(
            neteaseBrowseInitialized = true,
            neteaseSelectedSection = NeteaseExploreSection.SONGS.key,
            neteaseExploreLoading = !isRefresh,
            neteaseExploreRefreshing = isRefresh,
            neteaseExploreLoadingMore = false,
            neteaseExploreLoginRequired = false,
            neteaseExploreError = null
        )
        neteaseExploreJob = viewModelScope.launch {
            try {
                val groups = withContext(Dispatchers.IO) {
                    loadNeteaseToplistDirectory(
                        client = highQualityClient(),
                        fallbackGroupName = fallbackGroupName
                    )
                }
                if (requestVersion != neteaseExploreRequestVersion) return@launch
                val state = _uiState.value
                _uiState.value = state.copy(
                    neteaseToplistGroups = groups,
                    neteaseSelectedToplistGroup = resolveSelectedNeteaseToplistGroup(
                        groups = groups,
                        preferredGroupName = state.neteaseSelectedToplistGroup
                    ),
                    neteaseExploreLoading = false,
                    neteaseExploreRefreshing = false,
                    neteaseExploreError = null
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestVersion != neteaseExploreRequestVersion) return@launch
                NPLogger.e(TAG, "loadNeteaseToplists failed", e)
                val keepPrevious = isRefresh && previousGroups.isNotEmpty()
                _uiState.value = _uiState.value.copy(
                    neteaseToplistGroups = if (keepPrevious) previousGroups else emptyList(),
                    neteaseExploreLoading = false,
                    neteaseExploreRefreshing = false,
                    neteaseExploreError = buildHomeErrorText(e)
                )
            }
        }
    }

    fun loadMoreNeteaseExplore() {
        val current = _uiState.value
        if (NeteaseExploreSection.fromKey(current.neteaseSelectedSection) != NeteaseExploreSection.PLAYLISTS) {
            return
        }
        val tag = NeteaseExplorePlaylistTag.fromKey(current.neteaseSelectedPlaylistTag)
        if (!tag.supportsPagination ||
            !current.neteaseExploreHasMore ||
            current.neteaseExploreLoading ||
            current.neteaseExploreRefreshing ||
            current.neteaseExploreLoadingMore ||
            neteaseExploreLoadMoreJob?.isActive == true
        ) {
            return
        }
        if (tag == NeteaseExplorePlaylistTag.HIGH_QUALITY && current.neteaseExploreLastTime <= 0L) {
            return
        }
        val hasLogin = !neteaseRepo.getCookiesOnce()["MUSIC_U"].isNullOrBlank()
        val requestVersion = neteaseExploreRequestVersion
        val offset = current.neteaseExploreOffset
        val lastTime = current.neteaseExploreLastTime
        _uiState.value = current.copy(neteaseExploreLoadingMore = true)
        neteaseExploreLoadMoreJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    loadNeteaseExplorePlaylistPage(
                        client = highQualityClient(),
                        tag = tag,
                        hasLogin = hasLogin,
                        offset = offset,
                        lastTime = lastTime
                    )
                }
                if (requestVersion != neteaseExploreRequestVersion) return@launch
                val state = _uiState.value
                val merged = mergeUniquePlaylists(state.neteaseExplorePlaylists, result.playlists)
                val addedAny = merged.size > state.neteaseExplorePlaylists.size
                val advancedCursor = if (tag == NeteaseExplorePlaylistTag.HIGH_QUALITY) {
                    result.nextLastTime > 0L && result.nextLastTime != lastTime
                } else {
                    result.nextOffset > offset
                }
                _uiState.value = state.copy(
                    neteaseExplorePlaylists = merged,
                    neteaseExploreLoadingMore = false,
                    neteaseExploreHasMore = result.hasMore && addedAny && advancedCursor,
                    neteaseExploreOffset = result.nextOffset,
                    neteaseExploreLastTime = if (result.nextLastTime > 0L) result.nextLastTime else state.neteaseExploreLastTime
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                NPLogger.w(TAG, "loadMoreNeteaseExplore failed: tag=${tag.key}", e)
                if (requestVersion != neteaseExploreRequestVersion) return@launch
                _uiState.value = _uiState.value.copy(
                    neteaseExploreLoadingMore = false,
                    neteaseExploreHasMore = false
                )
            }
        }
    }

    fun setBiliExploreSection(sectionKey: String) {
        val targetSection = BiliExploreSection.fromKey(sectionKey)
        val current = _uiState.value
        if (current.biliSelectedSection == targetSection.key &&
            (current.biliVideos.isNotEmpty() || current.biliLoading || current.biliLoginRequired)
        ) {
            return
        }
        loadBiliExplore(
            tagKey = current.biliSelectedTag,
            sectionKey = targetSection.key,
            force = true
        )
    }

    fun loadBiliExplore(
        tagKey: String? = null,
        sectionKey: String? = null,
        force: Boolean = false
    ) {
        biliExploreInitialized = true
        val current = _uiState.value
        val section = BiliExploreSection.fromKey(sectionKey ?: current.biliSelectedSection)
        val tag = BiliExploreTag.fromKey(tagKey ?: current.biliSelectedTag)
        val sameContext = current.biliSelectedSection == section.key && current.biliSelectedTag == tag.key
        if (!force && sameContext && (current.biliVideos.isNotEmpty() || current.biliLoading || current.biliLoginRequired)) {
            return
        }
        val requestVersion = ++biliExploreRequestVersion
        biliExploreJob?.cancel()
        biliExploreLoadMoreJob?.cancel()
        val isRefresh = force && sameContext && (current.biliVideos.isNotEmpty() || current.biliLoginRequired)
        _uiState.value = current.copy(
            biliSelectedSection = section.key,
            biliSelectedTag = tag.key,
            biliLoading = !isRefresh,
            biliRefreshing = isRefresh,
            biliLoadingMore = false,
            biliLoginRequired = false,
            biliError = null
        )
        biliExploreJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    loadBiliExplorePage(biliExploreClient(), tag, page = 1, section = section, offset = "")
                }
                if (requestVersion != biliExploreRequestVersion) return@launch
                if (result.requiresLogin) {
                    _uiState.value = _uiState.value.copy(
                        biliVideos = emptyList(),
                        biliSongs = emptyList(),
                        biliLoading = false,
                        biliRefreshing = false,
                        biliLoadingMore = false,
                        biliHasMore = false,
                        biliPage = 1,
                        biliDynamicOffset = "",
                        biliPersonalized = false,
                        biliLoginRequired = true,
                        biliError = null
                    )
                    return@launch
                }
                val keepOldOnEmptyRefresh = isRefresh && result.videos.isEmpty() && _uiState.value.biliVideos.isNotEmpty()
                _uiState.value = _uiState.value.copy(
                    biliVideos = if (keepOldOnEmptyRefresh) _uiState.value.biliVideos else result.videos,
                    biliSongs = if (keepOldOnEmptyRefresh) _uiState.value.biliSongs else result.songs,
                    biliLoading = false,
                    biliRefreshing = false,
                    biliLoadingMore = false,
                    biliHasMore = result.hasMore,
                    biliPage = 1,
                    biliDynamicOffset = result.nextOffset,
                    biliPersonalized = result.personalized,
                    biliLoginRequired = false,
                    biliError = null
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestVersion != biliExploreRequestVersion) return@launch
                NPLogger.e(TAG, "loadBiliExplore failed: section=${section.key}, tag=${tag.key}", e)
                _uiState.value = _uiState.value.copy(
                    biliLoading = false,
                    biliRefreshing = false,
                    biliLoadingMore = false,
                    biliError = buildHomeErrorText(e)
                )
            }
        }
    }

    fun refreshBiliExplore() {
        val current = _uiState.value
        loadBiliExplore(
            tagKey = current.biliSelectedTag,
            sectionKey = current.biliSelectedSection,
            force = true
        )
    }

    fun loadMoreBiliExplore() {
        val current = _uiState.value
        val section = BiliExploreSection.fromKey(current.biliSelectedSection)
        val tag = BiliExploreTag.fromKey(current.biliSelectedTag)
        val usesCursor = section == BiliExploreSection.DYNAMIC || tag != BiliExploreTag.RECOMMEND
        if (current.biliLoginRequired ||
            !current.biliHasMore ||
            current.biliLoading ||
            current.biliLoadingMore ||
            biliExploreJob?.isActive == true ||
            biliExploreLoadMoreJob?.isActive == true
        ) {
            return
        }
        if (usesCursor && current.biliDynamicOffset.isBlank()) {
            return
        }
        val nextPage = current.biliPage + 1
        val currentOffset = current.biliDynamicOffset
        val requestVersion = biliExploreRequestVersion
        _uiState.value = current.copy(biliLoadingMore = true)
        biliExploreLoadMoreJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    loadBiliExplorePage(biliExploreClient(), tag, page = nextPage, section = section, offset = currentOffset)
                }
                if (requestVersion != biliExploreRequestVersion) return@launch
                if (result.requiresLogin) {
                    _uiState.value = _uiState.value.copy(
                        biliVideos = emptyList(),
                        biliSongs = emptyList(),
                        biliLoading = false,
                        biliRefreshing = false,
                        biliLoadingMore = false,
                        biliHasMore = false,
                        biliPage = 1,
                        biliDynamicOffset = "",
                        biliPersonalized = false,
                        biliLoginRequired = true
                    )
                    return@launch
                }
                val state = _uiState.value
                val mergedVideos = mergeUniqueBiliVideos(state.biliVideos, result.videos)
                val advancedCursor = !usesCursor ||
                    (result.nextOffset.isNotBlank() && result.nextOffset != currentOffset)
                _uiState.value = state.copy(
                    biliVideos = mergedVideos,
                    biliSongs = mergedVideos.map { it.toExploreSongItem() },
                    biliLoadingMore = false,
                    biliHasMore = result.hasMore &&
                        mergedVideos.size > state.biliVideos.size &&
                        advancedCursor,
                    biliPage = nextPage,
                    biliDynamicOffset = result.nextOffset,
                    biliPersonalized = result.personalized,
                    biliLoginRequired = false
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                NPLogger.w(TAG, "loadMoreBiliExplore failed: section=${section.key}, page=$nextPage", e)
                if (requestVersion != biliExploreRequestVersion) return@launch
                _uiState.value = _uiState.value.copy(
                    biliLoadingMore = false,
                    biliHasMore = false
                )
            }
        }
    }
}
