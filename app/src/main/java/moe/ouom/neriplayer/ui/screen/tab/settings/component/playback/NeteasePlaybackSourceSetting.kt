package moe.ouom.neriplayer.ui.screen.tab.settings.component.playback

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import moe.ouom.neriplayer.common.R as CoreCommonR
import moe.ouom.neriplayer.data.model.netease.playback.GdMusicServiceLine
import moe.ouom.neriplayer.data.model.netease.playback.NeteaseAudioSourcePreference
import moe.ouom.neriplayer.data.model.netease.playback.NeteaseDownloadSourcePreference
import moe.ouom.neriplayer.data.settings.AutoSettingsSchema
import moe.ouom.neriplayer.data.settings.SettingsRepository
import moe.ouom.neriplayer.ui.component.overlay.ScrollableDialogColumn
import moe.ouom.neriplayer.ui.screen.tab.settings.component.AutoSettingSpecListItem
import moe.ouom.neriplayer.ui.screen.tab.settings.miuix.MiuixSettingsChoiceRow
import moe.ouom.neriplayer.ui.screen.tab.settings.miuix.MiuixSettingsDialog
import moe.ouom.neriplayer.ui.screen.tab.settings.miuix.MiuixSettingsTextButton

@Composable
internal fun NeteasePlaybackSourceSettings(
    repository: SettingsRepository,
    highlightTargetId: String? = null,
    highlightPulse: Int = 0,
    onHighlightFinished: (() -> Unit)? = null
) {
    NeteasePlaybackSourceSetting(
        repository = repository,
        highlightTargetId = highlightTargetId,
        highlightPulse = highlightPulse,
        onHighlightFinished = onHighlightFinished
    )
    NeteaseDownloadSourceSetting(
        repository = repository,
        highlightTargetId = highlightTargetId,
        highlightPulse = highlightPulse,
        onHighlightFinished = onHighlightFinished
    )
    GdMusicServiceLineSetting(
        repository = repository,
        highlightTargetId = highlightTargetId,
        highlightPulse = highlightPulse,
        onHighlightFinished = onHighlightFinished
    )
}

@Composable
private fun NeteasePlaybackSourceSetting(
    repository: SettingsRepository,
    highlightTargetId: String?,
    highlightPulse: Int,
    onHighlightFinished: (() -> Unit)?
) {
    val scope = rememberCoroutineScope()
    val current by repository.neteasePlaybackSourceFlow.collectAsState(
        initial = NeteaseAudioSourcePreference.GD_MUSIC_FIRST
    )
    var showDialog by remember { mutableStateOf(false) }

    AutoSettingSpecListItem(
        setting = AutoSettingsSchema.playback.neteasePlaybackSource,
        supportingContent = { Text(neteaseAudioSourceLabel(current)) },
        trailingContent = { SourceSelectionTrailingArrow() },
        highlightTargetId = highlightTargetId,
        highlightPulse = highlightPulse,
        onHighlightFinished = onHighlightFinished,
        onClick = { showDialog = true }
    )
    if (!showDialog) return

    MiuixSettingsDialog(
        onDismissRequest = { showDialog = false },
        title = { Text(stringResource(CoreCommonR.string.settings_netease_playback_source)) },
        text = {
            ScrollableDialogColumn {
                NeteaseAudioSourcePreference.entries.forEach { option ->
                    MiuixSettingsChoiceRow(
                        title = neteaseAudioSourceLabel(option),
                        subtitle = neteaseAudioSourceDescription(option),
                        selected = option == current,
                        onClick = {
                            scope.launch { repository.setNeteasePlaybackSource(option) }
                            showDialog = false
                        }
                    )
                }
            }
        },
        confirmButton = {
            MiuixSettingsTextButton(
                onClick = { showDialog = false },
                text = { Text(stringResource(CoreCommonR.string.action_close)) }
            )
        }
    )
}

