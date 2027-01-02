package com.neko.tv.core.danmaku

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

interface DanmakuConfigStore {
    val config: StateFlow<DanmakuConfig>

    /** False until the persisted configuration has been read at least once. */
    val loaded: StateFlow<Boolean>

    suspend fun snapshot(): DanmakuConfig = config.value

    suspend fun update(transform: (DanmakuConfig) -> DanmakuConfig)
}

class InMemoryDanmakuConfigStore(
    initial: DanmakuConfig = DanmakuConfig(),
) : DanmakuConfigStore {
    private val _config = MutableStateFlow(initial)
    override val config: StateFlow<DanmakuConfig> = _config.asStateFlow()
    private val _loaded = MutableStateFlow(true)
    override val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    override suspend fun update(transform: (DanmakuConfig) -> DanmakuConfig) {
        _config.value = transform(_config.value)
        _loaded.value = true
    }
}

private val Context.danmakuConfigDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "emby_danmaku_config",
)

object DanmakuPreferencesMapping {
    fun toConfig(prefs: Preferences): DanmakuConfig = DanmakuConfig(
        enabled = prefs[Keys.ENABLED] ?: false,
        serverUrl = prefs[Keys.SERVER_URL].orEmpty().trim(),
        apiToken = prefs[Keys.API_TOKEN].orEmpty(),
        opacityPercent = (prefs[Keys.OPACITY_PERCENT] ?: 100).coerceIn(20, 100),
        fontSizePercent = (prefs[Keys.FONT_SIZE_PERCENT] ?: 100).coerceIn(50, 200),
        speedPercent = (prefs[Keys.SPEED_PERCENT] ?: 100).coerceIn(50, 200),
        displayArea = DanmakuDisplayArea.fromPreference(prefs[Keys.DISPLAY_AREA]),
        blockedKeywords = parseBlockedKeywords(prefs[Keys.BLOCKED_KEYWORDS]),
        densityPercent = (prefs[Keys.DENSITY_PERCENT] ?: 100).coerceIn(25, 200),
        modeFilter = DanmakuModeFilter.fromPreference(prefs[Keys.MODE_FILTER]),
        blockedColors = parseBlockedColors(prefs[Keys.BLOCKED_COLORS]),
        blockedUsers = parseBlockedUsers(prefs[Keys.BLOCKED_USERS]),
        blockedRegexes = parseBlockedRegexes(prefs[Keys.BLOCKED_REGEXES]),
        timeOffsetMs = (prefs[Keys.TIME_OFFSET_MS] ?: 0).coerceIn(-5000, 5000),
    )

    fun write(config: DanmakuConfig, prefs: androidx.datastore.preferences.core.MutablePreferences) {
        prefs[Keys.ENABLED] = config.enabled
        prefs[Keys.SERVER_URL] = config.serverUrl.trim()
        prefs[Keys.API_TOKEN] = config.apiToken
        prefs[Keys.OPACITY_PERCENT] = config.opacityPercent.coerceIn(20, 100)
        prefs[Keys.FONT_SIZE_PERCENT] = config.fontSizePercent.coerceIn(50, 200)
        prefs[Keys.SPEED_PERCENT] = config.speedPercent.coerceIn(50, 200)
        prefs[Keys.DISPLAY_AREA] = config.displayArea.preferenceValue
        prefs[Keys.BLOCKED_KEYWORDS] = config.blockedKeywords.joinToString("\n")
        prefs[Keys.DENSITY_PERCENT] = config.densityPercent.coerceIn(25, 200)
        prefs[Keys.MODE_FILTER] = config.modeFilter.preferenceValue
        prefs[Keys.BLOCKED_COLORS] = config.blockedColors.joinToString(",") { formatBlockedColor(it) }
        prefs[Keys.BLOCKED_USERS] = config.blockedUsers.joinToString("\n")
        prefs[Keys.BLOCKED_REGEXES] = config.blockedRegexes.joinToString("\n")
        prefs[Keys.TIME_OFFSET_MS] = config.timeOffsetMs.coerceIn(-5000, 5000)
    }

    fun parseBlockedKeywords(raw: String?): List<String> = raw.orEmpty()
        .lineSequence()
        .flatMap { it.split(',', '，') }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(MAX_BLOCKED_KEYWORDS)
        .toList()

