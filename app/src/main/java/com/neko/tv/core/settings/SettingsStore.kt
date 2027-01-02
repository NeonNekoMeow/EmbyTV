package com.neko.tv.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Single source of truth for user-facing settings. Playback reads a snapshot once before starting
 * a new session; the settings page observes [settings] as a Flow. Playback never listens to the
 * Flow during a session, so existing streams/subtitles are not reset while changing settings.
 */
interface SettingsStore {
    val settings: StateFlow<AppSettings>

    /** Latest in-memory snapshot (non-suspend fast path for already-seeded values). */
    fun current(): AppSettings = settings.value

    /** Reads and returns the freshest persisted snapshot; called once before starting playback. */
    suspend fun snapshot(): AppSettings = settings.value

    suspend fun setPlaybackQuality(quality: PlaybackQuality)

    suspend fun setPreferDirectPlay(enabled: Boolean)

    suspend fun setAutoPlayNext(enabled: Boolean)

    suspend fun setSubtitlePreference(preference: SubtitlePreference)

    /**
     * Atomic single-write update; implementers must persist and publish the new snapshot before
     * returning. [PreferencesSettingsStore] overrides it with one `dataStore.edit` block so
     * concurrent slider writes cannot interleave; the default re-applies each typed setter path
     * is not available here, so implementations are expected to override [update].
     */
    suspend fun update(transform: (AppSettings) -> AppSettings) {
        // Default read-modify-write for fake implementations: apply the transform to the
        // current snapshot via the concrete setters they implement is impossible generically,
        // so the base default simply keeps the in-memory value in sync.
        transform(snapshot())
    }

    /**
     * Clears only the `emby_settings` preferences file. Never touches the session store
     * (token/serverUrl/deviceId stay), Coil caches, saved servers or search history.
     */
    suspend fun resetToDefaults()
}

/** Simple in-memory implementation used by JVM tests and fallback secondary constructors. */
class InMemorySettingsStore(
    initial: AppSettings = AppSettings(),
) : SettingsStore {
    private val _settings = MutableStateFlow(initial)
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    override suspend fun snapshot(): AppSettings = _settings.value

    override suspend fun setPlaybackQuality(quality: PlaybackQuality) {
        update { it.copy(playbackQuality = quality) }
    }

    override suspend fun setPreferDirectPlay(enabled: Boolean) {
        update { it.copy(preferDirectPlay = enabled) }
    }

    override suspend fun setAutoPlayNext(enabled: Boolean) {
        update { it.copy(autoPlayNext = enabled) }
    }

    override suspend fun setSubtitlePreference(preference: SubtitlePreference) {
        update { it.copy(subtitlePreference = preference) }
    }

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        _settings.value = transform(_settings.value)
    }

    override suspend fun resetToDefaults() {
        _settings.value = AppSettings()
    }
}

private val Context.embySettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_settings",
)

/**
 * Pure mapping from DataStore preferences to [AppSettings]; all default fallbacks live here so
 * key mapping stays unit-testable without Android.
 */
