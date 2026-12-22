package moe.ouom.neriplayer.ui.screen.tab.explore

import moe.ouom.neriplayer.ui.theme.neriRoundedShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import moe.ouom.neriplayer.common.R as CoreCommonR
import moe.ouom.neriplayer.data.model.SongItem
import moe.ouom.neriplayer.data.model.netease.toplist.NeteaseToplistChart
import moe.ouom.neriplayer.data.model.netease.toplist.NeteaseToplistGroup
import moe.ouom.neriplayer.ui.navigation.LocalMiniPlayerHeight
import moe.ouom.neriplayer.ui.viewmodel.tab.BiliExploreSection
import moe.ouom.neriplayer.ui.viewmodel.tab.ExploreUiState
import moe.ouom.neriplayer.ui.viewmodel.tab.ExploreViewModel
import moe.ouom.neriplayer.ui.viewmodel.tab.NeteaseExplorePlaylistTag
import moe.ouom.neriplayer.ui.viewmodel.tab.NeteaseExploreSection
import moe.ouom.neriplayer.ui.viewmodel.tab.PlaylistSummary
import moe.ouom.neriplayer.ui.viewmodel.tab.SearchSource
import moe.ouom.neriplayer.ui.viewmodel.tab.YouTubeMusicPlaylist
import moe.ouom.neriplayer.ui.viewmodel.tab.toPlaylistSummary
import moe.ouom.neriplayer.ui.i18n.asString
import moe.ouom.neriplayer.ui.haptic.HapticIconButton
import moe.ouom.neriplayer.ui.haptic.HapticTextButton
import moe.ouom.neriplayer.ui.screen.tab.home.HomeFeaturedArtwork
import moe.ouom.neriplayer.ui.screen.tab.home.PlaylistCard
import moe.ouom.neriplayer.ui.screen.tab.home.homeFeaturedLabelBackdropRequest
import moe.ouom.neriplayer.ui.theme.NeriDesign
import moe.ouom.neriplayer.util.media.fastScrollableImageRequest
import moe.ouom.neriplayer.R as AppR

internal data class NeteaseBrowseState(
    val selectedSection: String,
    val selectedPlaylistTag: String,
    val playlists: List<PlaylistSummary>,
    val toplistGroups: List<NeteaseToplistGroup>,
    val selectedToplistGroup: String,
    val loading: Boolean,
    val refreshing: Boolean,
    val loadingMore: Boolean,
    val hasMore: Boolean,
    val loginRequired: Boolean,
    val error: String?
)

@Composable
internal fun ExploreUiState.neteaseBrowseState() = NeteaseBrowseState(
    selectedSection = neteaseSelectedSection,
    selectedPlaylistTag = neteaseSelectedPlaylistTag,
    playlists = neteaseExplorePlaylists,
    toplistGroups = neteaseToplistGroups,
    selectedToplistGroup = neteaseSelectedToplistGroup,
    loading = neteaseExploreLoading,
    refreshing = neteaseExploreRefreshing,
    loadingMore = neteaseExploreLoadingMore,
    hasMore = neteaseExploreHasMore,
    loginRequired = neteaseExploreLoginRequired,
    error = neteaseExploreError?.asString()
)

internal data class YouTubeBrowseState(
    val playlists: List<YouTubeMusicPlaylist>,
    val loading: Boolean,
    val error: String?
)

internal val ExploreBrowseContentMaxWidth = 1240.dp

internal fun Modifier.exploreCenteredMaxWidth(maxWidth: Dp): Modifier = this
    .fillMaxSize()
    .wrapContentWidth(Alignment.CenterHorizontally)
    .widthIn(max = maxWidth)
    .fillMaxSize()

