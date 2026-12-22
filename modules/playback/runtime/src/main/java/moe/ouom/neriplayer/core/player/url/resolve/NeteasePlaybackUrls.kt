@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package moe.ouom.neriplayer.core.player.url.resolve

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.ouom.neriplayer.common.R as CoreCommonR
import moe.ouom.neriplayer.common.logging.NPLogger
import moe.ouom.neriplayer.core.player.lifecycle.runtime.PlayerEngineHandles
import moe.ouom.neriplayer.core.player.media.PlaybackMediaItemFactory
import moe.ouom.neriplayer.core.player.network.isPlaybackNetworkUsable
import moe.ouom.neriplayer.core.player.preferences.PlayerPreferencesOwner
import moe.ouom.neriplayer.core.player.quality.TrafficAwarePlaybackQuality
import moe.ouom.neriplayer.core.player.resolver.netease.NeteaseFallbackResolver
import moe.ouom.neriplayer.core.player.runtime.refresh.RefreshResolverSideEffects
import moe.ouom.neriplayer.core.player.runtime.source.SongUrlFailureKind
import moe.ouom.neriplayer.core.player.url.ListenTogetherStreams
import moe.ouom.neriplayer.core.player.url.NETEASE_QUALITY_FALLBACK_ORDER
import moe.ouom.neriplayer.core.player.url.PlaybackUrlEventsPort
import moe.ouom.neriplayer.core.player.url.buildListenTogetherNeteaseQualityGroups
import moe.ouom.neriplayer.core.player.url.buildNeteaseQualityCandidates
import moe.ouom.neriplayer.core.player.url.buildNeteaseQualityOptions
import moe.ouom.neriplayer.core.player.url.buildNeteaseSuccessResult
import moe.ouom.neriplayer.core.player.url.decorateListenTogetherStreamUrl
import moe.ouom.neriplayer.core.player.url.neteaseFailureKind
import moe.ouom.neriplayer.core.player.url.neteaseStreamUrl
import moe.ouom.neriplayer.core.player.url.qualityLabelForNetease
import moe.ouom.neriplayer.core.player.url.sanitizeNeteasePlaybackLogSummary
import moe.ouom.neriplayer.core.player.url.shouldRetryNeteaseWithLowerQuality
import moe.ouom.neriplayer.core.player.url.shouldRetryNeteaseWithLowerQualityAfterLogin
import moe.ouom.neriplayer.core.player.url.tryRegisterNeteaseListenTogetherQualityCandidate
import moe.ouom.neriplayer.data.local.media.LocalSongSupport
import moe.ouom.neriplayer.data.ltw.mapping.MAX_LISTEN_TOGETHER_STREAM_URL_CANDIDATES
import moe.ouom.neriplayer.data.model.SongItem
import moe.ouom.neriplayer.data.model.netease.playback.NeteaseAudioSourcePreference
import moe.ouom.neriplayer.data.model.playback.PlaybackAudioInfo
import moe.ouom.neriplayer.data.model.playback.PlaybackAudioSource
import moe.ouom.neriplayer.data.model.playback.PlayerEvent
import moe.ouom.neriplayer.data.model.playback.SongUrlResult
import moe.ouom.neriplayer.data.model.playback.deriveCodecLabel
import moe.ouom.neriplayer.platform.gdmusic.GdMusicClient
import moe.ouom.neriplayer.platform.netease.api.client.NeteaseClient
import moe.ouom.neriplayer.platform.netease.api.playback.parser.NeteasePlaybackResponseParser