@Composable
private fun NeteaseDownloadSourceSetting(
    repository: SettingsRepository,
    highlightTargetId: String?,
    highlightPulse: Int,
    onHighlightFinished: (() -> Unit)?
) {
    val scope = rememberCoroutineScope()
    val current by repository.neteaseDownloadSourceFlow.collectAsState(
        initial = NeteaseDownloadSourcePreference.FOLLOW_PLAYBACK
    )
    var showDialog by remember { mutableStateOf(false) }

    AutoSettingSpecListItem(
        setting = AutoSettingsSchema.playback.neteaseDownloadSource,
        supportingContent = { Text(neteaseDownloadSourceLabel(current)) },
        trailingContent = { SourceSelectionTrailingArrow() },
        highlightTargetId = highlightTargetId,
        highlightPulse = highlightPulse,
        onHighlightFinished = onHighlightFinished,
        onClick = { showDialog = true }
    )
    if (!showDialog) return

    MiuixSettingsDialog(
        onDismissRequest = { showDialog = false },
        title = { Text(stringResource(CoreCommonR.string.settings_netease_download_source)) },
        text = {
            ScrollableDialogColumn {
                NeteaseDownloadSourcePreference.entries.forEach { option ->
                    MiuixSettingsChoiceRow(
                        title = neteaseDownloadSourceLabel(option),
                        subtitle = neteaseDownloadSourceDescription(option),
                        selected = option == current,
                        onClick = {
                            scope.launch { repository.setNeteaseDownloadSource(option) }
                            showDialog = false
                        }
                    )
                }
            }
        },
        confirmButton = {
            MiuixSettingsTextButton(
                onClick = { showDialog = false },
                text = { Text(stringResource(CoreCommonR.string.action_close)) }
            )
        }
    )
}

@Composable
private fun GdMusicServiceLineSetting(
    repository: SettingsRepository,
    highlightTargetId: String?,
    highlightPulse: Int,
    onHighlightFinished: (() -> Unit)?
) {
    val scope = rememberCoroutineScope()
    val current by repository.gdMusicServiceLineFlow.collectAsState(
        initial = GdMusicServiceLine.DEVELOPER_API
    )
    var showDialog by remember { mutableStateOf(false) }

    AutoSettingSpecListItem(
        setting = AutoSettingsSchema.playback.gdMusicServiceLine,
        supportingContent = { Text(gdMusicServiceLineLabel(current)) },
        trailingContent = { SourceSelectionTrailingArrow() },
        highlightTargetId = highlightTargetId,
        highlightPulse = highlightPulse,
        onHighlightFinished = onHighlightFinished,
        onClick = { showDialog = true }
    )
    if (!showDialog) return

    MiuixSettingsDialog(
        onDismissRequest = { showDialog = false },
        title = { Text(stringResource(CoreCommonR.string.settings_gd_music_service_line)) },
        text = {
            ScrollableDialogColumn {
                GdMusicServiceLine.entries.forEach { option ->
                    MiuixSettingsChoiceRow(
                        title = gdMusicServiceLineLabel(option),
                        subtitle = gdMusicServiceLineDescription(option),
                        selected = option == current,
                        onClick = {
                            scope.launch { repository.setGdMusicServiceLine(option) }
                            showDialog = false
                        }
                    )
                }
            }
        },
        confirmButton = {
            MiuixSettingsTextButton(
                onClick = { showDialog = false },
                text = { Text(stringResource(CoreCommonR.string.action_close)) }
            )
        }
    )
}

