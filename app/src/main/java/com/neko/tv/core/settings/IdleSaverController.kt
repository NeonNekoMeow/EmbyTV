package com.neko.tv.core.settings

import com.neko.tv.core.common.MonotonicClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Local-only idle screen saver timer.
 *
 * A single coroutine Job waits for the remaining idle time; interactions only extend the
 * deadline and leave a running timer in place (it re-checks the elapsed time when it wakes and
 * keeps waiting for the remaining interval). A timeout of 0 minutes cancels the job and never
 * starts the saver. The controller is paused on `onStop` and reset on `onStart`; it performs zero
 * network work.
 */
class IdleSaverController(
    private val clock: MonotonicClock,
    private val scope: CoroutineScope,
    private val onIdleChange: (Boolean) -> Unit,
) {
    private var timeoutMs: Long = DEFAULT_TIMEOUT_MINUTES * 60_000L
    private var lastInteractionAt: Long = clock.nowMillis()
    private var paused = false
    private var blocked = false
    private var idle = false
    private var job: Job? = null

    val isIdle: Boolean get() = idle

    fun configure(minutes: Int) {
        timeoutMs = minutes.coerceAtLeast(0) * 60_000L
        lastInteractionAt = clock.nowMillis()
        schedule(forceRestart = true)
    }

    fun notifyInteraction() {
        lastInteractionAt = clock.nowMillis()
        if (idle) setIdle(false)
        schedule()
    }

    /**
     * Temporarily suspend the saver while a modal dialog window is open. The idle timer is
     * reset when the block is lifted, so the saver restarts with a full interval afterwards.
     */
    fun setBlocked(value: Boolean) {
        if (blocked == value) return
        blocked = value
        lastInteractionAt = clock.nowMillis()
        if (blocked) {
            cancelTimer()
            if (idle) setIdle(false)
        } else {
            schedule(forceRestart = true)
        }
    }

    fun onStart() {
        paused = false
        lastInteractionAt = clock.nowMillis()
        schedule(forceRestart = true)
    }

    fun onStop() {
        paused = true
        cancelTimer()
        if (idle) setIdle(false)
    }

    private fun setIdle(value: Boolean) {
        if (idle == value) return
        idle = value
        onIdleChange(value)
    }

    private fun cancelTimer() {
        job?.cancel()
        job = null
    }

    private fun schedule(forceRestart: Boolean = false) {
        if (paused || blocked || timeoutMs <= 0L) {
            cancelTimer()
            return
        }
        if (forceRestart) cancelTimer()
        val elapsed = (clock.nowMillis() - lastInteractionAt).coerceAtLeast(0L)
        val remaining = timeoutMs - elapsed
        if (remaining <= 0L) {
            cancelTimer()
            setIdle(true)
            return
        }
        if (job?.isActive == true) return
        job = scope.launch {
            var wait = remaining
            while (wait > 0L) {
                delay(wait)
                if (paused || blocked || timeoutMs <= 0L) return@launch
                val idleElapsed = (clock.nowMillis() - lastInteractionAt).coerceAtLeast(0L)
                wait = timeoutMs - idleElapsed
            }
            if (!paused && !blocked && timeoutMs > 0L &&
                clock.nowMillis() - lastInteractionAt >= timeoutMs
            ) {
                setIdle(true)
            }
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MINUTES: Int = 15
    }
}
