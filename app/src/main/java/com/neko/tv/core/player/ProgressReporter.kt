package com.neko.tv.core.player

import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.logging.DiagnosticLog
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
 * - `Stopped` is sent once per playback session with a bounded timeout after the loop and any
 *   in-flight event/Progress reports are cancelled and joined, so stopping is always last.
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
    @Volatile
    private var backgroundPauseJob: Job? = null
    private var currentPlan: PlaybackSessionPlan? = null

    /** Terminal/session boundary gate plus in-flight report jobs joined before Stopped. */
    private val sessionEnding = AtomicBoolean(false)
    private val operationLock = Any()
    private val activeOperations = mutableSetOf<Job>()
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
        backgroundPauseJob?.cancel()
        backgroundPauseJob = null
        val staleOperations = synchronized(operationLock) { activeOperations.toList() }
        staleOperations.forEach { it.cancel() }
        sessionEnding.set(false)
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
        if (sessionEnding.get()) return
        if (!playingSent.compareAndSet(false, true)) return
        val plan = currentPlan ?: return
        val (audio, subtitle) = tracksSupplier()
        reportBounded("Playing") {
            repository.reportPlaying(plan, positionSupplier(), audio, subtitle)
        }
        if (!sessionEnding.get() && loopJob?.isActive != true) startLoop()
    }

    /**
     * Throttled seek completion: at most one `seek` Progress per second after the debounced seek
     * has been applied. Failures are silently discarded and the periodic loop continues.
     */
    fun markSeekReported() {
        if (sessionEnding.get()) return
        if (!seekEventThrottle.tryAcquire()) return
        launchOperation { reportProgressSafely("seek") }
    }

    /** Throttled pause/unpause/seek event; failures are silently discarded. */
    suspend fun reportEvent(eventName: String) {
        if (sessionEnding.get()) return
        if (eventName == "unpause") backgroundPauseSent.set(false)
        when (eventName) {
            "pause" -> if (!pauseEventThrottle.tryAcquire()) return
            "unpause" -> if (!unpauseEventThrottle.tryAcquire()) return
            "seek" -> if (!seekEventThrottle.tryAcquire()) return
        }
        reportProgressSafely(eventName)
    }

    /** Launches a tracked throttled event report bound to the current session. */
    fun requestEvent(eventName: String) {
        launchOperation { reportEvent(eventName) }
    }

    /** Marks Playing (once) then launches a tracked event, preserving unpause ordering. */
    fun requestPlayingStartedThenEvent(eventName: String) {
        launchOperation {
            markPlayingStarted()
            reportEvent(eventName)
        }
    }

    /** Background transition: pause + exactly one immediate Progress without ending the session. */
    suspend fun reportBackgroundPause() {
        if (sessionEnding.get()) return
        if (currentPlan == null) return
        if (!backgroundPauseSent.compareAndSet(false, true)) return
        reportProgressSafely("pause", allowWhenNotReady = true)
    }

    /** Launches the one-shot background pause report on the reporter scope. */
    fun requestBackgroundPause() {
        if (sessionEnding.get()) return
        if (backgroundPauseSent.get() || backgroundPauseJob?.isActive == true) return
        backgroundPauseJob = launchOperation { reportBackgroundPause() }
    }

    fun resumeFromBackground() {
        backgroundPauseJob?.cancel()
        backgroundPauseJob = null
        backgroundPauseSent.set(false)
    }

    /** Cancels the periodic loop first, then sends `Stopped` at most once per session. */
    suspend fun stop() {
        sessionEnding.set(true)
        backgroundPauseJob?.cancel()
        backgroundPauseJob = null
        loopJob?.cancelAndJoin()
        loopJob = null
        cancelAndJoinOperations()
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
        sessionEnding.set(true)
        loopJob?.cancel()
        loopJob = null
        backgroundPauseJob?.cancel()
        backgroundPauseJob = null
        cancelOperations()
    }

    private fun startLoop() {
        if (sessionEnding.get()) return
        loopJob?.cancel()
        loopLaunches.incrementAndGet()
        loopJob = scope.launch {
            while (isActive) {
                reportProgressSafely("timeupdate")
                delay(progressIntervalMillis)
            }
        }
    }

    private fun launchOperation(block: suspend () -> Unit): Job? {
        if (sessionEnding.get()) return null
        val job = scope.launch(start = CoroutineStart.LAZY) { block() }
        val registered = synchronized(operationLock) {
            if (sessionEnding.get()) {
                false
            } else {
                activeOperations += job
                true
            }
        }
        if (!registered) {
            job.cancel()
            return null
        }
        job.invokeOnCompletion { synchronized(operationLock) { activeOperations -= job } }
        job.start()
        return job
    }

    private fun cancelOperations() {
        val operations = synchronized(operationLock) { activeOperations.toList() }
        operations.forEach { it.cancel() }
    }

    private suspend fun cancelAndJoinOperations() {
        while (true) {
            val operations = synchronized(operationLock) { activeOperations.toList() }
            if (operations.isEmpty()) return
            operations.forEach { it.cancel() }
            operations.forEach { it.join() }
            synchronized(operationLock) { activeOperations.removeAll(operations.toSet()) }
        }
    }

    private suspend fun runTrackedOperation(block: suspend () -> Unit) {
        if (sessionEnding.get()) return
        coroutineScope {
            val job = launch(start = CoroutineStart.LAZY) {
                if (!sessionEnding.get()) block()
            }
            val registered = synchronized(operationLock) {
                if (sessionEnding.get()) {
                    false
                } else {
                    activeOperations += job
                    true
                }
            }
            if (!registered) {
                job.cancel()
                return@coroutineScope
            }
            try {
                job.start()
                job.join()
            } finally {
                synchronized(operationLock) { activeOperations -= job }
            }
            currentCoroutineContext().ensureActive()
        }
    }

    private suspend fun reportProgressSafely(
        eventName: String,
        allowWhenNotReady: Boolean = false,
    ) {
        if (sessionEnding.get()) return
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
        if (sessionEnding.get()) return
        var result: Result<Unit>? = null
        var completed = false
        runTrackedOperation {
            val outcome = withTimeoutOrNull(reportTimeoutMillis) { block() }
            result = outcome
            completed = outcome != null
        }
        if (!completed) {
            if (!sessionEnding.get()) {
                DiagnosticLog.w("Progress", "$kind report timed out")
            }
            return
        }
        result?.logFailure(kind)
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
