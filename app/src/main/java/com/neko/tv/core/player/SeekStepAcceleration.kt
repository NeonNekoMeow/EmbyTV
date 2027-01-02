package com.neko.tv.core.player

/**
 * Progressive seek-step repetition tracker inspired by Kodi's skip steps.
 *
 * Rapid presses in the same direction within [windowMs] step up the seek distance:
 * 1st press = 1× base, 2nd = 3×, 3rd = 6×, 4th and later = 10×. Changing direction or pausing
 * longer than the window restarts from the base step.
 */
class RepeatedSeekStepTracker(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
) {
    private var lastDirection: Int = 0
    private var lastPressAtMs: Long = Long.MIN_VALUE
    private var pressCount: Int = 0

    fun nextStepMs(direction: Int, baseStepMs: Long, nowMs: Long): Long {
        if (direction == 0) {
            reset()
            return 0L
        }
        val base = baseStepMs.coerceAtLeast(MIN_STEP_MS)
        val withinWindow = direction == lastDirection &&
            lastPressAtMs != Long.MIN_VALUE &&
            nowMs >= lastPressAtMs &&
            nowMs - lastPressAtMs <= windowMs
        pressCount = if (withinWindow) pressCount + 1 else 1
        lastDirection = direction
        lastPressAtMs = nowMs
        return base * seekStepMultiplierForPressCount(pressCount)
    }

    fun reset() {
        lastDirection = 0
        lastPressAtMs = Long.MIN_VALUE
        pressCount = 0
    }

    companion object {
        const val DEFAULT_WINDOW_MS: Long = 750L
        const val MIN_STEP_MS: Long = 1_000L

        /** 1 → 1×, 2 → 3×, 3 → 6×, 4+ → 10×. */
        fun seekStepMultiplierForPressCount(pressCount: Int): Int = when {
            pressCount <= 1 -> 1
            pressCount == 2 -> 3
            pressCount == 3 -> 6
            else -> 10
        }
    }
}
