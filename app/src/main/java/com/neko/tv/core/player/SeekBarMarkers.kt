package com.neko.tv.core.player

import com.neko.tv.core.skip.SkipSegment
import com.neko.tv.core.skip.SkipSegmentKind

/** Normalized progress-bar interval for an enabled intro/credits skip segment. */
data class SkipBarMarker(
    val kind: SkipSegmentKind,
    val startFraction: Float,
    val endFraction: Float,
)

/** Pure mapping from skip segments to progress-bar fractions; no chapter markers. */
object SkipBarMarkers {

    private const val MIN_VISIBLE_SEGMENT_MS = 2_000L

    fun build(durationMs: Long, segments: List<SkipSegment>): List<SkipBarMarker> {
        if (durationMs <= 0L) return emptyList()
        val duration = durationMs.toDouble()
        return segments.asSequence()
            .filter { it.kind == SkipSegmentKind.INTRO || it.kind == SkipSegmentKind.CREDITS }
            .filter { it.startMs >= 0L && it.startMs < durationMs }
            .mapNotNull { segment ->
                val rawEnd = segment.endMs ?: durationMs
                val end = rawEnd.coerceAtMost(durationMs)
                if (end <= segment.startMs || end - segment.startMs < MIN_VISIBLE_SEGMENT_MS) {
                    return@mapNotNull null
                }
                val startFraction = (segment.startMs / duration).coerceIn(0.0, 1.0).toFloat()
                val endFraction = (end / duration).coerceIn(0.0, 1.0).toFloat()
                if (endFraction <= startFraction) return@mapNotNull null
                SkipBarMarker(
                    kind = segment.kind,
                    startFraction = startFraction,
                    endFraction = endFraction,
                )
            }
            .sortedBy { it.startFraction }
            .toList()
    }
}
