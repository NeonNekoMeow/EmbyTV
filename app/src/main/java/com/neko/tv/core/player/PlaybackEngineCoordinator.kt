package com.neko.tv.core.player

import android.view.Surface
import com.neko.tv.core.logging.DiagnosticLog
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Lightweight counters for the 500ms playback state copy chain
 * (Media3 position poll -> engine StateFlow -> coordinator/controller -> PlayerViewModel flows).
 *
 * Only atomic increments run on the hot path. A low-frequency summary log is emitted at most once
 * per [SUMMARY_INTERVAL_MILLIS] from the ViewModel collect loop and contains counts only.
 */
internal object PlaybackStateFlowMetrics {
    private val positionPolls = AtomicLong(0L)
    private val positionRefreshes = AtomicLong(0L)
    private val engineStateEmits = AtomicLong(0L)
    private val engineToControllerUpdates = AtomicLong(0L)
    private val viewModelCollects = AtomicLong(0L)
    private val viewModelChromeUpdates = AtomicLong(0L)
    private val viewModelProgressUpdates = AtomicLong(0L)
    private val lastSummaryAtMillis = AtomicLong(Long.MIN_VALUE)

    fun recordPositionPoll() {
        positionPolls.incrementAndGet()
    }

    fun recordPositionRefresh() {
        positionRefreshes.incrementAndGet()
    }

    fun recordEngineStateEmit() {
        engineStateEmits.incrementAndGet()
    }

    fun recordEngineToControllerUpdate() {
        engineToControllerUpdates.incrementAndGet()
    }

    fun recordViewModelCollect() {
        viewModelCollects.incrementAndGet()
    }

    fun recordViewModelChromeUpdate() {
        viewModelChromeUpdates.incrementAndGet()
    }

    fun recordViewModelProgressUpdate() {
        viewModelProgressUpdates.incrementAndGet()
    }

    fun snapshot(): Snapshot = Snapshot(
        positionPolls = positionPolls.get(),
        positionRefreshes = positionRefreshes.get(),
        engineStateEmits = engineStateEmits.get(),
        engineToControllerUpdates = engineToControllerUpdates.get(),
        viewModelCollects = viewModelCollects.get(),
        viewModelChromeUpdates = viewModelChromeUpdates.get(),
        viewModelProgressUpdates = viewModelProgressUpdates.get(),
    )

    /**
     * Emits a counts-only summary at most once per interval. The first call only arms the sample
     * window so a fresh session does not log before any traffic can be observed.
     */
    fun maybeLogSummary(nowMillis: Long): Boolean {
        while (true) {
            val last = lastSummaryAtMillis.get()
            if (last != Long.MIN_VALUE && nowMillis - last < SUMMARY_INTERVAL_MILLIS) return false
            if (last == Long.MIN_VALUE) {
                if (lastSummaryAtMillis.compareAndSet(Long.MIN_VALUE, nowMillis)) return false
                continue
            }
            if (!lastSummaryAtMillis.compareAndSet(last, nowMillis)) continue
            val counts = snapshot()
            DiagnosticLog.i(
                TAG,
                "State copy summary: polls=${counts.positionPolls} " +
                    "refreshes=${counts.positionRefreshes} " +
                    "engineEmits=${counts.engineStateEmits} " +
                    "controllerUpdates=${counts.engineToControllerUpdates} " +
                    "vmCollects=${counts.viewModelCollects} " +
                    "chromeUpdates=${counts.viewModelChromeUpdates} " +
                    "progressUpdates=${counts.viewModelProgressUpdates}",
            )
            return true
        }
    }

    /** Test-only reset so throttle/counter assertions start from a clean baseline. */
    fun resetForTests() {
        positionPolls.set(0L)
        positionRefreshes.set(0L)
        engineStateEmits.set(0L)
        engineToControllerUpdates.set(0L)
        viewModelCollects.set(0L)
        viewModelChromeUpdates.set(0L)
        viewModelProgressUpdates.set(0L)
        lastSummaryAtMillis.set(Long.MIN_VALUE)
    }

    data class Snapshot(
        val positionPolls: Long,
        val positionRefreshes: Long,
        val engineStateEmits: Long,
        val engineToControllerUpdates: Long,
        val viewModelCollects: Long,
        val viewModelChromeUpdates: Long,
        val viewModelProgressUpdates: Long,
    )

    const val SUMMARY_INTERVAL_MILLIS: Long = 30_000L
    private const val TAG: String = "PlaybackFlow"
}