internal class NeteasePlaybackUrls(
    private val engine: PlayerEngineHandles,
    private val neteaseClient: () -> NeteaseClient,
    private val trafficAwarePlaybackQuality: TrafficAwarePlaybackQuality,
    private val neteaseFallbackResolver: NeteaseFallbackResolver,
    private val listenTogetherStreams: ListenTogetherStreams,
    private val events: PlaybackUrlEventsPort,
    private val playerPreferences: () -> PlayerPreferencesOwner = { PlayerPreferencesOwner() },
    private val gdMusicClient: () -> GdMusicClient? = { null }
) {
    private data class OfficialNeteaseUrlAttempt(
        val fullSuccess: SongUrlResult.Success? = null,
        val previewFallback: SongUrlResult.Success? = null,
        val lastFailureReason: NeteasePlaybackResponseParser.FailureReason? = null,
        val requiresLogin: Boolean = false
    )

    internal suspend fun getNeteaseSongUrl(
        song: SongItem,
        suppressError: Boolean = false,
        sideEffects: RefreshResolverSideEffects = RefreshResolverSideEffects(),
        allowLocalFallback: Boolean = true,
        allowPreviewFallback: Boolean = true,
        allowAutoBiliFallback: Boolean = true,
        deferAutoBiliAlternates: Boolean = false,
        isPrefetch: Boolean = false,
        retryFollows: (SongUrlFailureKind) -> Boolean = { false }
    ): SongUrlResult = withContext(Dispatchers.IO) {
        try {
            val effectiveQuality = trafficAwarePlaybackQuality.effectiveNeteaseQuality()
            val sourcePref = playerPreferences().quality.neteasePlaybackSource
            val officialAttempt = resolveBySourcePreference(song, effectiveQuality, sourcePref, isPrefetch)
            if (officialAttempt.fullSuccess != null) {
                return@withContext officialAttempt.fullSuccess
            }
            resolveFallbackOrFail(
                song = song,
                officialAttempt = officialAttempt,
                sourcePref = sourcePref,
                suppressError = suppressError,
                sideEffects = sideEffects,
                allowLocalFallback = allowLocalFallback,
                allowPreviewFallback = allowPreviewFallback,
                allowAutoBiliFallback = allowAutoBiliFallback,
                deferAutoBiliAlternates = deferAutoBiliAlternates,
                retryFollows = retryFollows
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            handleNeteaseException(song, e, suppressError, sideEffects, retryFollows)
        }
    }

    private suspend fun resolveBySourcePreference(
        song: SongItem,
        effectiveQuality: String,
        sourcePref: NeteaseAudioSourcePreference,
        isPrefetch: Boolean
    ): OfficialNeteaseUrlAttempt {
        return when (sourcePref) {
            NeteaseAudioSourcePreference.GD_MUSIC_FIRST -> {
                tryResolveGdMusicNeteaseUrl(song, effectiveQuality, isPrefetch)?.let {
                    return OfficialNeteaseUrlAttempt(fullSuccess = it)
                }
                fetchOfficialNeteaseUrlAttempt(song, effectiveQuality)
            }

            NeteaseAudioSourcePreference.OFFICIAL_FIRST -> {
                val attempt = fetchOfficialNeteaseUrlAttempt(song, effectiveQuality)
                if (attempt.fullSuccess != null) return attempt
                tryResolveGdMusicNeteaseUrl(song, effectiveQuality, isPrefetch)?.let {
                    return attempt.copy(fullSuccess = it)
                }
                attempt
            }

            NeteaseAudioSourcePreference.GD_MUSIC_ONLY -> {
                val gdResult = tryResolveGdMusicNeteaseUrl(song, effectiveQuality, isPrefetch)
                OfficialNeteaseUrlAttempt(fullSuccess = gdResult)
            }

            NeteaseAudioSourcePreference.OFFICIAL_ONLY ->
                fetchOfficialNeteaseUrlAttempt(song, effectiveQuality)
        }
    }

    private suspend fun resolveFallbackOrFail(
        song: SongItem,
        officialAttempt: OfficialNeteaseUrlAttempt,
        sourcePref: NeteaseAudioSourcePreference,
        suppressError: Boolean,
        sideEffects: RefreshResolverSideEffects,
        allowLocalFallback: Boolean,
        allowPreviewFallback: Boolean,
        allowAutoBiliFallback: Boolean,
        deferAutoBiliAlternates: Boolean,
        retryFollows: (SongUrlFailureKind) -> Boolean
    ): SongUrlResult {
        val previewFallback = officialAttempt.previewFallback
        val lastFailureReason = officialAttempt.lastFailureReason
        val requiresLogin = officialAttempt.requiresLogin
        var searchedAutoBiliSource = false

        if (previewFallback != null ||
            lastFailureReason == NeteasePlaybackResponseParser.FailureReason.NO_PERMISSION ||
            sourcePref == NeteaseAudioSourcePreference.GD_MUSIC_ONLY
        ) {
            resolveNeteaseAlternateSource(song, allowLocalFallback, allowAutoBiliFallback, deferAutoBiliAlternates)
                ?.let { return it }
            searchedAutoBiliSource = allowAutoBiliFallback && neteaseFallbackResolver.isAutoBiliSourceEnabled()
        }
        if (allowPreviewFallback && previewFallback != null) return previewFallback
        if (requiresLogin) return SongUrlResult.RequiresLogin
        return finishNeteaseFailure(lastFailureReason, suppressError, sideEffects, retryFollows, searchedAutoBiliSource)
    }

    private suspend fun fetchOfficialNeteaseUrlAttempt(
        song: SongItem,
        effectiveQuality: String
    ): OfficialNeteaseUrlAttempt {
        val qualityCandidates = buildNeteaseQualityCandidates(effectiveQuality)
        var previewFallback: SongUrlResult.Success? = null
        var lastFailureReason: NeteasePlaybackResponseParser.FailureReason? = null
        var requiresLogin = false

        for ((index, quality) in qualityCandidates.withIndex()) {
            val startedAtMs = SystemClock.elapsedRealtime()
            val resp = neteaseClient().getSongDownloadUrl(song.id, level = quality)
            val parsed = NeteasePlaybackResponseParser.parsePlayback(resp, song.durationMs)
            NPLogger.d(
                "NERI-PlayerManager",
                "${sanitizeNeteasePlaybackLogSummary(song.id, quality, parsed)}, elapsedMs=${SystemClock.elapsedRealtime() - startedAtMs}"
            )
            when (parsed) {
                is NeteasePlaybackResponseParser.PlaybackResult.RequiresLogin -> {
                    requiresLogin = true
                    if (!shouldRetryNeteaseWithLowerQualityAfterLogin(index, qualityCandidates.lastIndex)) break
                    NPLogger.w("NERI-PlayerManager", "当前音质需要登录，继续尝试更低音质: id=${song.id}, level=$quality")
                }

                is NeteasePlaybackResponseParser.PlaybackResult.Success -> {
                    val success = buildNeteaseResolutionSuccess(song, parsed, quality)
                    if (parsed.notice != NeteasePlaybackResponseParser.Notice.PREVIEW_CLIP) {
                        if (quality != effectiveQuality) {
                            NPLogger.w("NERI-PlayerManager", "当前音质不可用，已自动降级: id=${song.id}, preferred=$effectiveQuality, resolved=$quality")
                        }
                        return OfficialNeteaseUrlAttempt(fullSuccess = success)
                    }
                    previewFallback = success
                    if (index < qualityCandidates.lastIndex) {
                        NPLogger.w("NERI-PlayerManager", "当前音质仅返回试听片段，继续尝试更低音质: id=${song.id}, level=$quality")
                    }
                }

                is NeteasePlaybackResponseParser.PlaybackResult.Failure -> {
                    lastFailureReason = parsed.reason
                    if (!(index < qualityCandidates.lastIndex && shouldRetryNeteaseWithLowerQuality(parsed.reason))) break
                    NPLogger.w("NERI-PlayerManager", "当前音质不可播放，继续尝试更低音质: id=${song.id}, level=$quality, reason=${parsed.reason}")
                }
            }
        }
        return OfficialNeteaseUrlAttempt(
            previewFallback = previewFallback,
            lastFailureReason = lastFailureReason,
            requiresLogin = requiresLogin
        )
    }

    private suspend fun tryResolveGdMusicNeteaseUrl(
        song: SongItem,
        effectiveQuality: String,
        isPrefetch: Boolean
    ): SongUrlResult.Success? {
        val client = gdMusicClient() ?: return null
        val resolved = runCatching {
            client.resolveNeteaseUrl(
                songId = song.id,
                title = song.name,
                artist = song.artist,
                durationMs = song.durationMs,
                preferredQuality = effectiveQuality,
                allowJooxFallback = true,
                isPrefetch = isPrefetch
            )
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            NPLogger.w("NERI-PlayerManager", "GD Music 解析失败: id=${song.id}, ${error.message}")
            null
        } ?: return null

        val lowerUrl = resolved.url.lowercase()
        val mimeType = when {
            ".flac" in lowerUrl || resolved.qualityLevel == "lossless" -> "audio/flac"
            ".m4a" in lowerUrl || ".mp4" in lowerUrl -> "audio/mp4"
            ".ogg" in lowerUrl -> "audio/ogg"
            else -> "audio/mpeg"
        }
        NPLogger.d(
            "NERI-PlayerManager",
            "GD Music 解析成功: id=${song.id}, source=${resolved.source}, br=${resolved.actualBitrate}, level=${resolved.qualityLevel}"
        )
        return SongUrlResult.Success(
            url = resolved.url,
            mimeType = mimeType,
            expectedContentLength = resolved.sizeBytes.takeIf { it > 0L },
            audioInfo = PlaybackAudioInfo(
                source = PlaybackAudioSource.NETEASE,
                qualityKey = resolved.qualityLevel,
                qualityLabel = qualityLabelForNetease(resolved.qualityLevel) { events.getLocalizedString(it) },
                qualityOptions = buildNeteaseQualityOptions { events.getLocalizedString(it) },
                codecLabel = deriveCodecLabel(mimeType),
                mimeType = mimeType,
                bitrateKbps = resolved.actualBitrate.takeIf { it > 0 }
            )
        )
    }

    private fun handleNeteaseException(
        song: SongItem,
        e: Exception,
        suppressError: Boolean,
        sideEffects: RefreshResolverSideEffects,
        retryFollows: (SongUrlFailureKind) -> Boolean
    ): SongUrlResult {
        NPLogger.e("NERI-PlayerManager", "Failed to get Netease url: id=${song.id}, song=${song.name}", e)
        val retrying = retryFollows(SongUrlFailureKind.TRANSIENT)
        if (!suppressError && !retrying && isPlaybackNetworkUsable(engine.application)) {
            sideEffects.emitError {
                events.postPlayerEvent(
                    PlayerEvent.ShowError(
                        events.getLocalizedString(CoreCommonR.string.player_playback_url_error_detail, e.message.orEmpty())
                    )
                )
            }
        }
        return SongUrlResult.Failure
    }

    /** 最低音质的整首地址；只有试听片段、要登录或没有版权时为空 */
    internal suspend fun lowestQualityUrls(song: SongItem): List<String> = withContext(Dispatchers.IO) {
        val response = neteaseClient().getSongDownloadUrl(song.id, level = NETEASE_QUALITY_FALLBACK_ORDER.last())
        val parsed = NeteasePlaybackResponseParser.parsePlayback(response, song.durationMs)
            as? NeteasePlaybackResponseParser.PlaybackResult.Success
        if (parsed == null || parsed.notice == NeteasePlaybackResponseParser.Notice.PREVIEW_CLIP) {
            NPLogger.d("NERI-PlayerManager", "网易云没有整首的最低音质: id=${song.id}, preview=${parsed != null}")
            return@withContext emptyList()
        }
        listOf(neteaseStreamUrl(parsed.url))
    }

    /** 无版权或只有试听片段时，先找本地匹配，再按设置找 B 站替代音源 */
    private suspend fun resolveNeteaseAlternateSource(
        song: SongItem,
        allowLocalFallback: Boolean,
        allowAutoBiliFallback: Boolean,
        deferAutoBiliAlternates: Boolean
    ): SongUrlResult? {
        NPLogger.d(
            "NERI-PlayerManager",
            "网易云无完整音源，查找替代: id=${song.id}, allowLocal=$allowLocalFallback, allowAutoBili=$allowAutoBiliFallback, " +
                "autoBiliEnabled=${neteaseFallbackResolver.isAutoBiliSourceEnabled()}, deferAlternates=$deferAutoBiliAlternates"
        )
        if (allowLocalFallback) {
            neteaseFallbackResolver.tryResolveNeteaseMatchedLocalSource(song)?.let { return it }
        }
        if (!allowAutoBiliFallback) return null
        return neteaseFallbackResolver.tryResolveNeteaseAutoBiliSource(song, deferAlternates = deferAutoBiliAlternates)
    }

    /** 预取刚确认服务端拒绝时沿用它的结论，提示和本轮解析失败时一致 */
    internal fun reportDefinitiveFailure(
        suppressError: Boolean,
        sideEffects: RefreshResolverSideEffects
    ): SongUrlResult = finishNeteaseFailure(
        lastFailureReason = NeteasePlaybackResponseParser.FailureReason.NO_PERMISSION,
        suppressError = suppressError,
        sideEffects = sideEffects,
        retryFollows = { false }
    )

    private fun finishNeteaseFailure(
        lastFailureReason: NeteasePlaybackResponseParser.FailureReason?,
        suppressError: Boolean,
        sideEffects: RefreshResolverSideEffects,
        retryFollows: (SongUrlFailureKind) -> Boolean,
        searchedAutoBiliSource: Boolean = false
    ): SongUrlResult {
        val serverKind = neteaseFailureKind(lastFailureReason)
        val kind = if (serverKind == SongUrlFailureKind.DEFINITIVE && searchedAutoBiliSource) {
            SongUrlFailureKind.UNCONFIRMED
        } else {
            serverKind
        }
        val retrying = retryFollows(kind)
        NPLogger.w(
            "NERI-PlayerManager",
            "网易云取流失败: reason=$lastFailureReason, kind=$kind, retrying=$retrying, searchedAutoBili=$searchedAutoBiliSource"
        )
        if (!suppressError && !retrying) {
            reportNeteaseResolutionFailure(lastFailureReason, sideEffects)
        }
        return SongUrlResult.Failure
    }

    private fun buildNeteaseResolutionSuccess(
        song: SongItem,
        parsed: NeteasePlaybackResponseParser.PlaybackResult.Success,
        quality: String
    ): SongUrlResult.Success {
        return buildNeteaseSuccessResult(
            parsed = parsed,
            resolvedQualityKey = quality,
            fallbackDurationMs = song.durationMs,
            getLocalizedString = { events.getLocalizedString(it) }
        ).let { result ->
            if (parsed.notice == NeteasePlaybackResponseParser.Notice.PREVIEW_CLIP) {
                result.copy(
                    cacheKeyOverride = PlaybackMediaItemFactory.neteasePreviewCacheKey(
                        songId = song.id,
                        preferredQuality = quality
                    )
                )
            } else {
                result
            }
        }
    }

    private fun reportNeteaseResolutionFailure(
        lastFailureReason: NeteasePlaybackResponseParser.FailureReason?,
        sideEffects: RefreshResolverSideEffects
    ) {
        val messageRes = when (lastFailureReason) {
            NeteasePlaybackResponseParser.FailureReason.NO_PERMISSION ->
                CoreCommonR.string.player_netease_no_permission_switch_platform
            NeteasePlaybackResponseParser.FailureReason.NO_PLAY_URL,
            NeteasePlaybackResponseParser.FailureReason.UNKNOWN,
            null -> CoreCommonR.string.error_no_play_url
        }
        sideEffects.emitError {
            events.postPlayerEvent(PlayerEvent.ShowError(events.getLocalizedString(messageRes)))
        }
    }

    internal suspend fun resolveNeteaseListenTogetherShareableStreams(
        song: SongItem,
        firstQualityOnly: Boolean
    ): ShareableListenTogetherStreamResolution = withContext(Dispatchers.IO) {
        if (LocalSongSupport.isLocalSong(song, engine.application)) {
            return@withContext ShareableListenTogetherStreamResolution(streamUrls = emptyList(), isPreviewOnly = false)
        }
        val streamUrls = linkedSetOf<String>()
        val resolvedQualityKeys = linkedSetOf<String>()
        var previewOnly = false
        val preferredQuality = trafficAwarePlaybackQuality.effectiveNeteaseQuality()
        for (qualityGroup in buildListenTogetherNeteaseQualityGroups(preferredQuality)) {
            if (streamUrls.size >= MAX_LISTEN_TOGETHER_STREAM_URL_CANDIDATES || (firstQualityOnly && streamUrls.isNotEmpty())) break
            for (requestedQuality in qualityGroup) {
                val parsed = listenTogetherStreams.resolveNeteaseListenTogetherPlaybackResponse(song, requestedQuality) ?: continue
                when (parsed) {
                    is NeteasePlaybackResponseParser.PlaybackResult.Success -> {
                        if (parsed.notice == NeteasePlaybackResponseParser.Notice.PREVIEW_CLIP) {
                            previewOnly = true
                            continue
                        }
                        val resolved = buildNeteaseSuccessResult(
                            parsed = parsed,
                            resolvedQualityKey = requestedQuality,
                            fallbackDurationMs = song.durationMs,
                            getLocalizedString = { events.getLocalizedString(it) }
                        )
                        if (isDirectStreamUrl(resolved.url)) {
                            val actualQualityKey = resolved.audioInfo?.qualityKey?.trim()?.lowercase()?.ifBlank { requestedQuality } ?: requestedQuality
                            if (tryRegisterNeteaseListenTogetherQualityCandidate(resolvedQualityKeys, actualQualityKey)) {
                                streamUrls += decorateListenTogetherStreamUrl(resolved.url, PlaybackAudioSource.NETEASE, actualQualityKey)
                                break
                            }
                        }
                    }
                    NeteasePlaybackResponseParser.PlaybackResult.RequiresLogin,
                    is NeteasePlaybackResponseParser.PlaybackResult.Failure -> Unit
                }
            }
        }
        if (streamUrls.isEmpty() && playerPreferences().quality.neteasePlaybackSource.usesGdMusic()) {
            tryResolveGdMusicNeteaseUrl(song, preferredQuality, isPrefetch = false)
                ?.takeIf { isDirectStreamUrl(it.url) }
                ?.let { gdResult ->
                    val q = gdResult.audioInfo?.qualityKey ?: preferredQuality
                    streamUrls += decorateListenTogetherStreamUrl(gdResult.url, PlaybackAudioSource.NETEASE, q)
                }
        }
        ShareableListenTogetherStreamResolution(streamUrls = streamUrls.toList(), isPreviewOnly = previewOnly && streamUrls.isEmpty())
    }
}