@Composable
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
internal fun NeteaseExploreContent(
    gridState: LazyGridState,
    browse: NeteaseBrowseState,
    favoriteKeys: Set<String>,
    onSectionSelected: (String) -> Unit,
    onPlaylistTagSelected: (String) -> Unit,
    onToplistGroupSelected: (String) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onPlaylistClick: (PlaylistSummary) -> Unit,
    onChartClick: (NeteaseToplistChart) -> Unit,
    onShowSnackbar: (String) -> Unit,
    offlineMode: Boolean,
    tagChipSelectedAlpha: Float,
    tagChipUnselectedAlpha: Float,
    tagChipBorderAlpha: Float,
    isTabletLayout: Boolean = false
) {
    val miniPlayerHeight = LocalMiniPlayerHeight.current
    val gridHorizontalPadding = if (isTabletLayout) 56.dp else 16.dp
    val gridMinCellSize = if (isTabletLayout) 170.dp else 150.dp
    val gridSpacing = if (isTabletLayout) 16.dp else 12.dp
    val tagListState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val currentSection = NeteaseExploreSection.fromKey(browse.selectedSection)
    val activeToplistGroup = remember(browse.toplistGroups, browse.selectedToplistGroup) {
        browse.toplistGroups.firstOrNull { it.name == browse.selectedToplistGroup }
            ?: browse.toplistGroups.firstOrNull()
    }
    val charts = activeToplistGroup?.charts.orEmpty()
    val shouldLoadMore by remember(
        gridState,
        currentSection,
        browse.playlists.size,
        browse.hasMore,
        browse.loading,
        browse.loadingMore,
        browse.refreshing
    ) {
        derivedStateOf {
            if (
                currentSection != NeteaseExploreSection.PLAYLISTS ||
                !browse.hasMore ||
                browse.loading ||
                browse.loadingMore ||
                browse.refreshing ||
                browse.playlists.isEmpty()
            ) {
                false
            } else {
                val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
                lastVisible >= (browse.playlists.size - 4).coerceAtLeast(0)
            }
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            onLoadMore()
        }
    }

    Column(modifier = Modifier.exploreCenteredMaxWidth(ExploreBrowseContentMaxWidth)) {
        NeteaseExploreHeader(
            browse = browse,
            currentSection = currentSection,
            tagListState = tagListState,
            horizontalPadding = gridHorizontalPadding,
            tagChipSelectedAlpha = tagChipSelectedAlpha,
            tagChipUnselectedAlpha = tagChipUnselectedAlpha,
            tagChipBorderAlpha = tagChipBorderAlpha,
            onSectionSelected = { key ->
                coroutineScope.launch { gridState.scrollToItem(0) }
                onSectionSelected(key)
            },
            onPlaylistTagSelected = { key ->
                coroutineScope.launch { gridState.scrollToItem(0) }
                onPlaylistTagSelected(key)
            },
            onToplistGroupSelected = { groupName ->
                coroutineScope.launch { gridState.scrollToItem(0) }
                onToplistGroupSelected(groupName)
            },
            onRefresh = {
                coroutineScope.launch { gridState.scrollToItem(0) }
                onRefresh()
            }
        )

        PullToRefreshBox(
            isRefreshing = browse.refreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(gridMinCellSize),
                verticalArrangement = Arrangement.spacedBy(gridSpacing),
                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                contentPadding = PaddingValues(
                    start = gridHorizontalPadding,
                    end = gridHorizontalPadding,
                    top = 8.dp,
                    bottom = 16.dp + miniPlayerHeight
                ),
                modifier = Modifier.fillMaxSize()
            ) {
                when (currentSection) {
                    NeteaseExploreSection.PLAYLISTS -> addNeteasePlaylistGridItems(
                        browse = browse,
                        favoriteKeys = favoriteKeys,
                        offlineMode = offlineMode,
                        onPlaylistClick = onPlaylistClick,
                        onShowSnackbar = onShowSnackbar,
                        onRefresh = onRefresh
                    )
                    NeteaseExploreSection.SONGS -> addNeteaseToplistGridItems(
                        charts = charts,
                        browse = browse,
                        offlineMode = offlineMode,
                        onChartClick = onChartClick,
                        onRefresh = onRefresh
                    )
                }
            }
        }
    }
}

