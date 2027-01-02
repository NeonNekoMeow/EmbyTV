package com.neko.tv.core.settings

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
    PREFER_ZH_HANT("prefer_zh_hant"),
    PREFER_ENGLISH("prefer_en"),
    PREFER_JAPANESE("prefer_ja"),
    OFF("off");

    companion object {
        fun fromPreference(value: String?): SubtitlePreference =
            entries.firstOrNull { it.preferenceValue.equals(value, ignoreCase = true) }
                ?: SERVER_DEFAULT
    }
}

/** Preferred audio track language when a new playback session starts. */
enum class AudioLanguagePreference(val preferenceValue: String) {
    AUTO("auto"),
    PREFER_CHINESE("prefer_chinese"),
    PREFER_ZH_HANT("prefer_zh_hant"),
    PREFER_ENGLISH("prefer_en"),
    PREFER_JAPANESE("prefer_ja");

    companion object {
        fun fromPreference(value: String?): AudioLanguagePreference =
            entries.firstOrNull { it.preferenceValue.equals(value, ignoreCase = true) }
                ?: AUTO
    }
}

/** Behavior when a selected subtitle is ASS/SSA on the Media3 kernel. */
enum class AssMpvSwitchMode(val preferenceValue: String) {
    MANUAL("manual"),
    AUTO("auto");

    companion object {
        fun fromPreference(value: String?): AssMpvSwitchMode =
            entries.firstOrNull { it.preferenceValue == value } ?: MANUAL
    }
}

/** Preferred playback kernel. AUTO maps to Media3 first with a one-shot mpv fallback. */
enum class KernelPreference(val preferenceValue: String) {
    AUTO("auto"),
    MEDIA3("media3"),
    MPV("mpv");

    companion object {
        fun fromPreference(value: String?): KernelPreference =
            entries.firstOrNull { it.preferenceValue == value } ?: AUTO
    }
}

/** Hardware decoding preference shared by both engines. */
enum class HwDecMode(val preferenceValue: String) {
    AUTO("auto"),
    FORCE_HW("force_hw"),
    SOFTWARE("software");

    companion object {
        fun fromPreference(value: String?): HwDecMode =
            entries.firstOrNull { it.preferenceValue == value } ?: AUTO
    }
}

/** Player buffer sizing strategy; maps to Media3 LoadControl / mpv cache options. */
enum class BufferStrategy(val preferenceValue: String) {
    BALANCED("balanced"),
    SMOOTH("smooth"),
    LOW_MEMORY("low_memory");

    companion object {
        fun fromPreference(value: String?): BufferStrategy =
            entries.firstOrNull { it.preferenceValue == value } ?: BALANCED
    }
}

/** Output resolution cap; AUTO_4K applies no local track-size limit. */
enum class ResolutionCap(
    val preferenceValue: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val bitrateCeiling: Long,
) {
    AUTO_4K("auto_4k", 3840, 2160, 120_000_000L),
    P1080("p1080", 1920, 1080, 20_000_000L),
    P720("p720", 1280, 720, 8_000_000L),
    P480("p480", 854, 480, 4_000_000L);

    companion object {
        fun fromPreference(value: String?): ResolutionCap =
            entries.firstOrNull { it.preferenceValue == value } ?: AUTO_4K
    }
}

/** Display refresh-rate handling while playing. */
enum class RefreshRateMode(val preferenceValue: String) {
    MATCH_SOURCE("match_source"),
    FORCE_60("force_60"),
    FORCE_50("force_50");

    companion object {
        fun fromPreference(value: String?): RefreshRateMode =
            entries.firstOrNull { it.preferenceValue == value } ?: MATCH_SOURCE
    }
}

/** Aspect-ratio picture frame; AUTO/ORIGINAL keep the full-screen fit. */
enum class AspectSetting(val preferenceValue: String) {
    AUTO("auto"),
    RATIO_16_9("16_9"),
    RATIO_4_3("4_3"),
    ORIGINAL("original");

    companion object {
        fun fromPreference(value: String?): AspectSetting =
            entries.firstOrNull { it.preferenceValue == value } ?: AUTO
    }
}

/** Speaker layout preference for both engines. */
enum class AudioOutputChannels(val preferenceValue: String, val channelCount: Int) {
    AUTO("auto", 0),
    STEREO("stereo", 2),
    SURROUND_5_1("5_1", 6),
    SURROUND_7_1("7_1", 8);

