package com.neko.tv.core.player

import com.neko.tv.core.skip.SkipSegment
import com.neko.tv.core.skip.SkipSegmentKind

/** Pure trigger rule for the next-episode card: last 30s or the start of a known credits segment. */
object NextEpisodePromptPolicy {

    const val LAST_30_SECONDS_MS: Long = 30_000L

    fun shouldShow(
        positionMs: Long,
        durationMs: Long,
        creditsSegment: SkipSegment?,
    ): Boolean {
        if (durationMs <= 0L || positionMs < 0L) return false
        val remaining = durationMs - positionMs
        if (remaining in 0L..LAST_30_SECONDS_MS) return true
        val credits = creditsSegment
            ?.takeIf { it.kind == SkipSegmentKind.CREDITS }
            ?: return false
        val endMs = (credits.endMs ?: durationMs).coerceAtMost(durationMs)
        return positionMs >= credits.startMs && positionMs < endMs
    }
}
