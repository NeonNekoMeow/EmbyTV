package com.neko.tv.core.player

/** Normalized dynamic range of a video stream. */
enum class VideoDynamicRange {
    SDR,
    HDR10,
    HDR10_PLUS,
    HLG,
    DOLBY_VISION,
}

/**
 * Pure classification helpers for Emby stream metadata (and engine-reported values).
 * Never guesses Dolby support from codec names alone: Atmos requires explicit profile/layout
 * metadata, and unknown inputs return null so callers hide the row instead of fabricating it.
 */
object DolbyFormats {

    fun classifyVideoDynamicRange(
        videoRangeType: String?,
        videoRange: String?,
        colorTransfer: String?,
    ): VideoDynamicRange? {
        val type = videoRangeType?.trim()?.uppercase().orEmpty()
        val range = videoRange?.trim()?.uppercase().orEmpty()
        val transfer = colorTransfer?.trim()?.uppercase().orEmpty()
        if (type.contains("DOVI") || type == "DV" || type.contains("DOLBY") ||
            range.contains("DOVI") || range.contains("DOLBY")
        ) {
            return VideoDynamicRange.DOLBY_VISION
        }
        if (type.contains("HDR10+") || type.contains("HDR10PLUS") || type.contains("HDR10_PLUS")) {
            return VideoDynamicRange.HDR10_PLUS
        }
        if (type.contains("HLG") || range == "HLG" || transfer.contains("HLG")) {
            return VideoDynamicRange.HLG
        }
        if (type.contains("HDR10") || type == "HDR10") return VideoDynamicRange.HDR10
        if (type.contains("SDR") || range == "SDR" || transfer.contains("BT.1886")) {
            return VideoDynamicRange.SDR
        }
        if (transfer.contains("2084") || transfer.contains("PQ") || range.contains("HDR")) {
            return VideoDynamicRange.HDR10
        }
        return null
    }

    fun isDolbyVision(videoRangeType: String?, videoRange: String?): Boolean =
        classifyVideoDynamicRange(videoRangeType, videoRange, null) == VideoDynamicRange.DOLBY_VISION

    /** True only when Emby metadata explicitly mentions Atmos in the audio profile/layout. */
    fun isDolbyAtmos(audioProfile: String?, channelLayout: String?): Boolean =
        (audioProfile ?: "").contains("atmos", ignoreCase = true) ||
            (channelLayout ?: "").contains("atmos", ignoreCase = true)

    fun parseDynamicRange(name: String?): VideoDynamicRange? {
        val raw = name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { VideoDynamicRange.valueOf(raw.uppercase()) }.getOrNull()
    }
}