    fun parseBlockedColors(raw: String?): List<Int> = raw.orEmpty()
        .lineSequence()
        .flatMap { it.split(',', '，', ' ', '\t') }
        .map { it.trim().removePrefix("#") }
        .mapNotNull { token ->
            val normalized = token.takeIf { it.length == 6 || it.length == 8 } ?: return@mapNotNull null
            val value = normalized.toLongOrNull(16) ?: return@mapNotNull null
            val argb = if (normalized.length == 6) (0xFF000000L or value) else value
            argb.toInt()
        }
        .distinct()
        .take(MAX_BLOCKED_COLORS)
        .toList()

    fun parseBlockedUsers(raw: String?): List<String> = raw.orEmpty()
        .lineSequence()
        .flatMap { it.split(',', '，') }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(MAX_BLOCKED_USERS)
        .toList()

    fun parseBlockedRegexes(raw: String?): List<String> = raw.orEmpty()
        .lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && it.length <= MAX_BLOCKED_REGEX_LENGTH }
        .distinct()
        .take(MAX_BLOCKED_REGEXES)
        .toList()

    fun formatBlockedColor(argb: Int): String =
        String.format(java.util.Locale.ROOT, "#%06X", argb and 0x00FFFFFF)

    fun formatBlockedColors(colors: List<Int>): String = colors.joinToString(", ") { formatBlockedColor(it) }

    private object Keys {
        val ENABLED = booleanPreferencesKey("danmaku_enabled")
        val SERVER_URL = stringPreferencesKey("danmaku_server_url")
        val API_TOKEN = stringPreferencesKey("danmaku_api_token")
        val OPACITY_PERCENT = intPreferencesKey("danmaku_opacity_percent")
        val FONT_SIZE_PERCENT = intPreferencesKey("danmaku_font_size_percent")
        val SPEED_PERCENT = intPreferencesKey("danmaku_speed_percent")
        val DISPLAY_AREA = stringPreferencesKey("danmaku_display_area")
        val BLOCKED_KEYWORDS = stringPreferencesKey("danmaku_blocked_keywords")
        val DENSITY_PERCENT = intPreferencesKey("danmaku_density_percent")
        val MODE_FILTER = stringPreferencesKey("danmaku_mode_filter")
        val BLOCKED_COLORS = stringPreferencesKey("danmaku_blocked_colors")
        val BLOCKED_USERS = stringPreferencesKey("danmaku_blocked_users")
        val BLOCKED_REGEXES = stringPreferencesKey("danmaku_blocked_regexes")
        val TIME_OFFSET_MS = intPreferencesKey("danmaku_time_offset_ms")
    }

    const val MAX_BLOCKED_KEYWORDS: Int = 100
    const val MAX_BLOCKED_COLORS: Int = 50
    const val MAX_BLOCKED_USERS: Int = 100
    const val MAX_BLOCKED_REGEXES: Int = 20
    const val MAX_BLOCKED_REGEX_LENGTH: Int = 100
}

@Singleton
class PreferencesDanmakuConfigStore @Inject constructor(
    @ApplicationContext context: Context,
) : DanmakuConfigStore {
    private val dataStore = context.danmakuConfigDataStore
    private val _config = MutableStateFlow(DanmakuConfig())
    override val config: StateFlow<DanmakuConfig> = _config.asStateFlow()
    private val _loaded = MutableStateFlow(false)
    override val loaded: StateFlow<Boolean> = _loaded.asStateFlow()
    private val collectScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        collectScope.launch {
            dataStore.data
                .catch { exception ->
                    if (exception is IOException) emit(emptyPreferences()) else throw exception
                }
                .collect { prefs ->
                    _config.value = DanmakuPreferencesMapping.toConfig(prefs)
                    _loaded.value = true
                }
        }
    }

    override suspend fun snapshot(): DanmakuConfig {
        val prefs = try {
            dataStore.data
                .catch { exception ->
                    if (exception is IOException) emit(emptyPreferences()) else throw exception
                }
                .first()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            emptyPreferences()
        }
        val config = DanmakuPreferencesMapping.toConfig(prefs)
        _config.value = config
        _loaded.value = true
        return config
    }

    override suspend fun update(transform: (DanmakuConfig) -> DanmakuConfig) {
        dataStore.edit { prefs ->
            val next = transform(DanmakuPreferencesMapping.toConfig(prefs))
            DanmakuPreferencesMapping.write(next, prefs)
        }
        _config.value = DanmakuPreferencesMapping.toConfig(
            dataStore.data
                .catch { exception ->
                    if (exception is IOException) emit(emptyPreferences()) else throw exception
                }
                .first(),
        )
        _loaded.value = true
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DanmakuConfigModule {
    @Binds
    @Singleton
    abstract fun bindDanmakuConfigStore(
        impl: PreferencesDanmakuConfigStore,
    ): DanmakuConfigStore
}
