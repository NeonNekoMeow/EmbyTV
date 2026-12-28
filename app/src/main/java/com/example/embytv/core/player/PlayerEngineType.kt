package com.example.embytv.core.player

/** Engine kinds supported by the full-screen player. */
enum class PlayerEngineType(
    val displayName: String,
    val preferenceValue: String,
) {
    MEDIA3(displayName = "Media3", preferenceValue = "media3"),
    MPV(displayName = "MPV", preferenceValue = "mpv");

    val other: PlayerEngineType get() = if (this == MEDIA3) MPV else MEDIA3

    companion object {
        fun fromPreference(value: String?): PlayerEngineType =
            entries.firstOrNull { it.preferenceValue.equals(value, ignoreCase = true) } ?: MEDIA3
    }
}
