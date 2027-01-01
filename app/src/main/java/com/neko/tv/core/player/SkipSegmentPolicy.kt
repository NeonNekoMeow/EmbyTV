package com.neko.tv.core.player

import com.neko.tv.core.skip.SkipSegment
import com.neko.tv.core.skip.SkipSegmentKind

/**
 * Pure skip-timeline rules shared by PlaybackController and JVM tests:
 * interval clamping, trigger eligibility, skip targets and end-of-media handling.
 * Online timestamps are untrusted input and always clamped to the real duration first.
 */
object SkipSegmentPolicy {
    const val MIN_SEGMENT_MS = 2_000L
    const val MIN_REMAINING_MS = 3_000L
    const val PROMPT_VISIBLE_SECONDS = 8
    const val END_GUARD_MS = 500L

    /** Sorted, duration-clamped segments; invalid/out-of-range intervals are dropped. */
    fun effectiveSegments(
        segments: List<SkipSegment>,
        durationMs: Long,
        enabledKinds: Set<SkipSegmentKind>,
    ): List<SkipSegment> {
        if (durationMs <= 0L) return emptyList()
        return segments.asSequence()
            .filter { it.kind in enabledKinds && it.startMs >= 0L && it.startMs < durationMs }
            .mapNotNull { segment ->
                val rawEnd = segment.endMs ?: if (segment.kind == SkipSegmentKind.CREDITS) durationMs else return@mapNotNull null
                val end = rawEnd.coerceAtMost(durationMs)
                if (end <= segment.startMs) return@mapNotNull null
                if (end - segment.startMs < MIN_SEGMENT_MS) return@mapNotNull null
                if (segment.endMs != null && segment.endMs > durationMs) {
                    // A timestamp past the real duration belongs to a different release/cut; do not
                    // silently truncate a segment that is mostly outside this file.
                    val overflow = segment.endMs - durationMs
                    if (overflow > 15_000L) return@mapNotNull null
                }
                segment.copy(endMs = end)
            }
            .sortedWith(compareBy<SkipSegment> { it.startMs }.thenBy { it.endMs ?: Long.MAX_VALUE })
            .toList()
    }

    /** First segment currently being played that has enough time left to be worth offering. */
    fun eligibleSegment(
        segments: List<SkipSegment>,
        positionMs: Long,
        durationMs: Long,
        enabledKinds: Set<SkipSegmentKind>,
        handledIds: Set<String>,
    ): SkipSegment? {
        if (positionMs < 0L || durationMs <= 0L) return null
        return effectiveSegments(segments, durationMs, enabledKinds).firstOrNull { segment ->
            segment.id !in handledIds &&
                positionMs >= segment.startMs &&
                positionMs < segment.endMs!! &&
                segment.endMs - positionMs >= MIN_REMAINING_MS
        }
    }

    /** Local seek destination for a segment; null when the target would not move forward. */
    fun skipTargetMs(segment: SkipSegment, durationMs: Long, positionMs: Long): Long? {
        if (durationMs <= 0L) return null
        val raw = segment.endMs ?: durationMs
        val target = raw.coerceIn(0L, durationMs)
        if (target <= positionMs) return null
        if (target - positionMs < 500L) return null
        return target
    }

    /** True when skipping would land at (or almost at) the natural end of the media. */
    fun isNearEnd(targetMs: Long, durationMs: Long): Boolean =
        durationMs > 0L && targetMs >= durationMs - END_GUARD_MS

    /**
     * Seek just before EOF so the engine emits its normal ended state. Never seek exactly to
     * duration (some engines ignore it) and never move backwards.
     */
    fun endSeekTargetMs(durationMs: Long, positionMs: Long): Long {
        if (durationMs <= 1L) return positionMs
        if (positionMs >= durationMs - 1L) return positionMs
        val guard = END_GUARD_MS.coerceAtMost(durationMs / 2L)
        return maxOf(positionMs, (durationMs - guard).coerceAtLeast(0L))
            .coerceAtMost(durationMs - 1L)
    }
}
