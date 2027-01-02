package com.neko.tv.core.player

import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.settings.AppSettings
import com.neko.tv.core.settings.SkipModeSetting
import com.neko.tv.core.skip.SkipLookupRequestFactory
import com.neko.tv.core.skip.SkipLookupResult
import com.neko.tv.core.skip.SkipSegment
import com.neko.tv.core.skip.SkipSegmentKind
import com.neko.tv.core.skip.SkipSegmentSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Owns the opt-in online intro/credits skip flow for the current item: one background timestamp
 * lookup per item, pure-memory prompt reconciliation, the prompt countdown, and local skip seeks
 * (zero PlaybackInfo / Playing / Stopped).
 */
internal class SkipPromptCoordinator(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<PlayerSessionState>,
    private val settings: () -> AppSettings,
    private val isForeground: () -> Boolean,
    private val activeEngine: () -> PlayerEngine?,
    private val skipSegmentSource: SkipSegmentSource,
    private val extrasSource: PlayerExtrasSource,
    private val clearSeekDebounce: () -> Unit,
) {
    private var skipLookupJob: Job? = null
    private var skipCountdownJob: Job? = null
    private var skipLookupFor: String? = null
    private var skipSegments: List<SkipSegment> = emptyList()
    private val skipHandledIds = HashSet<String>()
    private var skipPrimaryActionFocused: Boolean = true
    private var skipNoticeSeq: Long = 0L
    private var skipSuppressNextPromptFor: String? = null

    fun resetForNewItem() {
        skipLookupJob?.cancel()
        skipLookupJob = null
        skipCountdownJob?.cancel()
        skipCountdownJob = null
        skipLookupFor = null
        skipSegments = emptyList()
        skipHandledIds.clear()
        skipPrimaryActionFocused = true
        skipSuppressNextPromptFor = null
        state.update { it.copy(skipPrompt = null, skipMarkerSegments = emptyList()) }
    }

    fun maybeLoadSegments(itemId: String, context: PlayerItemContext, userId: String) {
        if (settings().skipMode == SkipModeSetting.OFF) return
        if (enabledSkipKinds().isEmpty()) return
        if (skipLookupFor == itemId) return
        if (!context.isEpisode && !context.isMovie) return
        if (context.isEpisode && (context.seriesId.isNullOrBlank() ||
                context.seasonNumber == null || context.episodeNumber == null)
        ) {
            return
        }
        skipLookupFor = itemId
        skipLookupJob?.cancel()
        val isEpisode = context.isEpisode
        val seriesId = context.seriesId
        val seasonNumber = context.seasonNumber
        val episodeNumber = context.episodeNumber
        val episodeTitle = context.name
        val providerIds = context.providerIds
        val runtimeMs = context.runTimeMs
        skipLookupJob = scope.launch {
            val ids = if (isEpisode) {
                if (seriesId.isNullOrBlank()) return@launch
                runCatching { extrasSource.loadSeriesProviderIds(userId, seriesId) }
                    .getOrNull()
                    .orEmpty()
            } else {
                providerIds
            }
            if (state.value.itemId != itemId || skipLookupFor != itemId) return@launch
            val duration = state.value.durationMs.takeIf { it > 0L } ?: runtimeMs.takeIf { it > 0L } ?: 0L
            val request = SkipLookupRequestFactory.create(
                isEpisode = isEpisode,
                providerIds = ids,
                seasonNumber = seasonNumber,
                episodeNumber = episodeNumber,
                episodeTitle = if (isEpisode) episodeTitle else null,
                durationMs = duration,
            ) ?: return@launch
            val result = try {
                skipSegmentSource.lookup(request)
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                SkipLookupResult.Failure
            }
            if (state.value.itemId != itemId || skipLookupFor != itemId) return@launch
            if (result is SkipLookupResult.Success) {
                skipSegments = result.segments
                val enabledKinds = enabledSkipKinds()
                state.update {
                    it.copy(
                        skipMarkerSegments = result.segments.filter { segment ->
                            segment.kind in enabledKinds
                        },
                    )
                }
                DiagnosticLog.i(TAG, "Skip segments loaded count=${result.segments.size}")
                reconcile()
            } else {
                DiagnosticLog.i(TAG, "Skip segments unavailable result=${result.labelForLog()}")
            }
        }
    }

    /** Pure-memory trigger check driven by engine updates and by late-arriving segment data. */
    fun reconcile() {
        val current = state.value
        val prompt = current.skipPrompt
        val duration = current.durationMs
        val kinds = enabledSkipKinds()
        if (prompt != null) {
            // Error/end are terminal: close the card for good. Buffering, pausing, background,
            // reloads, track/episode/engine switches freeze both the card and its countdown.
            if (current.error != null || current.isEnded) {
                dismissSkipPromptInternal(prompt.segmentId, markHandled = true)
                return
            }
            if (!isSkipPromptStateReady(current)) return
            val segment = SkipSegmentPolicy.effectiveSegments(skipSegments, duration, kinds)
                .firstOrNull { it.id == prompt.segmentId }
            if (duration <= 0L || segment == null ||
                current.positionMs < segment.startMs || current.positionMs >= segment.endMs!!
            ) {
                dismissSkipPromptInternal(prompt.segmentId, markHandled = true)
            }
            return
        }
        if (current.error != null || current.isEnded) return
        if (settings().skipMode == SkipModeSetting.OFF) return
        if (skipSegments.isEmpty() || !canTriggerSkipPrompt(current, kinds)) return
        val segment = SkipSegmentPolicy.eligibleSegment(
            segments = skipSegments,
            positionMs = current.positionMs,
            durationMs = duration,
            enabledKinds = kinds,
            handledIds = skipHandledIds,
        ) ?: return
        showSkipPrompt(segment)
    }

    /** Manual seek dismisses the current prompt and marks the segment handled. */
    fun onManualSeekPromptDismiss() {
        val prompt = state.value.skipPrompt ?: return
        dismissSkipPromptInternal(prompt.segmentId, markHandled = true)
    }

    /** UI reports which prompt button owns focus; leaving "skip now" freezes auto-skip only. */
    fun setPrimaryActionFocused(focused: Boolean) {
        skipPrimaryActionFocused = focused
    }

    /** User pressed "skip now" (OK on the default focused button). */
    fun confirm() {
        val prompt = state.value.skipPrompt ?: return
        commitSkip(prompt.segmentId)
    }

    /** User pressed BACK or "do not skip this time"; the segment is never offered again. */
    fun dismissByUser() {
        val prompt = state.value.skipPrompt ?: return
        DiagnosticLog.i(TAG, "Skip prompt dismissed kind=${prompt.kind.name}")
        dismissSkipPromptInternal(prompt.segmentId, markHandled = true)
    }

    /** Effective credits segment for [durationMs], used by the next-episode trigger rule. */
    fun creditsSegment(durationMs: Long): SkipSegment? =
        SkipSegmentPolicy.effectiveSegments(
            skipSegments,
            durationMs,
            setOf(SkipSegmentKind.CREDITS),
        ).firstOrNull()

    fun shouldSuppressNextPrompt(itemId: String): Boolean = itemId == skipSuppressNextPromptFor

    private fun enabledSkipKinds(): Set<SkipSegmentKind> = buildSet {
        val current = settings()
        if (current.skipIntro) add(SkipSegmentKind.INTRO)
        if (current.skipOutro) add(SkipSegmentKind.CREDITS)
    }

    private fun SkipLookupResult.labelForLog(): String = when (this) {
        is SkipLookupResult.Success -> "ok"
        SkipLookupResult.NoData -> "no_data"
        SkipLookupResult.Failure -> "failure"
    }

    private fun canTriggerSkipPrompt(current: PlayerSessionState, kinds: Set<SkipSegmentKind>): Boolean {
        if (kinds.isEmpty() || current.durationMs <= 0L) return false
        if (!isForeground() || !current.isPlaying) return false
        if (!isSkipPromptStateReady(current)) return false
        if (current.openMenu != PlayerMenu.NONE || current.nextEpisodePrompt != null) return false
        if (current.seekPreviewMs != null) return false
        return true
    }

    /** Ready/non-busy guard shared by skip prompt display and local skip seeks. */
    private fun isSkipPromptStateReady(current: PlayerSessionState): Boolean {
        if (current.error != null || current.isEnded || !current.isReady || current.isBuffering) {
            return false
        }
        if (current.isPreparing || current.isReloadingStream || current.isEpisodeSwitching ||
            current.isSwitchingEngine || current.isTrackSwitching
        ) {
            return false
        }
        return true
    }

    private fun showSkipPrompt(segment: SkipSegment) {
        val currentSettings = settings()
        val autoSkip = currentSettings.skipMode == SkipModeSetting.COUNTDOWN
        val seconds = if (autoSkip) {
            SkipModeSetting.validCountdownSeconds(currentSettings.skipCountdownSeconds)
        } else {
            SkipSegmentPolicy.PROMPT_VISIBLE_SECONDS
        }
        skipPrimaryActionFocused = true
        state.update {
            it.copy(
                skipPrompt = SkipPrompt(
                    segmentId = segment.id,
                    kind = segment.kind,
                    autoSkip = autoSkip,
                    secondsRemaining = seconds,
                ),
            )
        }
        DiagnosticLog.i(
            TAG,
            "Skip prompt kind=${segment.kind.name} auto=$autoSkip seconds=$seconds",
        )
        startSkipCountdown(segment.id, seconds)
    }

    private fun startSkipCountdown(segmentId: String, startSeconds: Int) {
        skipCountdownJob?.cancel()
        skipCountdownJob = scope.launch {
            var remaining = startSeconds.coerceAtLeast(1)
            while (isActive) {
                delay(1_000L)
                val current = state.value
                val prompt = current.skipPrompt ?: return@launch
                if (prompt.segmentId != segmentId) return@launch
                if (current.error != null || current.isEnded) {
                    dismissSkipPromptInternal(segmentId, markHandled = true)
                    return@launch
                }
                if (!canSkipCountdownTick(current, prompt)) continue
                val next = remaining - 1
                if (next <= 0) {
                    if (prompt.autoSkip) {
                        if (commitSkip(segmentId)) return@launch
                        // Buffering/loading: keep the prompt and retry on the next ready tick.
                        continue
                    } else {
                        dismissSkipPromptInternal(segmentId, markHandled = true)
                    }
                    return@launch
                }
                remaining = next
                state.update { latest ->
                    val active = latest.skipPrompt
                    if (active != null && active.segmentId == segmentId) {
                        latest.copy(skipPrompt = active.copy(secondsRemaining = next))
                    } else {
                        latest
                    }
                }
            }
        }
    }

    private fun canSkipCountdownTick(current: PlayerSessionState, prompt: SkipPrompt): Boolean {
        if (!isForeground() || !current.isPlaying || !current.isReady || current.isBuffering) {
            return false
        }
        if (current.isPreparing || current.isReloadingStream || current.isEpisodeSwitching ||
            current.isSwitchingEngine || current.isTrackSwitching || current.isEnded
        ) {
            return false
        }
        if (current.error != null || current.openMenu != PlayerMenu.NONE ||
            current.nextEpisodePrompt != null || current.seekPreviewMs != null
        ) {
            return false
        }
        // Navigating to "do not skip" must never race an auto-skip countdown.
        if (prompt.autoSkip && !skipPrimaryActionFocused) return false
        val segment = SkipSegmentPolicy.effectiveSegments(
            skipSegments,
            current.durationMs,
            enabledSkipKinds(),
        ).firstOrNull { it.id == prompt.segmentId } ?: return false
        return current.positionMs >= segment.startMs && current.positionMs < segment.endMs!!
    }

    private fun dismissSkipPromptInternal(segmentId: String, markHandled: Boolean) {
        val prompt = state.value.skipPrompt ?: return
        if (prompt.segmentId != segmentId) return
        if (markHandled) skipHandledIds += segmentId
        skipCountdownJob?.cancel()
        skipCountdownJob = null
        skipPrimaryActionFocused = true
        state.update { latest ->
            if (latest.skipPrompt?.segmentId == segmentId) latest.copy(skipPrompt = null) else latest
        }
    }

    private fun commitSkip(segmentId: String): Boolean {
        val current = state.value
        val prompt = current.skipPrompt ?: return false
        if (prompt.segmentId != segmentId) return false
        val active = activeEngine() ?: return false
        // Never interrupt buffering/media loading with a direct seek (it would restart the HTTP
        // request). Keep the prompt and handled state untouched so the user can retry once ready.
        val snapshot = active.state.value
        if (!isSkipPromptStateReady(current) ||
            !snapshot.isReady || snapshot.isBuffering || snapshot.ended
        ) {
            DiagnosticLog.i(TAG, "Skip deferred while engine is not ready")
            return false
        }
        val kinds = enabledSkipKinds()
        val segment = SkipSegmentPolicy.effectiveSegments(skipSegments, current.durationMs, kinds)
            .firstOrNull { it.id == segmentId }
        // Mark handled before seeking: engine position updates lag behind the seek and must never
        // re-open the same prompt.
        skipHandledIds += segmentId
        skipCountdownJob?.cancel()
        skipCountdownJob = null
        skipPrimaryActionFocused = true
        if (segment == null) {
            state.update { latest ->
                if (latest.skipPrompt?.segmentId == segmentId) latest.copy(skipPrompt = null) else latest
            }
            return true
        }
        val target = SkipSegmentPolicy.skipTargetMs(segment, current.durationMs, current.positionMs)
        if (target == null) {
            state.update { latest ->
                if (latest.skipPrompt?.segmentId == segmentId) latest.copy(skipPrompt = null) else latest
            }
            return true
        }
        val nearEnd = segment.kind == SkipSegmentKind.CREDITS &&
            SkipSegmentPolicy.isNearEnd(target, current.durationMs)
        val seekTarget = if (nearEnd) {
            // Skipping the credits to EOF lets the normal ended flow auto-play the next episode
            // without a second "next episode" prompt.
            skipSuppressNextPromptFor = current.currentEpisodeId
            SkipSegmentPolicy.endSeekTargetMs(current.durationMs, current.positionMs)
        } else {
            target
        }
        clearSeekDebounce()
        skipNoticeSeq += 1L
        state.update { latest ->
            if (latest.skipPrompt?.segmentId != segmentId) latest else latest.copy(
                skipPrompt = null,
                skipNotice = SkipNotice(id = skipNoticeSeq, kind = segment.kind),
            )
        }
        if (seekTarget > current.positionMs) {
            active.seekTo(seekTarget)
        }
        DiagnosticLog.i(
            TAG,
            "Skip segment kind=${segment.kind.name} auto=${prompt.autoSkip} nearEnd=$nearEnd",
        )
        return true
    }

    private companion object {
        const val TAG: String = "Playback"
    }
}