/**
 * Owns the single active [PlayerEngine] and its lifecycle: creation, state/error collectors,
 * stored-surface attachment and idempotent release.
 *
 * Concurrency model:
 * - [exclusive] serializes engine replacement transactions (ensure / kernel switch), matching the
 *   old single non-reentrant switch mutex.
 * - [lock] guards the engine reference, collector jobs and stored surface so synchronous callers
 *   (release, surface attach/detach) never observe a half-updated state.
 * - [current] and [snapshot] are lock-free reads through the `@Volatile` engine reference.
 */
internal class PlaybackEngineCoordinator(
    private val scope: CoroutineScope,
    private val createEngine: (PlayerEngineType) -> PlayerEngine,
    private val onState: (PlayerEngine, PlayerEngineState, PlayerEngineState) -> Unit,
    private val onError: (PlayerEngine, PlayerEngineError) -> Unit,
) {
    private val exclusive = Mutex()
    private val lock = Any()

    @Volatile
    private var engine: PlayerEngine? = null
    private var engineStateJob: Job? = null
    private var engineErrorJob: Job? = null
    private var surface: Surface? = null

    val current: PlayerEngine?
        get() = engine

    val activeCount: Int
        get() = if (engine != null) 1 else 0

    fun snapshot(): PlayerEngineState? = engine?.state?.value

    /**
     * Returns the active engine when it matches [type]; otherwise releases it and creates/binds a
     * new one. [configure] runs after binding and before the engine is returned.
     */
    suspend fun ensure(type: PlayerEngineType, configure: (PlayerEngine) -> Unit): PlayerEngine =
        exclusive.withLock {
            synchronized(lock) {
                val existing = engine
                if (existing != null && existing.type == type) {
                    existing
                } else {
                    createAndBindLocked(type, configure)
                }
            }
        }

    /**
     * Runs [block] while holding the non-reentrant engine transaction mutex. Callbacks or
     * nested switch launches therefore wait instead of re-entering a half-finished replacement.
     */
    suspend fun <T> withExclusive(block: () -> T): T = exclusive.withLock { block() }

    /**
     * Atomically releases the current engine, creates/binds a replacement of [type], then runs
     * [block] (expected inside [withExclusive]). The monitor is not held during [block].
     */
    fun replaceExclusive(
        type: PlayerEngineType,
        configure: (PlayerEngine) -> Unit,
        block: (PlayerEngine) -> Unit,
    ) {
        val created = synchronized(lock) { createAndBindLocked(type, configure) }
        block(created)
    }

    private fun createAndBindLocked(
        type: PlayerEngineType,
        configure: (PlayerEngine) -> Unit,
    ): PlayerEngine {
        releaseLocked()
        val created = createEngine(type)
        engine = created
        bindLocked(created)
        configure(created)
        surface?.let(created::attachSurface)
        return created
    }

    private fun bindLocked(created: PlayerEngine) {
        engineStateJob?.cancel()
        engineErrorJob?.cancel()
        engineStateJob = scope.launch {
            var previousSnapshot = PlayerEngineState()
            created.state.collect { snapshot ->
                if (engine !== created) return@collect
                PlaybackStateFlowMetrics.recordEngineStateEmit()
                onState(created, previousSnapshot, snapshot)
                previousSnapshot = snapshot
            }
        }
        engineErrorJob = scope.launch {
            created.errors.collect { error ->
                if (engine === created) onError(created, error)
            }
        }
    }

    /** Idempotent: cancels collectors, releases the engine and clears the reference. */
    fun release() {
        synchronized(lock) { releaseLocked() }
    }

    private fun releaseLocked() {
        engineStateJob?.cancel()
        engineStateJob = null
        engineErrorJob?.cancel()
        engineErrorJob = null
        engine?.release()
        engine = null
    }

    /** Stores [surface] and attaches a non-null surface to the active engine; returns the active engine. */
    fun attachSurface(surface: Surface?): PlayerEngine? = synchronized(lock) {
        this.surface = surface
        val active = engine
        if (surface != null) active?.attachSurface(surface)
        active
    }

    /** Pauses and detaches the active engine before its surface is destroyed, then clears it. */
    fun pauseAndDetachSurface() {
        synchronized(lock) {
            engine?.pause()
            engine?.detachSurface()
            surface = null
        }
    }

    fun detachSurface() {
        synchronized(lock) {
            surface = null
            engine?.detachSurface()
        }
    }

    fun clearSurface() {
        synchronized(lock) { surface = null }
    }
}
