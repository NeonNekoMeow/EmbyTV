package com.neko.tv.core.player

import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Owns the end-of-episode next-episode flow: one-shot next-episode resolution, the one-shot
 * prefetch of the next episode's direct-play plan, and the prompt countdown that auto-advances
 * when it reaches zero. Countdown freezes while paused/backgrounded and never auto-advances once
 * the passout-protection window has expired.
 */
internal class NextEpisodeCoordinator(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<PlayerSessionState>,
    private val repository: PlaybackRepository,
    private val settings: () -> AppSettings,
    private val isForeground: () -> Boolean,
    private val isDestroyed: () -> Boolean,
    private val isPassoutExpired: () -> Boolean,
    private val hasRequestedSeriesEpisodes: (String) -> Boolean,
    private val playEpisode: (String, String) -> Unit,
) {
    private var nextEpisodeCheckedFor: String? = null
    private var nextEpisodePromptDismissedFor: String? = null
    private var nextEpisodePromptFor: String? = null
    private var nextEpisodeCountdownJob: Job? = null
    // Next-episode prefetch: at most one in-flight PlaybackInfo for the next episode, reused when
    // the switch happens so each episode still requests PlaybackInfo at most once in total.
    private var nextEpisodePrefetchJob: Job? = null
    private var prefetchedNextEpisodePlan: Pair<String, PlaybackSessionPlan>? = null

    /** Resets per-item state; [nextEpisodePromptDismissedFor] intentionally survives. */
    fun resetForNewItem() {
        nextEpisodeCountdownJob?.cancel()
        nextEpisodeCountdownJob = null
        nextEpisodePromptFor = null
        nextEpisodeCheckedFor = null
        nextEpisodePrefetchJob?.cancel()
        nextEpisodePrefetchJob = null
        prefetchedNextEpisodePlan = null
    }

    fun freezeCountdown() {
        nextEpisodeCountdownJob?.cancel()
        nextEpisodeCountdownJob = null
    }

    /** Cancels an in-flight prefetch and drops any prefetched plan (terminal release). */
    fun cancelPrefetch() {
        nextEpisodePrefetchJob?.cancel()
        nextEpisodePrefetchJob = null
        prefetchedNextEpisodePlan = null
    }

    /** Cancels any prefetch job, clears the slot and returns the prefetched plan for [episodeId]. */
    fun consumePrefetchedPlan(episodeId: String): PlaybackSessionPlan? {
        nextEpisodePrefetchJob?.cancel()
        nextEpisodePrefetchJob = null
        return takePrefetchedPlan(episodeId)
    }

    /**
     * Resolves the next episode exactly once per item using only in-memory state. If the list is
     * still loading, this returns without requesting anything extra.
     */
    fun resolveIfNeeded(itemId: String) {
        if (itemId.isBlank() || nextEpisodeCheckedFor == itemId) return
        val current = state.value
        if (!current.isEpisode) {
            nextEpisodeCheckedFor = itemId
            return
        }
        val seriesId = current.seriesId ?: return
        if (current.episodesLoading || !hasRequestedSeriesEpisodes(seriesId)) return
        // List fetch has completed (even empty/failed): consume the one-shot check.
        nextEpisodeCheckedFor = itemId
        val episodes = current.episodes
        val index = episodes.indexOfFirst { it.id == itemId }
        val next = if (index >= 0 && index + 1 < episodes.size) episodes[index + 1] else null
        state.update { it.copy(nextEpisode = next) }
    }

    fun isPromptBlockedFor(itemId: String): Boolean =
        itemId == nextEpisodePromptDismissedFor || itemId == nextEpisodePromptFor

    fun showPrompt(episode: PlayerEpisode) {
        val itemId = state.value.currentEpisodeId
        if (itemId.isBlank()) return
        DiagnosticLog.i(TAG, "Next episode prompt for ${episode.id.take(64)}")
        nextEpisodePromptFor = itemId
        freezeCountdown()
        val countdownSeconds = com.neko.tv.core.settings.PlaybackQoSSettings
            .validNextEpisodeCountdownSeconds(settings().nextEpisodeCountdownSeconds)
        state.update {
            it.copy(
                nextEpisodePrompt = NextEpisodePrompt(
                    episode = episode,
                    secondsRemaining = countdownSeconds,
                ),
            )
        }
        prefetchNextEpisodePlan(episode)
        resumeCountdownIfNeeded()
    }

    fun resumeCountdownIfNeeded() {
        if (!isForeground() || !state.value.isPlaying) return
        val prompt = state.value.nextEpisodePrompt ?: return
        if (nextEpisodeCountdownJob?.isActive == true) return
        startNextEpisodeCountdown(prompt.episode, prompt.secondsRemaining.coerceAtLeast(0))
    }

    fun confirm() {
        val prompt = state.value.nextEpisodePrompt ?: return
        dismissNextEpisodePrompt()
        playEpisode(prompt.episode.id, prompt.episode.name)
    }

    fun cancel() {
        DiagnosticLog.i(TAG, "Next episode prompt cancelled")
        nextEpisodePromptDismissedFor = state.value.currentEpisodeId
        nextEpisodePromptFor = null
        dismissNextEpisodePrompt()
    }

    fun onPlaybackEnded() {
        val current = state.value
        if (!current.autoPlayNextEnabled || !current.isEpisode) return
        if (current.isEpisodeSwitching || current.isPreparing) return
        if (current.currentEpisodeId == nextEpisodePromptDismissedFor) return
        if (isPassoutExpired()) {
            DiagnosticLog.i(TAG, "Passout protection: auto-next skipped")
            return
        }
        val next = current.nextEpisode ?: return
        DiagnosticLog.i(TAG, "Playback ended; auto-playing next episode")
        playEpisode(next.id, next.name)
    }

    private fun startNextEpisodeCountdown(episode: PlayerEpisode, startSeconds: Int) {
        nextEpisodeCountdownJob?.cancel()
        nextEpisodeCountdownJob = scope.launch {
            var remaining = startSeconds
            while (isActive && remaining > 0) {
                delay(1_000L)
                val current = state.value
                val prompt = current.nextEpisodePrompt ?: return@launch
                if (prompt.episode.id != episode.id) return@launch
                if (!isForeground() || !current.isPlaying) {
                    state.update { it.copy(nextEpisodePrompt = prompt.copy(secondsRemaining = remaining)) }
                    return@launch
                }
                remaining -= 1
                if (remaining <= 0) {
                    val latest = state.value
                    if (!isForeground() || !latest.isPlaying || isPassoutExpired()) {
                        state.update { it.copy(nextEpisodePrompt = prompt.copy(secondsRemaining = 0)) }
                        return@launch
                    }
                    state.update { it.copy(nextEpisodePrompt = null) }
                    nextEpisodePromptFor = null
                    playEpisode(episode.id, episode.name)
                    return@launch
                }
                state.update {
                    it.copy(nextEpisodePrompt = prompt.copy(secondsRemaining = remaining))
                }
            }
        }
    }

    private fun dismissNextEpisodePrompt() {
        nextEpisodeCountdownJob?.cancel()
        nextEpisodeCountdownJob = null
        state.update { it.copy(nextEpisodePrompt = null) }
    }

    /**
     * Pre-resolves the next episode's direct-play plan when the end-of-episode prompt appears
     * (remaining <= 30s while auto-play-next is enabled): one PlaybackInfo for the next episode
     * only (no Playing/Progress side effects), reused by the switch so the switch itself issues
     * no PlaybackInfo. Silent on failure — the switch falls back to a normal fetchPlan.
     * Starting an episode never prefetches, so existing "one PlaybackInfo per episode start"
     * assertions stay intact.
     */
    private fun prefetchNextEpisodePlan(episode: PlayerEpisode) {
        if (isDestroyed()) return
        if (!state.value.autoPlayNextEnabled) return
        val existing = prefetchedNextEpisodePlan
        if (existing != null && existing.first == episode.id) return
        if (nextEpisodePrefetchJob?.isActive == true) return
        prefetchedNextEpisodePlan = null
        nextEpisodePrefetchJob = scope.launch {
            try {
                val plan = repository.fetchPlan(
                    itemId = episode.id,
                    mediaSourceId = null,
                    engineType = state.value.engineType,
                    enableDirectPlay = true,
                    itemTitle = episode.name,
                )
                if (isDestroyed()) return@launch
                // Keep it only while it is still the next episode of the current item.
                if (state.value.nextEpisode?.id == episode.id) {
                    prefetchedNextEpisodePlan = episode.id to plan
                    DiagnosticLog.i(TAG, "Prefetched next episode plan item=${episode.id.take(64)}")
                }
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w(
                    TAG,
                    "Next episode prefetch failed: ${error.javaClass.simpleName}",
                )
            }
        }
    }

    /** Takes the prefetched plan when it belongs to [episodeId]; always clears the cache slot. */
    private fun takePrefetchedPlan(episodeId: String): PlaybackSessionPlan? {
        val cached = prefetchedNextEpisodePlan
        prefetchedNextEpisodePlan = null
        return cached?.takeIf { it.first == episodeId }?.second
    }

    private companion object {
        const val TAG: String = "Playback"
    }
}
