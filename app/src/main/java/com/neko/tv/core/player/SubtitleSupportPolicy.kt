package com.neko.tv.core.player

/**
 * Pure subtitle capability checks shared by PlaybackController and the player UI.
 * Media3 does not render ASS/SSA streams (external or embedded); mpv does via libass.
 */
object SubtitleSupportPolicy {

    fun containsAssOrSsa(subtitleStreams: List<PlaybackStream>): Boolean =
        subtitleStreams.any { stream ->
            stream.format.equals("ass", ignoreCase = true) ||
                stream.format.equals("ssa", ignoreCase = true)
        }

    /** True only for Media3 sessions whose plan contains any ASS/SSA subtitle stream. */
    fun shouldShowUnsupportedAssHint(
        engineType: PlayerEngineType,
        subtitleStreams: List<PlaybackStream>,
    ): Boolean = engineType == PlayerEngineType.MEDIA3 && containsAssOrSsa(subtitleStreams)
}