@Composable
private fun SourceSelectionTrailingArrow() {
    Icon(
        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun neteaseAudioSourceLabel(source: NeteaseAudioSourcePreference): String = stringResource(
    when (source) {
        NeteaseAudioSourcePreference.GD_MUSIC_FIRST -> CoreCommonR.string.settings_netease_playback_source_gd_first
        NeteaseAudioSourcePreference.OFFICIAL_FIRST -> CoreCommonR.string.settings_netease_playback_source_official_first
        NeteaseAudioSourcePreference.GD_MUSIC_ONLY -> CoreCommonR.string.settings_netease_playback_source_gd_only
        NeteaseAudioSourcePreference.OFFICIAL_ONLY -> CoreCommonR.string.settings_netease_playback_source_official_only
    }
)

@Composable
private fun neteaseAudioSourceDescription(source: NeteaseAudioSourcePreference): String = stringResource(
    when (source) {
        NeteaseAudioSourcePreference.GD_MUSIC_FIRST -> CoreCommonR.string.settings_netease_playback_source_gd_first_desc
        NeteaseAudioSourcePreference.OFFICIAL_FIRST -> CoreCommonR.string.settings_netease_playback_source_official_first_desc
        NeteaseAudioSourcePreference.GD_MUSIC_ONLY -> CoreCommonR.string.settings_netease_playback_source_gd_only_desc
        NeteaseAudioSourcePreference.OFFICIAL_ONLY -> CoreCommonR.string.settings_netease_playback_source_official_only_desc
    }
)

@Composable
private fun neteaseDownloadSourceLabel(source: NeteaseDownloadSourcePreference): String = when (source) {
    NeteaseDownloadSourcePreference.FOLLOW_PLAYBACK ->
        stringResource(CoreCommonR.string.settings_netease_download_source_follow_playback)
    NeteaseDownloadSourcePreference.GD_MUSIC_FIRST ->
        neteaseAudioSourceLabel(NeteaseAudioSourcePreference.GD_MUSIC_FIRST)
    NeteaseDownloadSourcePreference.OFFICIAL_FIRST ->
        neteaseAudioSourceLabel(NeteaseAudioSourcePreference.OFFICIAL_FIRST)
    NeteaseDownloadSourcePreference.GD_MUSIC_ONLY ->
        neteaseAudioSourceLabel(NeteaseAudioSourcePreference.GD_MUSIC_ONLY)
    NeteaseDownloadSourcePreference.OFFICIAL_ONLY ->
        neteaseAudioSourceLabel(NeteaseAudioSourcePreference.OFFICIAL_ONLY)
}

@Composable
private fun neteaseDownloadSourceDescription(source: NeteaseDownloadSourcePreference): String = when (source) {
    NeteaseDownloadSourcePreference.FOLLOW_PLAYBACK ->
        stringResource(CoreCommonR.string.settings_netease_download_source_follow_playback_desc)
    NeteaseDownloadSourcePreference.GD_MUSIC_FIRST ->
        neteaseAudioSourceDescription(NeteaseAudioSourcePreference.GD_MUSIC_FIRST)
    NeteaseDownloadSourcePreference.OFFICIAL_FIRST ->
        neteaseAudioSourceDescription(NeteaseAudioSourcePreference.OFFICIAL_FIRST)
    NeteaseDownloadSourcePreference.GD_MUSIC_ONLY ->
        neteaseAudioSourceDescription(NeteaseAudioSourcePreference.GD_MUSIC_ONLY)
    NeteaseDownloadSourcePreference.OFFICIAL_ONLY ->
        neteaseAudioSourceDescription(NeteaseAudioSourcePreference.OFFICIAL_ONLY)
}

@Composable
private fun gdMusicServiceLineLabel(line: GdMusicServiceLine): String = stringResource(
    when (line) {
        GdMusicServiceLine.DEVELOPER_API -> CoreCommonR.string.settings_gd_music_service_line_api
        GdMusicServiceLine.DOMESTIC_WEB -> CoreCommonR.string.settings_gd_music_service_line_domestic
        GdMusicServiceLine.INTERNATIONAL_WEB -> CoreCommonR.string.settings_gd_music_service_line_international
    }
)

@Composable
private fun gdMusicServiceLineDescription(line: GdMusicServiceLine): String = stringResource(
    when (line) {
        GdMusicServiceLine.DEVELOPER_API -> CoreCommonR.string.settings_gd_music_service_line_api_desc
        GdMusicServiceLine.DOMESTIC_WEB -> CoreCommonR.string.settings_gd_music_service_line_domestic_desc
        GdMusicServiceLine.INTERNATIONAL_WEB -> CoreCommonR.string.settings_gd_music_service_line_international_desc
    }
)
