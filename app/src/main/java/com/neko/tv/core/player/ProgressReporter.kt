package com.neko.tv.core.player

import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.logging.DiagnosticLog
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
 * Single, serial progress reporter for the current playback session.
 *
 * - `Playing` is sent once when playback actually starts (engine switches never resend it).
 * - Periodic `Progress` comes from exactly one `while (isActive) { report(); delay(10s) }` loop.
 * - Intermediate reload states (stream reload / transcode audio switch / episode switch) are
 *   skipped while `readinessCheck()` is false so stale 0ms progress is never posted.
 * - Extra `pause`/`unpause`/`seek` events are merged with a 1s per-event throttle.
 * - `Stopped` is sent once per playback session with a bounded timeout after the loop is cancelled.
 * - Episode switches reuse this exact class: [stop] old session first, then [startSession] with
 *   fresh one-shot guards, so a second reporting loop can never exist.
 */
class ProgressReporter(
    private val repository: PlaybackRepository,
    private val clock: MonotonicClock,
    private val scope: CoroutineScope,
    private val progressIntervalMillis: Long = DEFAULT_INTERVAL_MILLIS,
    private val eventThrottleMillis: Long = DEFAULT_EVENT_THROTTLE_MILLIS,
    private val stoppedTimeoutMillis: Long = DEFAULT_STOPPED_TIMEOUT_MILLIS,
    private val readySupplier: () -> Boolean = { true },
    private val reportTimeoutMillis: Long = DEFAULT_REPORT_TIMEOUT_MILLIS,
) {
    private var loopJob: Job? = null
    private var currentPlan: PlaybackSessionPlan? = null
    private var positionSupplier: () -> Long = { 0L }
    private var tracksSupplier: () -> Pair<Int?, Int?> = { null to null }
    private var readinessCheck: () -> Boolean = readySupplier

    private val playingSent = AtomicBoolean(false)
    private val stoppedSent = AtomicBoolean(false)
    private val backgroundPauseSent = AtomicBoolean(false)
    private val seekEventThrottle = EventThrottler(eventThrottleMillis) { clock.nowMillis() }
    private val pauseEventThrottle = EventThrottler(eventThrottleMillis) { clock.nowMillis() }
    private val unpauseEventThrottle = EventThrottler(eventThrottleMillis) { clock.nowMillis() }
    private val loopLaunches = AtomicInteger(0)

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
        seekEventThrottle.reset()
        pauseEventThrottle.reset()
        unpauseEventThrottle.reset()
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

    /** Replaces the plan for an in-session reload (fallback / track switch) without new guards. */
    fun replacePlan(plan: PlaybackSessionPlan) {
        if (currentPlan != null) currentPlan = plan
    }

    /** Installs the controller's readiness predicate used to skip unstable timeupdate posts. */
    fun setReadinessCheck(check: () -> Boolean) {
        readinessCheck = check
    }

    fun currentSessionPlan(): PlaybackSessionPlan? = currentPlan

    /** Sends `Playing` once per session, then ensures the periodic loop is running. */
    suspend fun markPlayingStarted() {
        if (!playingSent.compareAndSet(false, true)) return
        val plan = currentPlan ?: return
        val (audio, subtitle) = tracksSupplier()
        reportBounded("Playing") {
            repository.reportPlaying(plan, positionSupplier(), audio, subtitle)
        }
        if (loopJob?.isActive != true) startLoop()
    }

    /**
     * Throttled seek completion: only one `seek` Progress per second; the debounced seek already
     * happened, so no extra post is emitted from the debounce callback itself. The next periodic
     * timeupdate carries the new position.
     */
    fun markSeekReported() {
        seekEventThrottle.tryAcquire()
    }

    /** throttled pause/unpause event; failures are silently discarded. */
    suspend fun reportEvent(eventName: String) {
        when (eventName) {
            "pause" -> if (!pauseEventThrottle.tryAcquire()) return
            "unpause" -> if (!unpauseEventThrottle.tryAcquire()) return
            "seek" -> {
                if (!seekEventThrottle.tryAcquire()) return
                return
            }
        }
        reportProgressSafely(eventName)
    }

    /** Background transition: pause + exactly one immediate Progress without ending the session. */
    suspend fun reportBackgroundPause() {
        if (!backgroundPauseSent.compareAndSet(false, true)) return
        reportProgressSafely("pause", allowWhenNotReady = true)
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
            }?.logFailure("Stopped")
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
                reportProgressSafely("timeupdate")
                delay(progressIntervalMillis)
            }
        }
    }

    private suspend fun reportProgressSafely(
        eventName: String,
        allowWhenNotReady: Boolean = false,
    ) {
        val plan = currentPlan ?: return
        // Never post intermediate 0ms progress while the engine is reloading a stream or new item.
        if (!allowWhenNotReady && !readinessCheck()) return
        val (audio, subtitle) = tracksSupplier()
        // Progress POST failures are silently discarded: no retry, no playback interruption.
        reportBounded("Progress($eventName)") {
            repository.reportProgress(plan, positionSupplier(), audio, subtitle, eventName)
        }
    }

    /**
     * Bounds one reporting attempt end-to-end (permit wait + connect + read/write) so a slow
     * network can never stall the serial loop or the next episode switch.
     */
    private suspend fun reportBounded(kind: String, block: suspend () -> Result<Unit>) {
        val result = withTimeoutOrNull(reportTimeoutMillis) { block() }
        if (result == null) {
            DiagnosticLog.w("Progress", "$kind report timed out")
            return
        }
        result.logFailure(kind)
    }

    private fun Result<Unit>.logFailure(kind: String) {
        val error = exceptionOrNull() ?: return
        DiagnosticLog.w("Progress", "$kind report failed: ${error.javaClass.simpleName}")
    }

    companion object {
        const val DEFAULT_INTERVAL_MILLIS: Long = 10_000L
        const val DEFAULT_EVENT_THROTTLE_MILLIS: Long = 1_000L
        const val DEFAULT_STOPPED_TIMEOUT_MILLIS: Long = 3_000L
        const val DEFAULT_REPORT_TIMEOUT_MILLIS: Long = 8_000L
    }
}

/** Thread-safe single-event 1s throttle: requires a gap of [windowMillis] between acceptances. */
internal class EventThrottler(
    private val windowMillis: Long,
    private val now: () -> Long,
) {
    private var lastAcceptedAt: Long? = null

    @Synchronized
    fun tryAcquire(): Boolean {
        val current = now()
        val previous = lastAcceptedAt
        if (previous != null && current - previous < windowMillis) return false
        lastAcceptedAt = current
        return true
    }

    @Synchronized
    fun reset() {
        lastAcceptedAt = null
    }
}