object SettingsPreferencesMapping {
    fun toAppSettings(prefs: Preferences): AppSettings = AppSettings(
        playbackQuality = PlaybackQuality.fromPreference(prefs[Keys.PLAYBACK_QUALITY]),
        preferDirectPlay = prefs[Keys.PREFER_DIRECT_PLAY] ?: true,
        autoPlayNext = prefs[Keys.AUTO_PLAY_NEXT] ?: true,
        subtitlePreference = SubtitlePreference.fromPreference(prefs[Keys.SUBTITLE_PREFERENCE]),
        kernel = KernelPreference.fromPreference(prefs[Keys.KERNEL]),
        hwDec = HwDecMode.fromPreference(prefs[Keys.HW_DEC]),
        bufferStrategy = BufferStrategy.fromPreference(prefs[Keys.BUFFER_STRATEGY]),
        allowNonSecureDecoder = prefs[Keys.ALLOW_NON_SECURE_DECODER] ?: false,
        seekStepSeconds = prefs[Keys.SEEK_STEP_SECONDS] ?: 10,
        defaultSpeed = prefs[Keys.DEFAULT_SPEED]?.toFloatOrNull() ?: 1.0f,
        resolution = ResolutionCap.fromPreference(prefs[Keys.RESOLUTION]),
        refreshRateMode = RefreshRateMode.fromPreference(prefs[Keys.REFRESH_RATE]),
        aspect = AspectSetting.fromPreference(prefs[Keys.ASPECT]),
        zoomPercent = prefs[Keys.ZOOM_PERCENT] ?: 100,
        videoRenderSurface = VideoRenderSurfaceMode.fromPreference(prefs[Keys.VIDEO_RENDER_SURFACE]),
        hdrOutput = HdrOutputMode.fromPreference(prefs[Keys.HDR_OUTPUT]),
        tunnelEnabled = prefs[Keys.TUNNEL_ENABLED] ?: true,
        mpvVideoOutput = MpvVideoOutputMode.fromPreference(prefs[Keys.MPV_VIDEO_OUTPUT]),
        mpvGpuApi = MpvGpuApiMode.fromPreference(prefs[Keys.MPV_GPU_API]),
        mpvTonemap = MpvTonemapMode.fromPreference(prefs[Keys.MPV_TONEMAP]),
        mpvScaleAlgorithm = MpvScaleAlgorithm.fromPreference(prefs[Keys.MPV_SCALE]),
        mpvMotionInterpolation = prefs[Keys.MPV_MOTION_INTERPOLATION] ?: false,
        audioOutputChannels = AudioOutputChannels.fromPreference(prefs[Keys.AUDIO_OUTPUT_CHANNELS]),
        media3AudioPassthrough = prefs[Keys.MEDIA3_AUDIO_PASSTHROUGH] ?: true,
        mpvAudioPassthrough = prefs[Keys.MPV_AUDIO_PASSTHROUGH] ?: false,
        audioOffload = prefs[Keys.AUDIO_OFFLOAD] ?: true,
        nightMode = prefs[Keys.NIGHT_MODE] ?: false,
        defaultVolumePercent = prefs[Keys.DEFAULT_VOLUME_PERCENT] ?: 80,
        audioDelayMs = prefs[Keys.AUDIO_DELAY_MS] ?: 0,
        subtitleLangBackup = SubtitleLanguageBackup.fromPreference(prefs[Keys.SUBTITLE_LANG_BACKUP]),
        showForcedSubtitles = prefs[Keys.SHOW_FORCED_SUBTITLES] ?: false,
        preferEmbeddedSubtitles = prefs[Keys.PREFER_EMBEDDED_SUBTITLES] ?: true,
        subtitleStyle = SubtitleStyleMode.fromPreference(prefs[Keys.SUBTITLE_STYLE]),
        subtitleSizePercent = prefs[Keys.SUBTITLE_SIZE_PERCENT] ?: 100,
        subtitlePosition = SubtitlePositionMode.fromPreference(prefs[Keys.SUBTITLE_POSITION]),
        assOverride = AssOverrideMode.fromPreference(prefs[Keys.ASS_OVERRIDE]),
        subtitleDelayTenths = prefs[Keys.SUBTITLE_DELAY_TENTHS] ?: 0,
        theme = UiThemeSetting.fromPreference(prefs[Keys.THEME]),
        motionEnabled = prefs[Keys.MOTION_ENABLED] ?: true,
        showItemTitles = prefs[Keys.SHOW_ITEM_TITLES] ?: true,
        homeLayout = HomeLayoutMode.fromPreference(prefs[Keys.HOME_LAYOUT]),
        screenSaverMinutes = prefs[Keys.SCREEN_SAVER_MINUTES] ?: 15,
        hideWatched = prefs[Keys.HIDE_WATCHED] ?: false,
        wifiOnlyHighDef = prefs[Keys.WIFI_ONLY_HIGH_DEF] ?: true,
        maxCacheMb = prefs[Keys.MAX_CACHE_MB] ?: 128,
        skipMode = SkipModeSetting.fromPreference(prefs[Keys.SKIP_MODE]),
        skipIntro = prefs[Keys.SKIP_INTRO] ?: true,
        skipOutro = prefs[Keys.SKIP_OUTRO] ?: true,
        skipCountdownSeconds = SkipModeSetting.validCountdownSeconds(prefs[Keys.SKIP_COUNTDOWN_SECONDS]),
        mergeContinueWatching = prefs[Keys.MERGE_CONTINUE_WATCHING] ?: true,
        rememberLibraryTab = prefs[Keys.REMEMBER_LIBRARY_TAB] ?: true,
        resumeRewindSeconds = PlaybackQoSSettings.validResumeRewindSeconds(prefs[Keys.RESUME_REWIND_SECONDS]),
        passoutProtectionMinutes = PlaybackQoSSettings.validPassoutProtectionMinutes(
            prefs[Keys.PASSOUT_PROTECTION_MINUTES],
        ),
        nextEpisodeCountdownSeconds = PlaybackQoSSettings.validNextEpisodeCountdownSeconds(
            prefs[Keys.NEXT_EPISODE_COUNTDOWN_SECONDS],
        ),
        audioLanguagePreference = AudioLanguagePreference.fromPreference(
            prefs[Keys.AUDIO_LANGUAGE_PREFERENCE],
        ),
        rememberTrackLanguage = prefs[Keys.REMEMBER_TRACK_LANGUAGE] ?: true,
        assMpvSwitchMode = AssMpvSwitchMode.fromPreference(prefs[Keys.ASS_MPV_SWITCH_MODE]),
        subtitleColor = SubtitleColorMode.fromPreference(prefs[Keys.SUBTITLE_COLOR]),
        subtitleBackgroundOpacityPercent = (prefs[Keys.SUBTITLE_BACKGROUND_OPACITY] ?: 0).coerceIn(0, 100),
        subtitleOutline = SubtitleOutlineWidth.fromPreference(prefs[Keys.SUBTITLE_OUTLINE]),
        videoBrightness = (prefs[Keys.VIDEO_BRIGHTNESS] ?: 0).coerceIn(-50, 50),
        videoContrast = (prefs[Keys.VIDEO_CONTRAST] ?: 0).coerceIn(-50, 50),
        videoSaturation = (prefs[Keys.VIDEO_SATURATION] ?: 0).coerceIn(-50, 50),
        videoGamma = (prefs[Keys.VIDEO_GAMMA] ?: 0).coerceIn(-50, 50),
    )

