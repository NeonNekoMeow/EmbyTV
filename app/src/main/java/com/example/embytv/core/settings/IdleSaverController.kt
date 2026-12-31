package com.example.embytv.core.settings

import com.example.embytv.core.common.MonotonicClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Local-only idle screen saver timer.
 *
 * A single coroutine Job waits for the remaining idle time; any interaction resets it. A
 * timeout of 0 minutes cancels the job and never starts the saver. The controller is paused
 * on `onStop` and reset on `onStart`; it performs zero network work.
 */
class IdleSaverController(
    private val clock: MonotonicClock,
    private val scope: CoroutineScope,
    private val onIdleChange: (Boolean) -> Unit,
) {
    private var timeoutMs: Long = DEFAULT_TIMEOUT_MINUTES * 60_000L
    private var lastInteractionAt: Long = clock.nowMillis()
    private var paused = false
    private var idle = false
    private var job: Job? = null

    val isIdle: Boolean get() = idle

    fun configure(minutes: Int) {
        timeoutMs = minutes.coerceAtLeast(0) * 60_000L
        lastInteractionAt = clock.nowMillis()
        schedule()
    }

    fun notifyInteraction() {
        lastInteractionAt = clock.nowMillis()
        if (idle) setIdle(false)
        schedule()
    }

    fun onStart() {
        paused = false
        lastInteractionAt = clock.nowMillis()
        schedule()
    }

    fun onStop() {
        paused = true
        job?.cancel()
        job = null
        if (idle) setIdle(false)
    }

    private fun setIdle(value: Boolean) {
        if (idle == value) return
        idle = value
        onIdleChange(value)
    }

    private fun schedule() {
        job?.cancel()
        job = null
        if (paused || timeoutMs <= 0L) return
        val elapsed = (clock.nowMillis() - lastInteractionAt).coerceAtLeast(0L)
        val remaining = (timeoutMs - elapsed).coerceAtLeast(0L)
        if (remaining <= 0L) {
            setIdle(true)
            return
        }
        job = scope.launch {
            delay(remaining)
            if (!paused && timeoutMs > 0L &&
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