@Composable
private fun NeteaseExploreHeader(
    browse: NeteaseBrowseState,
    currentSection: NeteaseExploreSection,
    tagListState: LazyListState,
    horizontalPadding: Dp,
    tagChipSelectedAlpha: Float,
    tagChipUnselectedAlpha: Float,
    tagChipBorderAlpha: Float,
    onSectionSelected: (String) -> Unit,
    onPlaylistTagSelected: (String) -> Unit,
    onToplistGroupSelected: (String) -> Unit,
    onRefresh: () -> Unit
) {
    val showTagStartFade by remember { derivedStateOf { tagListState.canScrollBackward } }
    val showTagEndFade by remember { derivedStateOf { tagListState.canScrollForward } }
    val primarySections = listOf(
        NeteaseExploreSection.PLAYLISTS.key to stringResource(AppR.string.netease_section_playlists),
        NeteaseExploreSection.SONGS.key to stringResource(AppR.string.netease_section_songs)
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = horizontalPadding, end = horizontalPadding, top = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                primarySections.forEach { (key, label) ->
                    val selected = currentSection.key == key
                    ExploreTagChip(
                        label = label,
                        selected = selected,
                        onClick = { if (!selected) onSectionSelected(key) },
                        selectedAlpha = tagChipSelectedAlpha,
                        unselectedAlpha = tagChipUnselectedAlpha,
                        borderAlpha = tagChipBorderAlpha
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            HapticIconButton(
                onClick = onRefresh,
                enabled = !browse.loading && !browse.refreshing
            ) {
                if (browse.refreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = stringResource(AppR.string.explore_netease_refresh)
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyRow(
            state = tagListState,
            modifier = Modifier
                .fillMaxWidth()
                .exploreHorizontalEdgeFade(showStartFade = showTagStartFade, showEndFade = showTagEndFade),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when (currentSection) {
                NeteaseExploreSection.PLAYLISTS -> {
                    val tags = NeteaseExplorePlaylistTag.entries
                    itemsIndexed(
                        items = tags,
                        key = { _, tag -> tag.key },
                        contentType = { _, _ -> "explore:netease:playlist-tag" }
                    ) { _, tag ->
                        val selected = browse.selectedPlaylistTag == tag.key
                        ExploreTagChip(
                            label = stringResource(tag.titleRes),
                            selected = selected,
                            onClick = { if (!selected) onPlaylistTagSelected(tag.key) },
                            selectedAlpha = tagChipSelectedAlpha,
                            unselectedAlpha = tagChipUnselectedAlpha,
                            borderAlpha = tagChipBorderAlpha
                        )
                    }
                }
                NeteaseExploreSection.SONGS -> {
                    itemsIndexed(
                        items = browse.toplistGroups,
                        key = { _, group -> group.name },
                        contentType = { _, _ -> "explore:netease:toplist-group" }
                    ) { _, group ->
                        val selected = browse.selectedToplistGroup == group.name ||
                            (browse.selectedToplistGroup.isBlank() && browse.toplistGroups.firstOrNull()?.name == group.name)
                        ExploreTagChip(
                            label = group.name,
                            selected = selected,
                            onClick = { if (!selected) onToplistGroupSelected(group.name) },
                            selectedAlpha = tagChipSelectedAlpha,
                            unselectedAlpha = tagChipUnselectedAlpha,
                            borderAlpha = tagChipBorderAlpha
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            if (browse.loading && !browse.refreshing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.addNeteasePlaylistGridItems(
    browse: NeteaseBrowseState,
    favoriteKeys: Set<String>,
    offlineMode: Boolean,
    onPlaylistClick: (PlaylistSummary) -> Unit,
    onShowSnackbar: (String) -> Unit,
    onRefresh: () -> Unit
) {
    when {
        browse.playlists.isNotEmpty() -> {
            items(
                items = browse.playlists,
                key = { it.id },
                contentType = { "explore:netease:playlist-card" }
            ) { playlist ->
                PlaylistCard(
                    playlist = playlist,
                    isFavorite = favoriteKeys.contains("netease:${playlist.id}"),
                    onClick = { onPlaylistClick(playlist) },
                    onShowSnackbar = onShowSnackbar,
                    offlineMode = offlineMode
                )
            }
            if (browse.loadingMore) {
                item(span = { GridItemSpan(maxLineSpan) }, contentType = "explore:loading-more") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    }
                }
            }
        }
        browse.loading -> item(span = { GridItemSpan(maxLineSpan) }, contentType = "explore:loading") {
            Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        browse.loginRequired -> item(span = { GridItemSpan(maxLineSpan) }, contentType = "explore:login") {
            ExploreStatusMessage(
                message = stringResource(AppR.string.explore_netease_daily_login_required),
                isError = false,
                onRefresh = onRefresh
            )
        }
        browse.error != null -> item(span = { GridItemSpan(maxLineSpan) }, contentType = "explore:error") {
            ExploreStatusMessage(
                message = browse.error,
                isError = true,
                onRefresh = onRefresh
            )
        }
        else -> item(span = { GridItemSpan(maxLineSpan) }, contentType = "explore:empty") {
            ExploreStatusMessage(
                message = stringResource(CoreCommonR.string.home_bili_music_empty),
                isError = false,
                onRefresh = onRefresh
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.addNeteaseToplistGridItems(
    charts: List<NeteaseToplistChart>,
    browse: NeteaseBrowseState,
    offlineMode: Boolean,
    onChartClick: (NeteaseToplistChart) -> Unit,
    onRefresh: () -> Unit
) {
    when {
        charts.isNotEmpty() -> {
            items(
                items = charts,
                key = { it.id },
                contentType = { "explore:netease:toplist-card" }
            ) { chart ->
                NeteaseToplistChartCard(
                    chart = chart,
                    offlineMode = offlineMode,
                    onClick = { onChartClick(chart) }
                )
            }
        }
        browse.loading -> item(span = { GridItemSpan(maxLineSpan) }, contentType = "explore:loading") {
            Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        browse.error != null -> item(span = { GridItemSpan(maxLineSpan) }, contentType = "explore:error") {
            ExploreStatusMessage(
                message = browse.error,
                isError = true,
                onRefresh = onRefresh
            )
        }
        else -> item(span = { GridItemSpan(maxLineSpan) }, contentType = "explore:empty") {
            ExploreStatusMessage(
                message = stringResource(AppR.string.explore_netease_toplist_empty),
                isError = false,
                onRefresh = onRefresh
            )
        }
    }
}

@Composable
private fun NeteaseToplistChartCard(
    chart: NeteaseToplistChart,
    offlineMode: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val cleanStyle = NeriDesign.isClean
    val cardShape = if (cleanStyle) NeriDesign.tokens.cardShape else neriRoundedShape(8.dp)
    val coverRequest = remember(context, chart.coverUrl, offlineMode) {
        fastScrollableImageRequest(
            context = context,
            data = chart.coverUrl,
            sizePx = null,
            offlineMode = offlineMode
        )
    }
    val subtitleText = chart.updateFrequency.ifBlank {
        chart.description.ifBlank {
            stringResource(CoreCommonR.string.collection_track_count_format, chart.trackCount)
        }
    }

    Column(
        modifier = Modifier
            .clip(cardShape)
            .clickable(onClick = onClick)
    ) {
        if (cleanStyle) {
            val backdropRequest = remember(context, chart.coverUrl, offlineMode) {
                if (chart.coverUrl.isBlank()) {
                    null
                } else {
                    homeFeaturedLabelBackdropRequest(
                        context = context,
                        data = chart.coverUrl,
                        offlineMode = offlineMode
                    )
                }
            }
            HomeFeaturedArtwork(
                model = coverRequest,
                backdropModel = backdropRequest,
                title = chart.name,
                subtitle = subtitleText,
                clipToCardShape = false
            )
        } else {
            AsyncImage(
                model = coverRequest,
                contentDescription = chart.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(neriRoundedShape(8.dp))
            )
            Column(modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp, bottom = 4.dp)) {
                Text(
                    text = chart.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = subtitleText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun ExploreTagChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    selectedAlpha: Float,
    unselectedAlpha: Float,
    borderAlpha: Float,
    icon: ImageVector? = null
) {
    ExploreGlassPillSurface(
        fallbackColor = tagContainerColor(selected, selectedAlpha, unselectedAlpha),
        tintColor = tagTintColor(selected),
        contentColor = tagContentColor(selected),
        border = BorderStroke(1.dp, tagBorderColor(selected, borderAlpha)),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .height(32.dp)
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ExploreTagIcon(icon)
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun tagContainerColor(selected: Boolean, selectedAlpha: Float, unselectedAlpha: Float): Color {
    val colors = MaterialTheme.colorScheme
    return if (selected) colors.secondaryContainer.copy(alpha = selectedAlpha)
    else colors.surface.copy(alpha = unselectedAlpha)
}

@Composable
private fun tagTintColor(selected: Boolean): Color {
    val colors = MaterialTheme.colorScheme
    return if (selected) colors.secondaryContainer else colors.surface
}

@Composable
private fun tagContentColor(selected: Boolean): Color {
    val colors = MaterialTheme.colorScheme
    return if (selected) colors.onSecondaryContainer else colors.onSurface
}

@Composable
private fun tagBorderColor(selected: Boolean, borderAlpha: Float): Color {
    val colors = MaterialTheme.colorScheme
    return if (selected) colors.secondary.copy(alpha = borderAlpha)
    else colors.outline.copy(alpha = borderAlpha)
}

@Composable
private fun ExploreTagIcon(icon: ImageVector?) {
    if (icon == null) return
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(6.dp))
}

@Composable
internal fun YouTubeMusicExploreContent(
    browse: YouTubeBrowseState,
    onRetry: () -> Unit,
    onClick: (YouTubeMusicPlaylist) -> Unit,
    offlineMode: Boolean,
    gridState: LazyGridState,
    isTabletLayout: Boolean = false
) {
    val miniPlayerHeight = LocalMiniPlayerHeight.current
    val gridHorizontalPadding = if (isTabletLayout) 56.dp else 16.dp
    val gridMinCellSize = if (isTabletLayout) 156.dp else 120.dp
    val gridSpacing = if (isTabletLayout) 14.dp else 10.dp
    when {
        browse.loading -> {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(bottom = miniPlayerHeight),
                Alignment.Center
            ) { CircularProgressIndicator() }
        }
        browse.error != null -> {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(bottom = miniPlayerHeight),
                Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        browse.error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    HapticTextButton(onClick = onRetry) {
                        Text(stringResource(CoreCommonR.string.action_retry))
                    }
                }
            }
        }
        browse.playlists.isEmpty() -> {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(bottom = miniPlayerHeight),
                Alignment.Center
            ) {
                Text(
                    stringResource(AppR.string.youtube_explore_no_playlists),
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }
        else -> {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(gridMinCellSize),
                contentPadding = PaddingValues(
                    start = gridHorizontalPadding, end = gridHorizontalPadding,
                    top = 8.dp,
                    bottom = 16.dp + miniPlayerHeight
                ),
                verticalArrangement = Arrangement.spacedBy(gridSpacing),
                horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                modifier = Modifier.exploreCenteredMaxWidth(ExploreBrowseContentMaxWidth)
            ) {
                items(
                    items = browse.playlists,
                    key = { it.browseId },
                    contentType = { "explore:ytmusic:playlist-card" }
                ) { playlist ->
                    YtMusicExploreCard(
                        playlist = playlist,
                        onClick = { onClick(playlist) },
                        offlineMode = offlineMode
                    )
                }
            }
        }
    }
}

@Composable
private fun YtMusicExploreCard(
    playlist: YouTubeMusicPlaylist,
    onClick: () -> Unit,
    offlineMode: Boolean
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .clip(neriRoundedShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        AsyncImage(
            model = fastScrollableImageRequest(
                context = context,
                data = playlist.coverUrl,
                sizePx = 384,
                offlineMode = offlineMode
            ),
            contentDescription = playlist.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(neriRoundedShape(12.dp))
        )
        Column(modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp, bottom = 4.dp)) {
            Text(
                text = playlist.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall
            )
            YouTubeBrowseCardSubtitle(playlist.subtitle)
        }
    }
}

@Composable
private fun YouTubeBrowseCardSubtitle(subtitle: String) {
    if (subtitle.isBlank()) return
    Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Clip
    )
}

@Composable
internal fun ExploreBrowsePageContent(
    currentSource: SearchSource,
    ui: ExploreUiState,
    vm: ExploreViewModel,
    gridState: LazyGridState,
    biliGridState: LazyGridState,
    youtubeGridState: LazyGridState,
    favoriteKeys: Set<String>,
    offlineMode: Boolean,
    isTabletLayout: Boolean,
    miniPlayerHeight: Dp,
    searchPanelHorizontalPadding: Dp,
    tagChipSelectedAlpha: Float,
    tagChipUnselectedAlpha: Float,
    tagChipBorderAlpha: Float,
    onPlayPlaylist: (PlaylistSummary) -> Unit,
    onYouTubeMusicPlaylistClick: (YouTubeMusicPlaylist) -> Unit,
    onShowSnackbar: (String) -> Unit,
    onPlayBiliExploreVideo: (List<SongItem>, SongItem, Int) -> Unit
) {
    when (currentSource) {
        SearchSource.NETEASE -> {
            NeteaseExploreContent(
                gridState = gridState,
                browse = ui.neteaseBrowseState(),
                favoriteKeys = favoriteKeys,
                onSectionSelected = vm::setNeteaseExploreSection,
                onPlaylistTagSelected = vm::selectNeteasePlaylistTag,
                onToplistGroupSelected = vm::selectNeteaseToplistGroup,
                onRefresh = vm::refreshNeteaseExplore,
                onLoadMore = vm::loadMoreNeteaseExplore,
                onPlaylistClick = onPlayPlaylist,
                onChartClick = { chart -> onPlayPlaylist(chart.toPlaylistSummary()) },
                onShowSnackbar = onShowSnackbar,
                offlineMode = offlineMode,
                tagChipSelectedAlpha = tagChipSelectedAlpha,
                tagChipUnselectedAlpha = tagChipUnselectedAlpha,
                tagChipBorderAlpha = tagChipBorderAlpha,
                isTabletLayout = isTabletLayout
            )
        }
        SearchSource.BILIBILI -> {
            val biliTags = listOf(
                BiliExploreTagOption("recommend", stringResource(AppR.string.bili_tag_recommend)),
                BiliExploreTagOption("original", stringResource(AppR.string.bili_tag_original)),
                BiliExploreTagOption("cover", stringResource(AppR.string.bili_tag_cover)),
                BiliExploreTagOption("vocaloid", stringResource(AppR.string.bili_tag_vocaloid)),
                BiliExploreTagOption("perform", stringResource(AppR.string.bili_tag_perform)),
                BiliExploreTagOption("live", stringResource(AppR.string.bili_tag_live)),
                BiliExploreTagOption("mv", stringResource(AppR.string.bili_tag_mv)),
                BiliExploreTagOption("general", stringResource(AppR.string.bili_tag_general)),
                BiliExploreTagOption("commentary", stringResource(AppR.string.bili_tag_commentary))
            )
            BiliExploreContent(
                browse = BiliBrowseState(
                    selectedSection = ui.biliSelectedSection,
                    selectedTag = ui.biliSelectedTag,
                    videos = ui.biliVideos,
                    loading = ui.biliLoading,
                    loadingMore = ui.biliLoadingMore,
                    refreshing = ui.biliRefreshing,
                    hasMore = ui.biliHasMore,
                    personalized = ui.biliPersonalized,
                    loginRequired = ui.biliLoginRequired,
                    error = ui.biliError?.asString()
                ),
                tags = biliTags,
                offlineMode = offlineMode,
                isTabletLayout = isTabletLayout,
                miniPlayerHeight = miniPlayerHeight,
                gridState = biliGridState,
                tagChipSelectedAlpha = tagChipSelectedAlpha,
                tagChipUnselectedAlpha = tagChipUnselectedAlpha,
                tagChipBorderAlpha = tagChipBorderAlpha,
                onSectionSelected = vm::setBiliExploreSection,
                onTagSelected = { key ->
                    vm.loadBiliExplore(
                        tagKey = key,
                        sectionKey = BiliExploreSection.MUSIC.key
                    )
                },
                onRefresh = vm::refreshBiliExplore,
                onLoadMore = vm::loadMoreBiliExplore,
                onVideoClick = { index ->
                    val clicked = ui.biliSongs.getOrNull(index) ?: return@BiliExploreContent
                    onPlayBiliExploreVideo(ui.biliSongs, clicked, index)
                }
            )
        }
        SearchSource.YOUTUBE_MUSIC -> {
            YouTubeMusicExploreContent(
                browse = YouTubeBrowseState(
                    playlists = ui.ytMusicPlaylists,
                    loading = ui.ytMusicPlaylistsLoading,
                    error = ui.ytMusicPlaylistsError?.asString()
                ),
                onRetry = vm::loadYtMusicPlaylists,
                onClick = onYouTubeMusicPlaylistClick,
                offlineMode = offlineMode,
                isTabletLayout = isTabletLayout,
                gridState = youtubeGridState
            )
        }
        SearchSource.MUSIC_SERVER -> Unit
        SearchSource.LINK_RECOGNITION -> ExploreLinkRecognitionPlaceholder(
            horizontalPadding = searchPanelHorizontalPadding,
            bottomPadding = miniPlayerHeight
        )
    }
}