    /** Writes [settings] into [prefs]; used by PreferencesSettingsStore inside one edit block. */
    fun write(settings: AppSettings, prefs: androidx.datastore.preferences.core.MutablePreferences) {
        with(settings) {
            prefs[Keys.PLAYBACK_QUALITY] = playbackQuality.preferenceValue
            prefs[Keys.PREFER_DIRECT_PLAY] = preferDirectPlay
            prefs[Keys.AUTO_PLAY_NEXT] = autoPlayNext
            prefs[Keys.SUBTITLE_PREFERENCE] = subtitlePreference.preferenceValue
            prefs[Keys.KERNEL] = kernel.preferenceValue
            prefs[Keys.HW_DEC] = hwDec.preferenceValue
            prefs[Keys.BUFFER_STRATEGY] = bufferStrategy.preferenceValue
            prefs[Keys.ALLOW_NON_SECURE_DECODER] = allowNonSecureDecoder
            prefs[Keys.SEEK_STEP_SECONDS] = seekStepSeconds
            prefs[Keys.DEFAULT_SPEED] = defaultSpeed.toString()
            prefs[Keys.RESOLUTION] = resolution.preferenceValue
            prefs[Keys.REFRESH_RATE] = refreshRateMode.preferenceValue
            prefs[Keys.ASPECT] = aspect.preferenceValue
            prefs[Keys.ZOOM_PERCENT] = zoomPercent
            prefs[Keys.VIDEO_RENDER_SURFACE] = videoRenderSurface.preferenceValue
            prefs[Keys.HDR_OUTPUT] = hdrOutput.preferenceValue
            prefs[Keys.TUNNEL_ENABLED] = tunnelEnabled
            prefs[Keys.MPV_VIDEO_OUTPUT] = mpvVideoOutput.preferenceValue
            prefs[Keys.MPV_GPU_API] = mpvGpuApi.preferenceValue
            prefs[Keys.MPV_TONEMAP] = mpvTonemap.preferenceValue
            prefs[Keys.MPV_SCALE] = mpvScaleAlgorithm.preferenceValue
            prefs[Keys.MPV_MOTION_INTERPOLATION] = mpvMotionInterpolation
            prefs[Keys.AUDIO_OUTPUT_CHANNELS] = audioOutputChannels.preferenceValue
            prefs[Keys.MEDIA3_AUDIO_PASSTHROUGH] = media3AudioPassthrough
            prefs[Keys.MPV_AUDIO_PASSTHROUGH] = mpvAudioPassthrough
            prefs[Keys.AUDIO_OFFLOAD] = audioOffload
            prefs[Keys.NIGHT_MODE] = nightMode
            prefs[Keys.DEFAULT_VOLUME_PERCENT] = defaultVolumePercent
            prefs[Keys.AUDIO_DELAY_MS] = audioDelayMs
            prefs[Keys.SUBTITLE_LANG_BACKUP] = subtitleLangBackup.preferenceValue
            prefs[Keys.SHOW_FORCED_SUBTITLES] = showForcedSubtitles
            prefs[Keys.PREFER_EMBEDDED_SUBTITLES] = preferEmbeddedSubtitles
            prefs[Keys.SUBTITLE_STYLE] = subtitleStyle.preferenceValue
            prefs[Keys.SUBTITLE_SIZE_PERCENT] = subtitleSizePercent
            prefs[Keys.SUBTITLE_POSITION] = subtitlePosition.preferenceValue
            prefs[Keys.ASS_OVERRIDE] = assOverride.preferenceValue
            prefs[Keys.SUBTITLE_DELAY_TENTHS] = subtitleDelayTenths
            prefs[Keys.THEME] = theme.preferenceValue
            prefs[Keys.MOTION_ENABLED] = motionEnabled
            prefs[Keys.SHOW_ITEM_TITLES] = showItemTitles
            prefs[Keys.HOME_LAYOUT] = homeLayout.preferenceValue
            prefs[Keys.SCREEN_SAVER_MINUTES] = screenSaverMinutes
            prefs[Keys.HIDE_WATCHED] = hideWatched
            prefs[Keys.WIFI_ONLY_HIGH_DEF] = wifiOnlyHighDef
            prefs[Keys.MAX_CACHE_MB] = maxCacheMb
            prefs[Keys.SKIP_MODE] = skipMode.preferenceValue
            prefs[Keys.SKIP_INTRO] = skipIntro
            prefs[Keys.SKIP_OUTRO] = skipOutro
            prefs[Keys.SKIP_COUNTDOWN_SECONDS] = SkipModeSetting.validCountdownSeconds(skipCountdownSeconds)
            prefs[Keys.MERGE_CONTINUE_WATCHING] = mergeContinueWatching
            prefs[Keys.REMEMBER_LIBRARY_TAB] = rememberLibraryTab
            prefs[Keys.RESUME_REWIND_SECONDS] = PlaybackQoSSettings.validResumeRewindSeconds(resumeRewindSeconds)
            prefs[Keys.PASSOUT_PROTECTION_MINUTES] = PlaybackQoSSettings.validPassoutProtectionMinutes(
                passoutProtectionMinutes,
            )
            prefs[Keys.NEXT_EPISODE_COUNTDOWN_SECONDS] = PlaybackQoSSettings.validNextEpisodeCountdownSeconds(
                nextEpisodeCountdownSeconds,
            )
            prefs[Keys.AUDIO_LANGUAGE_PREFERENCE] = audioLanguagePreference.preferenceValue
            prefs[Keys.REMEMBER_TRACK_LANGUAGE] = rememberTrackLanguage
            prefs[Keys.ASS_MPV_SWITCH_MODE] = assMpvSwitchMode.preferenceValue
            prefs[Keys.SUBTITLE_COLOR] = subtitleColor.preferenceValue
            prefs[Keys.SUBTITLE_BACKGROUND_OPACITY] = subtitleBackgroundOpacityPercent.coerceIn(0, 100)
            prefs[Keys.SUBTITLE_OUTLINE] = subtitleOutline.preferenceValue
            prefs[Keys.VIDEO_BRIGHTNESS] = videoBrightness.coerceIn(-50, 50)
            prefs[Keys.VIDEO_CONTRAST] = videoContrast.coerceIn(-50, 50)
            prefs[Keys.VIDEO_SATURATION] = videoSaturation.coerceIn(-50, 50)
            prefs[Keys.VIDEO_GAMMA] = videoGamma.coerceIn(-50, 50)
        }
    }

