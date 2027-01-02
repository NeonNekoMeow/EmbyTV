package com.neko.tv.core.player

/**
 * Pure-Kotlin mirror of a parsed subtitle cue. [text] keeps the original [CharSequence]
 * (including Android `Spanned` styling in production) instead of flattening it with `toString()`;
 * layout fields are nullable so only explicitly set Media3 cue properties are re-applied.
 *
 * Media3 1.8's `Cue` exposes line/lineType/lineAnchor/position/positionAnchor/size/textSize/
 * textSizeType/windowColor plus textAlignment/multiRowAlignment. Background/foreground colors have
 * no dedicated Cue getters in 1.8 (colors travel inside the styled text spans), so those fields
 * remain nullable/null for forward compatibility.
 */
data class SubtitleCue(
    val text: CharSequence,
    val line: Float? = null,
    val lineType: Int? = null,
    val position: Float? = null,
    val positionAnchor: Int? = null,
    val size: Float? = null,
    val textSize: Float? = null,
    val textSizeType: Int? = null,
    val windowColor: Int? = null,
    val backgroundColor: Int? = null,
    val foregroundColor: Int? = null,
    val lineAnchor: Int? = null,
    val textAlignment: String? = null,
    val multiRowAlignment: String? = null,
    /**
     * Bitmap subtitle payload (PGS/DVB image cue) carried as `android.graphics.Bitmap` through the
     * engine/controller state to the Android `SubtitleView`. Typed as `Any?` so this model stays
     * pure-JVM testable; text cues leave it null.
     */
    val bitmap: Any? = null,
    /** Optional relative bitmap height (Media3 Cue.bitmapHeight); null means unset. */
    val bitmapHeight: Float? = null,
)

/** A cue is renderable when it has non-blank text or a bitmap payload (e.g. PGS). */
fun subtitleCueHasRenderableContent(text: CharSequence?, bitmap: Any?): Boolean =
    !text.isNullOrBlank() || bitmap != null
