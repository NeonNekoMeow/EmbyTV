package com.neko.tv.core.danmaku.engine.utils

/**
 * External timeline source for the forked AkDanmaku engine. Implementations return the current
 * video position in milliseconds; the timer derives frame deltas from this value instead of
 * running its own wall-clock timeline.
 */
fun interface DanmakuClock {
    fun currentTimeMs(): Long
}
