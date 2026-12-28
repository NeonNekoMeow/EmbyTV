package com.example.embytv.core.player

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Session-wide guard that allows at most one DirectPlay -> Transcode fallback.
 *
 * The flag survives manual engine switching; only a new playback session may create a fresh policy.
 */
class DirectPlayFallbackPolicy {
    private val used = AtomicBoolean(false)

    val isUsed: Boolean get() = used.get()

    /** Returns true exactly once per playback session. */
    fun tryConsume(): Boolean = used.compareAndSet(false, true)
}
