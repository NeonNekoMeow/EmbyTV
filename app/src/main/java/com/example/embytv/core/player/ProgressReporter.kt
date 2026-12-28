package com.example.embytv.core.player

import com.example.embytv.core.common.MonotonicClock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Single, serial progress reporter for one playback session.
 *
 * - `Playing` is sent once when playback actually starts (engine switches never resend it).
 * - Periodic `Progress` comes from exactly one `while (isActive) { report(); delay(10s) }` loop.
 * - Extra `pause`/`unpause`/`seek` events are merged with a 1s per-event throttle.
 * - `Stopped` is sent once per session with a bounded timeout after the loop is cancelled.
 */
class ProgressReporter(
    private val repository: PlaybackRepository,
    private val clock: MonotonicClock,
    private val scope: CoroutineScope,
    private val progressIntervalMillis: Long = DEFAULT_INTERVAL_MILLIS,
    private val eventThrottleMillis: Long = DEFAULT_EVENT_THROTTLE_MILLIS,
    private val stoppedTimeoutMillis: Long = DEFAULT_STOPPED_TIMEOUT_MILLIS,
) {
    private var loopJob: Job? = null
    private var currentPlan: PlaybackSessionPlan? = null
    private var positionSupplier: () -> Long = { 0L }
    private var tracksSupplier: () -> Pair<Int?, Int?> = { null to null }

    private val playingSent = AtomicBoolean(false)
    private val stoppedSent = AtomicBoolean(false)
    private val backgroundPauseSent = AtomicBoolean(false)
    private val loopLaunches = AtomicInteger(0)
    private val lastEventAt = mutableMapOf<String, Long>()

    /** Number of active periodic loops; always 0 or 1. */
    val activeLoopCount: Int get() = if (loopJob?.isActive == true) 1 else 0

    /** Number of loops ever launched in this session, exposed for deterministic tests. */
    fun loopLaunchCount(): Int = loopLaunches.get()

    /** Begins a new playback session; cancels any previous loop and resets one-shot guards. */
    fun startSession(
        plan: PlaybackSessionPlan,
        positionSupplier: () -> Long,
        tracksSupplier: () -> Pair<Int?, Int?>,
    ) {
        loopJob?.cancel()
        loopJob = null
        currentPlan = plan
        this.positionSupplier = positionSupplier
        this.tracksSupplier = tracksSupplier
        playingSent.set(false)
        stoppedSent.set(false)
        backgroundPauseSent.set(false)
        lastEventAt.clear()
        startLoop()
    }

    /** Rebinds the position/track suppliers on engine switch without restarting the loop. */
    fun updateSources(
        positionSupplier: () -> Long,
        tracksSupplier: () -> Pair<Int?, Int?>,
    ) {
        this.positionSupplier = positionSupplier
        this.tracksSupplier = tracksSupplier
    }

    /** Sends `Playing` once per session, then ensures the periodic loop is running. */
    suspend fun markPlayingStarted() {
        if (!playingSent.compareAndSet(false, true)) return
        val plan = currentPlan ?: return
        val (audio, subtitle) = tracksSupplier()
        repository.reportPlaying(plan, positionSupplier(), audio, subtitle)
        if (loopJob?.isActive != true) startLoop()
    }

    /** throttled pause/unpause/seek event; failures are silently discarded. */
    suspend fun reportEvent(eventName: String) {
        val now = clock.nowMillis()
        val previous = lastEventAt[eventName]
        if (previous != null && now - previous < eventThrottleMillis) return
        lastEventAt[eventName] = now
        reportProgressSafely(eventName)
    }

    /** Background transition: pause + exactly one immediate Progress without ending the session. */
    suspend fun reportBackgroundPause() {
        if (!backgroundPauseSent.compareAndSet(false, true)) return
        reportProgressSafely("pause", bypassThrottle = true)
    }

    fun resumeFromBackground() {
        backgroundPauseSent.set(false)
    }

    /** Cancels the periodic loop first, then sends `Stopped` at most once per session. */
    suspend fun stop() {
        loopJob?.cancelAndJoin()
        loopJob = null
        val plan = currentPlan ?: return
        if (!stoppedSent.compareAndSet(false, true)) return
        val position = positionSupplier()
        withContext(NonCancellable) {
            withTimeoutOrNull(stoppedTimeoutMillis) {
                repository.reportStopped(plan, position)
            }
        }
    }

    fun cancelLoop() {
        loopJob?.cancel()
        loopJob = null
    }

    private fun startLoop() {
        loopJob?.cancel()
        loopLaunches.incrementAndGet()
        loopJob = scope.launch {
            while (isActive) {
                reportProgressSafely("timeupdate", bypassThrottle = true)
                delay(progressIntervalMillis)
            }
        }
    }

    private suspend fun reportProgressSafely(
        eventName: String,
        bypassThrottle: Boolean = false,
    ) {
        val plan = currentPlan ?: return
        if (!bypassThrottle) {
            val now = clock.nowMillis()
            val previous = lastEventAt[eventName]
            if (previous != null && now - previous < eventThrottleMillis) return
            lastEventAt[eventName] = now
        }
        val (audio, subtitle) = tracksSupplier()
        // Progress POST failures are silently discarded: no retry, no playback interruption.
        repository.reportProgress(plan, positionSupplier(), audio, subtitle, eventName)
    }

    companion object {
        const val DEFAULT_INTERVAL_MILLIS: Long = 10_000L
        const val DEFAULT_EVENT_THROTTLE_MILLIS: Long = 1_000L
        const val DEFAULT_STOPPED_TIMEOUT_MILLIS: Long = 3_000L
    }
}
