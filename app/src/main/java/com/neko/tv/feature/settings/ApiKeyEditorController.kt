package com.neko.tv.feature.settings

import com.neko.tv.core.mdblist.MdblistApiKeyProvider
import com.neko.tv.core.mdblist.MdblistDataSource
import com.neko.tv.core.mdblist.normalizeApiKeyDraft
import com.neko.tv.core.subtitles.SubtitleApiKeyProvider
import com.neko.tv.core.tmdb.TmdbApiKeyProvider
import com.neko.tv.core.tmdb.TmdbDataSource
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Owns the settings API-key dialog: masked local read/write, strict draft validation and
 * TMDB/MDBList cache invalidation. Never validates a key against any remote service.
 */
internal class ApiKeyEditorController(
    private val scope: CoroutineScope,
    private val tmdbKeyProvider: TmdbApiKeyProvider,
    private val mdblistKeyProvider: MdblistApiKeyProvider,
    private val subtitleKeyProvider: SubtitleApiKeyProvider,
    private val tmdbDataSource: TmdbDataSource,
    private val mdblistDataSource: MdblistDataSource,
    private val textProvider: SettingsTextProvider,
    private val state: () -> SettingsUiState,
    private val updateState: ((SettingsUiState) -> SettingsUiState) -> Unit,
    private val newToast: (String) -> SettingsToast,
) {
    private val apiKeyOpenInFlight = AtomicBoolean(false)

    fun refreshStatus() {
        scope.launch {
            val (tmdbConfigured, mdblistConfigured, subtitleConfigured) =
                readApiKeyConfiguredFlags()
            updateState {
                it.copy(
                    tmdbKeyConfigured = tmdbConfigured,
                    mdblistKeyConfigured = mdblistConfigured,
                    subtitleKeyConfigured = subtitleConfigured,
                )
            }
        }
    }

    /** Opens the masked local key editor; no network validation is performed. */
    fun openEditor(kind: ApiKeyKind) {
        if (state().dialog != null) return
        if (!apiKeyOpenInFlight.compareAndSet(false, true)) return
        scope.launch {
            try {
                val value = when (kind) {
                    ApiKeyKind.TMDB -> tmdbKeyProvider.apiKey()
                    ApiKeyKind.MDBLIST -> mdblistKeyProvider.apiKey()
                    ApiKeyKind.OPENSUBTITLES -> subtitleKeyProvider.apiKey()
                }
                updateState {
                    it.copy(
                        dialog = SettingsDialog.ApiKeyEditor(kind),
                        apiKeyEditor = ApiKeyEditorState(
                            kind = kind,
                            value = value,
                            visible = false,
                            hasStoredKey = value.trim().isNotEmpty(),
                        ),
                    )
                }
            } finally {
                apiKeyOpenInFlight.set(false)
            }
        }
    }

    fun updateDraft(value: String) {
        updateState { current ->
            val editor = current.apiKeyEditor
            if (editor == null) {
                current
            } else {
                current.copy(
                    apiKeyEditor = editor.copy(
                        value = normalizeApiKeyInput(editor.kind, value),
                        error = null,
                    ),
                )
            }
        }
    }

    fun toggleVisibility() {
        updateState { current ->
            val editor = current.apiKeyEditor
            if (editor == null) {
                current
            } else {
                current.copy(apiKeyEditor = editor.copy(visible = !editor.visible))
            }
        }
    }

    fun dismiss() {
        updateState { current ->
            if (current.dialog !is SettingsDialog.ApiKeyEditor && current.apiKeyEditor == null) {
                current
            } else {
                current.copy(dialog = null, apiKeyEditor = null)
            }
        }
    }

    /** Strict dialog validation on Save / OK: invalid drafts stay open with an inline error. */
    fun save() {
        val editor = state().apiKeyEditor ?: return
        val validation = validateApiKeyDraft(editor.kind, editor.value)
        if (validation != null) {
            updateState { current ->
                val active = current.apiKeyEditor
                if (active == null) {
                    current
                } else {
                    current.copy(apiKeyEditor = active.copy(error = validation))
                }
            }
            return
        }
        val normalized = normalizeApiKeyDraft(editor.value)
        val kind = editor.kind
        scope.launch {
            try {
                persist(kind, normalized)
                val (tmdbConfigured, mdblistConfigured, subtitleConfigured) =
                    readApiKeyConfiguredFlags()
                updateState {
                    it.copy(
                        dialog = null,
                        apiKeyEditor = null,
                        tmdbKeyConfigured = tmdbConfigured,
                        mdblistKeyConfigured = mdblistConfigured,
                        subtitleKeyConfigured = subtitleConfigured,
                        toast = newToast(textProvider.apiKeySaved()),
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                updateState { it.copy(dialog = null, apiKeyEditor = null) }
            }
        }
    }

    /** Dialog 清除 action: removes the stored key immediately and closes with a cleared toast. */
    fun clearStored() {
        val editor = state().apiKeyEditor ?: return
        val kind = editor.kind
        val displayName = apiKeyDisplayName(kind)
        scope.launch {
            try {
                persist(kind, "")
                val (tmdbConfigured, mdblistConfigured, subtitleConfigured) =
                    readApiKeyConfiguredFlags()
                updateState {
                    it.copy(
                        dialog = null,
                        apiKeyEditor = null,
                        tmdbKeyConfigured = tmdbConfigured,
                        mdblistKeyConfigured = mdblistConfigured,
                        subtitleKeyConfigured = subtitleConfigured,
                        toast = newToast(textProvider.apiKeyCleared(displayName)),
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                updateState { it.copy(dialog = null, apiKeyEditor = null) }
            }
        }
    }

    private fun apiKeyDisplayName(kind: ApiKeyKind): String = when (kind) {
        ApiKeyKind.TMDB -> "TMDB"
        ApiKeyKind.MDBLIST -> "MDBList"
        ApiKeyKind.OPENSUBTITLES -> "OpenSubtitles"
    }

    private suspend fun persist(kind: ApiKeyKind, normalized: String) {
        when (kind) {
            ApiKeyKind.TMDB -> {
                tmdbKeyProvider.setApiKey(normalized)
                tmdbDataSource.invalidateCache()
            }
            ApiKeyKind.MDBLIST -> {
                mdblistKeyProvider.setApiKey(normalized)
                mdblistDataSource.invalidateCache()
            }
            ApiKeyKind.OPENSUBTITLES -> subtitleKeyProvider.setApiKey(normalized)
        }
    }

    private suspend fun readApiKeyConfiguredFlags(): Triple<Boolean, Boolean, Boolean> = Triple(
        isKeyConfigured { tmdbKeyProvider.apiKey() },
        isKeyConfigured { mdblistKeyProvider.apiKey() },
        isKeyConfigured { subtitleKeyProvider.apiKey() },
    )

    private suspend fun isKeyConfigured(read: suspend () -> String): Boolean = try {
        read().trim().isNotEmpty()
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        false
    }
}