    private object Keys {
        val PLAYBACK_QUALITY = stringPreferencesKey("playback_quality")
        val PREFER_DIRECT_PLAY = booleanPreferencesKey("prefer_direct_play")
        val AUTO_PLAY_NEXT = booleanPreferencesKey("auto_play_next")
        val SUBTITLE_PREFERENCE = stringPreferencesKey("subtitle_preference")
        val KERNEL = stringPreferencesKey("kernel")
        val HW_DEC = stringPreferencesKey("hw_dec")
        val BUFFER_STRATEGY = stringPreferencesKey("buffer_strategy")
        val ALLOW_NON_SECURE_DECODER = booleanPreferencesKey("allow_non_secure_decoder")
        val SEEK_STEP_SECONDS = intPreferencesKey("seek_step_seconds")
        val DEFAULT_SPEED = stringPreferencesKey("default_speed")
        val RESOLUTION = stringPreferencesKey("resolution")
        val REFRESH_RATE = stringPreferencesKey("refresh_rate")
        val ASPECT = stringPreferencesKey("aspect")
        val ZOOM_PERCENT = intPreferencesKey("zoom_percent")
        val VIDEO_RENDER_SURFACE = stringPreferencesKey("video_render_surface")
        val HDR_OUTPUT = stringPreferencesKey("hdr_output")
        val TUNNEL_ENABLED = booleanPreferencesKey("tunnel_enabled")
        val MPV_VIDEO_OUTPUT = stringPreferencesKey("mpv_video_output")
        val MPV_GPU_API = stringPreferencesKey("mpv_gpu_api")
        val MPV_TONEMAP = stringPreferencesKey("mpv_tonemap")
        val MPV_SCALE = stringPreferencesKey("mpv_scale")
        val MPV_MOTION_INTERPOLATION = booleanPreferencesKey("mpv_motion_interpolation")
        val AUDIO_OUTPUT_CHANNELS = stringPreferencesKey("audio_output_channels")
        val MEDIA3_AUDIO_PASSTHROUGH = booleanPreferencesKey("media3_audio_passthrough")
        val MPV_AUDIO_PASSTHROUGH = booleanPreferencesKey("mpv_audio_passthrough")
        val AUDIO_OFFLOAD = booleanPreferencesKey("audio_offload")
        val NIGHT_MODE = booleanPreferencesKey("night_mode")
        val DEFAULT_VOLUME_PERCENT = intPreferencesKey("default_volume_percent")
        val AUDIO_DELAY_MS = intPreferencesKey("audio_delay_ms")
        val SUBTITLE_LANG_BACKUP = stringPreferencesKey("subtitle_lang_backup")
        val SHOW_FORCED_SUBTITLES = booleanPreferencesKey("show_forced_subtitles")
        val PREFER_EMBEDDED_SUBTITLES = booleanPreferencesKey("prefer_embedded_subtitles")
        val SUBTITLE_STYLE = stringPreferencesKey("subtitle_style")
        val SUBTITLE_SIZE_PERCENT = intPreferencesKey("subtitle_size_percent")
        val SUBTITLE_POSITION = stringPreferencesKey("subtitle_position")
        val ASS_OVERRIDE = stringPreferencesKey("ass_override")
        val SUBTITLE_DELAY_TENTHS = intPreferencesKey("sub_delay_tenths")
        val THEME = stringPreferencesKey("theme")
        val MOTION_ENABLED = booleanPreferencesKey("motion_enabled")
        val SHOW_ITEM_TITLES = booleanPreferencesKey("show_item_titles")
        val HOME_LAYOUT = stringPreferencesKey("home_layout")
        val SCREEN_SAVER_MINUTES = intPreferencesKey("screen_saver_minutes")
        val HIDE_WATCHED = booleanPreferencesKey("hide_watched")
        val WIFI_ONLY_HIGH_DEF = booleanPreferencesKey("wifi_only_high_def")
        val MAX_CACHE_MB = intPreferencesKey("max_cache_mb")
        val SKIP_MODE = stringPreferencesKey("skip_mode")
        val SKIP_INTRO = booleanPreferencesKey("skip_intro")
        val SKIP_OUTRO = booleanPreferencesKey("skip_outro")
        val SKIP_COUNTDOWN_SECONDS = intPreferencesKey("skip_countdown_seconds")
        val MERGE_CONTINUE_WATCHING = booleanPreferencesKey("merge_continue_watching")
        val REMEMBER_LIBRARY_TAB = booleanPreferencesKey("remember_library_tab")
        val RESUME_REWIND_SECONDS = intPreferencesKey("resume_rewind_seconds")
        val PASSOUT_PROTECTION_MINUTES = intPreferencesKey("passout_protection_minutes")
        val NEXT_EPISODE_COUNTDOWN_SECONDS = intPreferencesKey("next_episode_countdown_seconds")
        val AUDIO_LANGUAGE_PREFERENCE = stringPreferencesKey("audio_language_preference")
        val REMEMBER_TRACK_LANGUAGE = booleanPreferencesKey("remember_track_language")
        val ASS_MPV_SWITCH_MODE = stringPreferencesKey("ass_mpv_switch_mode")
        val SUBTITLE_COLOR = stringPreferencesKey("subtitle_color")
        val SUBTITLE_BACKGROUND_OPACITY = intPreferencesKey("subtitle_background_opacity")
        val SUBTITLE_OUTLINE = stringPreferencesKey("subtitle_outline")
        val VIDEO_BRIGHTNESS = intPreferencesKey("video_brightness")
        val VIDEO_CONTRAST = intPreferencesKey("video_contrast")
        val VIDEO_SATURATION = intPreferencesKey("video_saturation")
        val VIDEO_GAMMA = intPreferencesKey("video_gamma")
    }
}

