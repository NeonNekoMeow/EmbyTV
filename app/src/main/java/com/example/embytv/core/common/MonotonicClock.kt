package com.example.embytv.core.common

/**
 * Monotonic time source used for UI throttling such as the home refresh cooldown.
 * Injected so JVM unit tests can advance time deterministically.
 */
fun interface MonotonicClock {
    fun nowMillis(): Long
}
