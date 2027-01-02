package com.neko.tv.feature.settings

import com.neko.tv.core.danmaku.DanmakuConfigStore
import com.neko.tv.core.danmaku.DanmakuDisplayArea
import com.neko.tv.core.danmaku.DanmakuModeFilter
import com.neko.tv.core.danmaku.DanmakuPreferencesMapping
import com.neko.tv.core.danmaku.DanmakuRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Owns the danmaku configuration rows and the server/token editor dialog. All writes go to the
 * independent `emby_danmaku_config` store; clearing the comment cache is awaited before a new
 * endpoint is published.
 */
internal class DanmakuConfigController(
    private val scope: CoroutineScope,
    private val danmakuConfigStore: DanmakuConfigStore,
    private val danmakuRepository: DanmakuRepository,
    private val textProvider: SettingsTextProvider,
    private val state: () -> SettingsUiState,
    private val updateState: ((SettingsUiState) -> SettingsUiState) -> Unit,
    private val newToast: (String) -> SettingsToast,
) {
    fun collectConfig() {
        scope.launch {
            danmakuConfigStore.config.collect { config ->
                updateState { it.copy(danmakuConfig = config) }
            }
        }
    }

    fun setEnabled(enabled: Boolean) {
        scope.launch { danmakuConfigStore.update { it.copy(enabled = enabled) } }
    }

    fun applyOption(key: String, value: String) {
        scope.launch {
            danmakuConfigStore.update { config ->
                when (key) {
                    "danmaku/area" -> config.copy(
                        displayArea = DanmakuDisplayArea.fromPreference(value),
                    )
                    "danmaku/opacity" -> config.copy(
                        opacityPercent = value.toIntOrNull()?.coerceIn(20, 100) ?: config.opacityPercent,
                    )
                    "danmaku/font_size" -> config.copy(
                        fontSizePercent = value.toIntOrNull()?.coerceIn(50, 200) ?: config.fontSizePercent,
                    )
                    "danmaku/speed" -> config.copy(
                        speedPercent = value.toIntOrNull()?.coerceIn(50, 200) ?: config.speedPercent,
                    )
                    "danmaku/density" -> config.copy(
                        densityPercent = value.toIntOrNull()?.coerceIn(25, 200) ?: config.densityPercent,
                    )
                    "danmaku/mode" -> config.copy(
                        modeFilter = DanmakuModeFilter.fromPreference(value),
                    )
                    "danmaku/offset" -> config.copy(
                        timeOffsetMs = value.toIntOrNull()?.coerceIn(-5000, 5000) ?: config.timeOffsetMs,
                    )
                    else -> config
                }
            }
        }
    }

    fun openEditor() {
        val config = danmakuConfigStore.config.value
        updateState {
            it.copy(
                dialog = SettingsDialog.DanmakuEditor,
                danmakuEditor = DanmakuEditorState(
                    serverUrl = config.serverUrl,
                    apiToken = config.apiToken,
                    blockedKeywords = config.blockedKeywords.joinToString(", "),
                    blockedColors = DanmakuPreferencesMapping.formatBlockedColors(
                        config.blockedColors,
                    ),
                    blockedUsers = config.blockedUsers.joinToString("\n"),
                    blockedRegexes = config.blockedRegexes.joinToString("\n"),
                ),
            )
        }
    }

    fun dismissEditor() {
        if (state().dialog != SettingsDialog.DanmakuEditor) return
        updateState { it.copy(dialog = null, danmakuEditor = null) }
    }

    fun updateUrl(value: String) = updateEditor {
        it.copy(serverUrl = value.take(300), error = null)
    }

    fun updateToken(value: String) = updateEditor {
        it.copy(apiToken = value.take(300), error = null)
    }

    fun updateBlockedKeywords(value: String) = updateEditor {
        it.copy(blockedKeywords = value.take(1200), error = null)
    }

    fun updateBlockedColors(value: String) = updateEditor {
        it.copy(blockedColors = value.take(600), error = null)
    }

    fun updateBlockedUsers(value: String) = updateEditor {
        it.copy(blockedUsers = value.take(1200), error = null)
    }

    fun updateBlockedRegexes(value: String) = updateEditor {
        it.copy(blockedRegexes = value.take(2400), error = null)
    }

    fun toggleTokenVisibility() = updateEditor {
        it.copy(tokenVisible = !it.tokenVisible)
    }

    fun saveEditor() {
        val editor = state().danmakuEditor ?: return
        val url = editor.serverUrl.trim().trimEnd('/')
        val valid = url.isEmpty() || runCatching {
            val parsed = url.toHttpUrlOrNull()
            parsed != null && (parsed.scheme == "http" || parsed.scheme == "https")
        }.getOrDefault(false)
        if (!valid) {
            updateEditor { it.copy(error = DanmakuEditorError.INVALID_URL) }
            return
        }
        val blocked = DanmakuPreferencesMapping.parseBlockedKeywords(editor.blockedKeywords)
        val blockedColors = DanmakuPreferencesMapping.parseBlockedColors(editor.blockedColors)
        val blockedUsers = DanmakuPreferencesMapping.parseBlockedUsers(editor.blockedUsers)
        val blockedRegexes = DanmakuPreferencesMapping.parseBlockedRegexes(editor.blockedRegexes)
        val previousUrl = state().danmakuConfig.serverUrl
        val previousToken = state().danmakuConfig.apiToken
        val token = editor.apiToken.trim()
        val endpointChanged = previousUrl != url || previousToken != token
        scope.launch {
            if (endpointChanged) {
                try {
                    danmakuRepository.clearCache()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Throwable) {
                    // Cache cleanup failure must not block saving the new configuration.
                }
            }
            danmakuConfigStore.update {
                it.copy(
                    serverUrl = url,
                    apiToken = token,
                    blockedKeywords = blocked,
                    blockedColors = blockedColors,
                    blockedUsers = blockedUsers,
                    blockedRegexes = blockedRegexes,
                )
            }
            updateState {
                it.copy(
                    dialog = null,
                    danmakuEditor = null,
                    toast = newToast(textProvider.danmakuSaved()),
                )
            }
        }
    }

    private fun updateEditor(transform: (DanmakuEditorState) -> DanmakuEditorState) {
        updateState { current ->
            val editor = current.danmakuEditor
            if (editor == null) {
                current
            } else {
                current.copy(danmakuEditor = transform(editor))
            }
        }
    }
}