    companion object {
        fun fromPreference(value: String?): AudioOutputChannels =
            entries.firstOrNull { it.preferenceValue == value } ?: AUTO
    }
}

/** Backup subtitle language used only when the primary preference misses. */
enum class SubtitleLanguageBackup(val preferenceValue: String) {
    OFF("off"),
    ZH_HANS("zh_hans"),
    EN("en");

    companion object {
        fun fromPreference(value: String?): SubtitleLanguageBackup =
            entries.firstOrNull { it.preferenceValue == value } ?: OFF
    }
}

/** Subtitle visual style (Media3 SubtitleView / mpv sub-* properties). */
enum class SubtitleStyleMode(val preferenceValue: String) {
    DEFAULT("default"),
    OUTLINE("outline"),
    TRANSLUCENT_BG("translucent_bg"),
    PURE_WHITE("pure_white"),
    CUSTOM("custom");

    companion object {
        fun fromPreference(value: String?): SubtitleStyleMode =
            entries.firstOrNull { it.preferenceValue == value } ?: DEFAULT
    }
}

/** Custom subtitle foreground color (used when [SubtitleStyleMode.CUSTOM] is active). */
enum class SubtitleColorMode(val preferenceValue: String) {
    WHITE("white"),
    YELLOW("yellow"),
    CYAN("cyan"),
    GREEN("green");

    companion object {
        fun fromPreference(value: String?): SubtitleColorMode =
            entries.firstOrNull { it.preferenceValue == value } ?: WHITE
    }
}

/** Custom subtitle outline thickness (used when [SubtitleStyleMode.CUSTOM] is active). */
enum class SubtitleOutlineWidth(val preferenceValue: String, val mpvBorderSize: Float) {
    NONE("none", 0f),
    THIN("thin", 1.5f),
    MEDIUM("medium", 2.5f),
    THICK("thick", 3.5f);

    companion object {
        fun fromPreference(value: String?): SubtitleOutlineWidth =
            entries.firstOrNull { it.preferenceValue == value } ?: MEDIUM
    }
}

/** Vertical subtitle anchor. */
enum class SubtitlePositionMode(val preferenceValue: String) {
    BOTTOM("bottom"),
    TOP("top");

    companion object {
        fun fromPreference(value: String?): SubtitlePositionMode =
            entries.firstOrNull { it.preferenceValue == value } ?: BOTTOM
    }
}

/** ASS/SSA style override level for mpv/libass. */
enum class AssOverrideMode(val preferenceValue: String, val mpvValue: String) {
    NO_OVERRIDE("no", "no"),
    SCALE("scale", "scale"),
    FORCE("force", "force");

    companion object {
        fun fromPreference(value: String?): AssOverrideMode =
            entries.firstOrNull { it.preferenceValue == value } ?: NO_OVERRIDE
    }
}

/** Media3 video render surface type; chosen once per new playback session. */
enum class VideoRenderSurfaceMode(val preferenceValue: String) {
    SURFACE_VIEW("surface_view"),
    TEXTURE_VIEW("texture_view");

    companion object {
        fun fromPreference(value: String?): VideoRenderSurfaceMode =
            entries.firstOrNull { it.preferenceValue == value } ?: SURFACE_VIEW
    }
}

/** HDR output preference; persisted honestly (no public force-HDR API exists). */
enum class HdrOutputMode(val preferenceValue: String) {
    AUTO("auto"),
    ALWAYS_ON("always_on"),
    OFF("off");

    companion object {
        fun fromPreference(value: String?): HdrOutputMode =
            entries.firstOrNull { it.preferenceValue == value } ?: AUTO
    }
}

/**
 * mpv video output driver. mpv is fixed to `vo=gpu-next` (libplacebo) on Android external
 * surfaces; legacy persisted values ("gpu", blank, unknown) migrate to [GPU_NEXT] and there is
 * no silent fallback to the old `gpu` driver.
 */
enum class MpvVideoOutputMode(val preferenceValue: String, val mpvValue: String) {
    GPU_NEXT("gpu_next", "gpu-next");

    companion object {
        fun fromPreference(@Suppress("UNUSED_PARAMETER") value: String?): MpvVideoOutputMode = GPU_NEXT
    }
}

