package com.neko.tv.core.common.paging

import com.neko.tv.core.common.MonotonicClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Shared monotonic refresh cooldown (3 seconds by default).
 *
 * Several [PagedListGuard] instances can share one cooldown when their lists/tabs share a single
 * refresh button (for example Watch Hub tabs). Tests inject a fake [MonotonicClock] to advance
 * time deterministically.
 */
class RefreshCooldown(
    private val clock: MonotonicClock = MonotonicClock { System.nanoTime() / 1_000_000L },
    private val cooldownMillis: Long = PagedListGuard.DEFAULT_REFRESH_COOLDOWN_MILLIS,
) {
    private var lastAcceptedAt: Long? = null

    /** True when a refresh click would be accepted at [nowMillis]. Never mutates state. */
    fun isAllowed(nowMillis: Long = clock.nowMillis()): Boolean {
        val last = lastAcceptedAt ?: return true
        return nowMillis - last >= cooldownMillis
    }

    /** Accepts a refresh click and starts the cooldown when allowed; returns false while cooling. */
    fun tryAccept(nowMillis: Long = clock.nowMillis()): Boolean {
        if (!isAllowed(nowMillis)) return false
        lastAcceptedAt = nowMillis
        return true
    }

    /** Marks a refresh as accepted at [nowMillis] (callers that already checked [isAllowed]). */
    fun accept(nowMillis: Long = clock.nowMillis()) {
        lastAcceptedAt = nowMillis
    }

    fun reset() {
        lastAcceptedAt = null
    }
}

/**
 * Shared request/pagination guard used by list pagers and single-flight request flows.
 *
 * A guard instance represents one logical list or request lane and unifies:
 * - request sequence tokens ([nextSequence] / [isCurrent]) so stale results are discarded;
 * - ownership of at most one cancellable in-flight [Job] ([launch] / [cancelInFlight]);
 * - the StartIndex cursor ([nextStartIndex], [canLoadMore], loaded-index dedupe);
 * - the explicit-refresh cooldown ([canRefresh] / [tryAcceptRefresh]) using an injected
 *   [MonotonicClock].
 *
 * Callers that do not paginate (Detail item/episode requests, Home per-library latest loads) use
 * the sequence/job subset only; pagers additionally use the cursor helpers. The guard has no
 * Android dependencies and is unit-testable with a virtual clock.
 */
class PagedListGuard(
    private val clock: MonotonicClock = MonotonicClock { System.nanoTime() / 1_000_000L },
    refreshCooldownMillis: Long = DEFAULT_REFRESH_COOLDOWN_MILLIS,
    private val refreshCooldown: RefreshCooldown = RefreshCooldown(clock, refreshCooldownMillis),
) {
    private var sequence: Int = 0
    private var job: Job? = null
    private val loadedIndices = HashSet<Int>()
    private var nextIndex: Int = 0
    private var moreAvailable: Boolean = true

    /** Current request sequence; a result is fresh only when its captured token matches this. */
    val currentSequence: Int
        get() = sequence

    /** Next StartIndex to request for the current query/list. */
    val nextStartIndex: Int
        get() = nextIndex

    /** Whether more pages may be requested for the current query/list. */
    val canLoadMore: Boolean
        get() = moreAvailable

    /** True while the guarded request job is still running. */
    val isInFlight: Boolean
        get() = job?.isActive == true

    /** Advances and returns the request sequence; all previously issued tokens become stale. */
    fun nextSequence(): Int {
        sequence += 1
        return sequence
    }

    /** Invalidates all issued tokens without starting a new request. */
    fun invalidateSequence(): Int = nextSequence()

    /** True when [seq] is still the current request sequence. */
    fun isCurrent(seq: Int): Boolean = seq == sequence

    /**
     * Launches [block] on [scope] and stores the returned Job as the guarded in-flight job.
     * Does not change the sequence token; callers allocate/invalidate tokens via [nextSequence]
     * or [invalidateSequence] at the point where a new request or generation starts.
     */
    fun launch(scope: CoroutineScope, block: suspend () -> Unit): Job {
        val started = scope.launch { block() }
        job = started
        return started
    }

    /**
     * Cancels and clears the guarded job. Returns true only when the previous job was active,
     * matching callers that release loading state only for genuinely in-flight work.
     */
    fun cancelInFlight(): Boolean {
        val active = job
        job = null
        val wasActive = active?.isActive == true
        active?.cancel()
        return wasActive
    }

    /** Marks [startIndex] as requested for the current query; returns false when already loaded. */
    fun markLoaded(startIndex: Int): Boolean = loadedIndices.add(startIndex)

    fun isLoaded(startIndex: Int): Boolean = startIndex in loadedIndices

    fun unmarkLoaded(startIndex: Int) {
        loadedIndices.remove(startIndex)
    }

    fun clearLoadedIndices() {
        loadedIndices.clear()
    }

    fun setNextStartIndex(index: Int) {
        nextIndex = index
    }

    fun setCanLoadMore(value: Boolean) {
        moreAvailable = value
    }

    /** Applies a page outcome: advances the cursor and records whether another page exists. */
    fun onPageLoaded(startIndex: Int, itemCount: Int, stop: Boolean) {
        nextIndex = startIndex + itemCount
        moreAvailable = !stop
    }

    /** Clears the pagination cursor for a retry/new query without touching sequence or job. */
    fun resetCursor() {
        loadedIndices.clear()
        nextIndex = 0
        moreAvailable = true
    }

    /** Resets cursor/paging state, invalidates the sequence and cancels any in-flight job. */
    fun resetPaging() {
        resetCursor()
        sequence += 1
        cancelInFlight()
    }

    /** True when an explicit refresh would be accepted at [nowMillis]. */
    fun canRefresh(nowMillis: Long = clock.nowMillis()): Boolean =
        refreshCooldown.isAllowed(nowMillis)

    /** Accepts a refresh click and starts the cooldown when allowed; false while cooling down. */
    fun tryAcceptRefresh(nowMillis: Long = clock.nowMillis()): Boolean =
        refreshCooldown.tryAccept(nowMillis)

    /** Records an already-validated refresh click at [nowMillis]. */
    fun acceptRefresh(nowMillis: Long = clock.nowMillis()) {
        refreshCooldown.accept(nowMillis)
    }

    fun resetRefreshCooldown() {
        refreshCooldown.reset()
    }

    companion object {
        const val DEFAULT_REFRESH_COOLDOWN_MILLIS: Long = 3_000L
    }
}
