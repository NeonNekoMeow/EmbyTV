package com.example.embytv.core.settings

/** Playback quality presets mapped directly to PlaybackInfo's MaxStreamingBitrate. */
enum class PlaybackQuality(
    val bitrate: Long,
    val preferenceValue: String,
) {
    AUTO(120_000_000L, "auto_120"),
    MBPS_40(40_000_000L, "40"),
    MBPS_20(20_000_000L, "20"),
    MBPS_10(10_000_000L, "10"),
    MBPS_8(8_000_000L, "8");

    val maxStreamingBitrate: Long get() = bitrate

    companion object {
        fun fromPreference(value: String?): PlaybackQuality =
            entries.firstOrNull { it.preferenceValue.equals(value, ignoreCase = true) } ?: AUTO
    }
}

/** How the initial subtitle track is chosen when a playback session starts. */
enum class SubtitlePreference(val preferenceValue: String) {
    SERVER_DEFAULT("server_default"),
    PREFER_CHINESE("prefer_chinese"),
    OFF("off");

    companion object {
        fun fromPreference(value: String?): SubtitlePreference =
            entries.firstOrNull { it.preferenceValue.equals(value, ignoreCase = true) }
                ?: SERVER_DEFAULT
    }
}

/** Immutable snapshot of all persisted user settings used by playback and the settings page. */
data class AppSettings(
    val playbackQuality: PlaybackQuality = PlaybackQuality.AUTO,
    val preferDirectPlay: Boolean = true,
    val autoPlayNext: Boolean = true,
    val subtitlePreference: SubtitlePreference = SubtitlePreference.SERVER_DEFAULT,
) {
    val maxStreamingBitrate: Long get() = playbackQuality.bitrate
}