/** mpv GPU API. Lowercase values are passed straight to mpv's `gpu-api`. */
enum class MpvGpuApiMode(val preferenceValue: String, val mpvValue: String) {
    AUTO("auto", "auto"),
    VULKAN("vulkan", "vulkan"),
    OPENGL("opengl", "opengl");

    companion object {
        fun fromPreference(value: String?): MpvGpuApiMode =
            entries.firstOrNull { it.preferenceValue == value } ?: AUTO
    }
}

/** mpv HDR→SDR tone mapping. `linear` approximates "off" (no tone-curve compression). */
enum class MpvTonemapMode(val preferenceValue: String, val mpvValue: String) {
    AUTO("auto", "auto"),
    BT_2390("bt_2390", "bt.2390"),
    CLIP("clip", "clip"),
    LINEAR("linear", "linear");

    companion object {
        fun fromPreference(value: String?): MpvTonemapMode =
            entries.firstOrNull { it.preferenceValue == value } ?: AUTO
    }
}

/** mpv upscaling algorithm; `nearest` renders pixel-perfect (never mpv's invalid `no`). */
enum class MpvScaleAlgorithm(val preferenceValue: String, val mpvValue: String) {
    BILINEAR("bilinear", "bilinear"),
    LANCZOS("lanczos", "lanczos"),
    SPLINE36("spline36", "spline36"),
    NEAREST("nearest", "nearest");

    companion object {
        fun fromPreference(value: String?): MpvScaleAlgorithm =
            entries.firstOrNull { it.preferenceValue == value } ?: LANCZOS
    }
}

/** App theme: dark (default), follow system, or neutral light. Never blue. */
enum class UiThemeSetting(val preferenceValue: String) {
    DARK("dark"),
    SYSTEM("system"),
    LIGHT("light");

    companion object {
        fun fromPreference(value: String?): UiThemeSetting =
            entries.firstOrNull { it.preferenceValue == value } ?: DARK
    }
}

/** Online intro/credits skip behavior. Default OFF keeps all third-party lookups opt-in. */
enum class SkipModeSetting(val preferenceValue: String) {
    OFF("off"),
    PROMPT("prompt"),
    COUNTDOWN("countdown");

    companion object {
        fun fromPreference(value: String?): SkipModeSetting =
            entries.firstOrNull { it.preferenceValue == value } ?: OFF

        fun validCountdownSeconds(value: Int?): Int =
            value?.takeIf { it == 3 || it == 5 || it == 10 } ?: 5
    }
}

/** Validation helpers for the playback QoL options; unknown/absent values fall back safely. */
object PlaybackQoSSettings {
    private val RESUME_REWIND_SECONDS = setOf(0, 3, 5, 10, 15, 30)
    private val PASSOUT_MINUTES = setOf(0, 60, 120, 180)
    private val NEXT_EPISODE_COUNTDOWNS = setOf(5, 10, 15, 30, 60)

    fun validResumeRewindSeconds(value: Int?): Int =
        value?.takeIf { it in RESUME_REWIND_SECONDS } ?: 0

    fun validPassoutProtectionMinutes(value: Int?): Int =
        value?.takeIf { it in PASSOUT_MINUTES } ?: 0

    fun validNextEpisodeCountdownSeconds(value: Int?): Int =
        value?.takeIf { it in NEXT_EPISODE_COUNTDOWNS } ?: 10
}

/** Home screen row layout. STANDARD keeps the original order and card sizes. */
enum class HomeLayoutMode(val preferenceValue: String) {
    STANDARD("standard"),
    COMPACT("compact"),
    LIBRARY_FIRST("library_first");

    companion object {
        fun fromPreference(value: String?): HomeLayoutMode =
            entries.firstOrNull { it.preferenceValue == value } ?: STANDARD
    }
}

/**
 * Immutable snapshot of all persisted user settings used by playback and the settings page.
 *
 * The original four fields keep their types, defaults and semantics; newer fields are appended
 * at the end with defaults so existing constructors and tests keep compiling unchanged.
 */