/** DataStore-backed settings store; defaults are applied when keys are absent. */
class PreferencesSettingsStore internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val scope: CoroutineScope,
) : SettingsStore {
    constructor(context: Context) : this(
        dataStore = context.embySettingsDataStore,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private val _settings = MutableStateFlow(AppSettings())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    /** Set once a full snapshot is published, so [snapshot] can use the memory value directly. */
    @Volatile
    private var loaded = false

    private val safeData: Flow<Preferences> = dataStore.data.catch { exception ->
        if (exception is IOException) emit(emptyPreferences()) else throw exception
    }

    init {
        scope.launch {
            safeData.collect { preferences ->
                _settings.value = SettingsPreferencesMapping.toAppSettings(preferences)
                loaded = true
            }
        }
    }

    override suspend fun snapshot(): AppSettings {
        if (loaded) return _settings.value
        val fresh = safeData.first().let(SettingsPreferencesMapping::toAppSettings)
        _settings.value = fresh
        loaded = true
        return fresh
    }

    override suspend fun setPlaybackQuality(quality: PlaybackQuality) {
        update { it.copy(playbackQuality = quality) }
    }

    override suspend fun setPreferDirectPlay(enabled: Boolean) {
        update { it.copy(preferDirectPlay = enabled) }
    }

    override suspend fun setAutoPlayNext(enabled: Boolean) {
        update { it.copy(autoPlayNext = enabled) }
    }

    override suspend fun setSubtitlePreference(preference: SubtitlePreference) {
        update { it.copy(subtitlePreference = preference) }
    }

    /** One atomic edit block: read latest, transform, write all keys, publish before returning. */
    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        val updated = dataStore.edit { prefs ->
            val current = SettingsPreferencesMapping.toAppSettings(prefs)
            SettingsPreferencesMapping.write(transform(current), prefs)
        }
        // `edit` already returns the resulting Preferences, so publish directly without a
        // second DataStore read on every toggle/slider step.
        _settings.value = SettingsPreferencesMapping.toAppSettings(updated)
        loaded = true
    }

    override suspend fun resetToDefaults() {
        dataStore.edit { it.clear() }
        _settings.value = AppSettings()
        loaded = true
        // clear() only wipes the emby_settings preferences file; session tokens, device id,
        // saved servers and search history live in other files and are never touched.
    }
}

@Module
@InstallIn(SingletonComponent::class)
object SettingsModule {
    @Provides
    @Singleton
    fun provideSettingsStore(
        @ApplicationContext context: Context,
    ): SettingsStore = PreferencesSettingsStore(context)
}
