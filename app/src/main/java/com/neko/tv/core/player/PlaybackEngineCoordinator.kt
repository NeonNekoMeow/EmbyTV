package com.neko.tv.core.player

import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
