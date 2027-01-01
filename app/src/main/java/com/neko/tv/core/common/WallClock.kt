package com.neko.tv.core.common

/**
 * Wall-clock time source (epoch milliseconds) used for persistent cache expiry.
 * Unlike [MonotonicClock], this survives process death and device reboot; tests can inject
 * a deterministic clock.
 */
fun interface WallClock {
    fun nowMillis(): Long
}