data class AppSettings(
    val playbackQuality: PlaybackQuality = PlaybackQuality.AUTO,
    val preferDirectPlay: Boolean = true,
    val autoPlayNext: Boolean = true,
    val subtitlePreference: SubtitlePreference = SubtitlePreference.SERVER_DEFAULT,
    // --- Stage 6 settings-center expansion (all appended with defaults) ---
    val kernel: KernelPreference = KernelPreference.AUTO,
    val hwDec: HwDecMode = HwDecMode.AUTO,
    val bufferStrategy: BufferStrategy = BufferStrategy.BALANCED,
    val allowNonSecureDecoder: Boolean = false,
    val seekStepSeconds: Int = 10,
    val defaultSpeed: Float = 1.0f,
    val resolution: ResolutionCap = ResolutionCap.AUTO_4K,
    val refreshRateMode: RefreshRateMode = RefreshRateMode.MATCH_SOURCE,
    val aspect: AspectSetting = AspectSetting.AUTO,
    val zoomPercent: Int = 100,
    val videoRenderSurface: VideoRenderSurfaceMode = VideoRenderSurfaceMode.SURFACE_VIEW,
    val hdrOutput: HdrOutputMode = HdrOutputMode.AUTO,
    val tunnelEnabled: Boolean = true,
    val mpvVideoOutput: MpvVideoOutputMode = MpvVideoOutputMode.GPU_NEXT,
    val mpvGpuApi: MpvGpuApiMode = MpvGpuApiMode.AUTO,
    val mpvTonemap: MpvTonemapMode = MpvTonemapMode.AUTO,
    val mpvScaleAlgorithm: MpvScaleAlgorithm = MpvScaleAlgorithm.LANCZOS,
    val mpvMotionInterpolation: Boolean = false,
    val audioOutputChannels: AudioOutputChannels = AudioOutputChannels.AUTO,
    val media3AudioPassthrough: Boolean = true,
    val mpvAudioPassthrough: Boolean = false,
    val audioOffload: Boolean = true,
    val nightMode: Boolean = false,
    val defaultVolumePercent: Int = 80,
    val audioDelayMs: Int = 0,
    val subtitleLangBackup: SubtitleLanguageBackup = SubtitleLanguageBackup.OFF,
    val showForcedSubtitles: Boolean = false,
    val preferEmbeddedSubtitles: Boolean = true,
    val subtitleStyle: SubtitleStyleMode = SubtitleStyleMode.DEFAULT,
    val subtitleSizePercent: Int = 100,
    val subtitlePosition: SubtitlePositionMode = SubtitlePositionMode.BOTTOM,
    val assOverride: AssOverrideMode = AssOverrideMode.NO_OVERRIDE,
    val subtitleDelayTenths: Int = 0,
    val theme: UiThemeSetting = UiThemeSetting.DARK,
    val motionEnabled: Boolean = true,
    val showItemTitles: Boolean = true,
    val homeLayout: HomeLayoutMode = HomeLayoutMode.STANDARD,
    val screenSaverMinutes: Int = 15,
    val hideWatched: Boolean = false,
    val wifiOnlyHighDef: Boolean = true,
    val maxCacheMb: Int = 128,
    // Online intro/credits skip (opt-in; read once at playback start).
    val skipMode: SkipModeSetting = SkipModeSetting.OFF,
    val skipIntro: Boolean = true,
    val skipOutro: Boolean = true,
    val skipCountdownSeconds: Int = 5,
    // Home/library and playback QoL additions (appended with safe defaults).
    val mergeContinueWatching: Boolean = true,
    val rememberLibraryTab: Boolean = true,
    val resumeRewindSeconds: Int = 0,
    val passoutProtectionMinutes: Int = 0,
    val nextEpisodeCountdownSeconds: Int = 10,
    // Track language preference/memory, ASS→mpv switching and custom subtitle appearance.
    val audioLanguagePreference: AudioLanguagePreference = AudioLanguagePreference.AUTO,
    val rememberTrackLanguage: Boolean = true,
    val assMpvSwitchMode: AssMpvSwitchMode = AssMpvSwitchMode.MANUAL,
    val subtitleColor: SubtitleColorMode = SubtitleColorMode.WHITE,
    val subtitleBackgroundOpacityPercent: Int = 0,
    val subtitleOutline: SubtitleOutlineWidth = SubtitleOutlineWidth.MEDIUM,
    val videoBrightness: Int = 0,
    val videoContrast: Int = 0,
    val videoSaturation: Int = 0,
    val videoGamma: Int = 0,
) {
    val maxStreamingBitrate: Long get() = playbackQuality.bitrate
}
