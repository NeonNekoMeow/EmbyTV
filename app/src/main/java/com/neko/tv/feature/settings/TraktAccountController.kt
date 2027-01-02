package com.neko.tv.feature.settings

import com.neko.tv.core.common.WallClock
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.trakt.TraktDataSource
import com.neko.tv.core.trakt.TraktDeviceCode
import com.neko.tv.core.trakt.TraktDeviceCodeResult
import com.neko.tv.core.trakt.TraktTokenPollResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Owns the Trakt account dialog: device-code authorization and interval-paced token polling,
 * best-effort disconnect, scrobble toggle and lazy account metadata loading. Tokens never enter
 * UI state and no Trakt HTTP is issued until the user opens the dialog.
 */
internal class TraktAccountController(
    private val scope: CoroutineScope,
    private val traktDataSource: TraktDataSource,
    private val wallClock: WallClock,
    private val textProvider: SettingsTextProvider,
    private val state: () -> SettingsUiState,
    private val updateState: ((SettingsUiState) -> SettingsUiState) -> Unit,
    private val newToast: (String) -> SettingsToast,
) {
    private var traktAuthJob: Job? = null
    private var traktAccountJob: Job? = null

    /** Pure local Trakt status read + toggle observation; zero Trakt HTTP until user connects. */
    fun observeState() {
        scope.launch {
            val configured = isConfigured()
            val connected = try {
                traktDataSource.isConnected()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                false
            }
            updateState { it.copy(traktConfigured = configured, traktConnected = connected) }
        }
        scope.launch {
            traktDataSource.scrobbleEnabled.collect { enabled ->
                updateState { it.copy(traktScrobbleEnabled = enabled) }
            }
        }
    }

    /** Opens the Trakt account dialog; starts device-code authorization when not connected. */
    fun openDialog() {
        if (state().dialog != null) return
        val configured = isConfigured()
        updateState {
            it.copy(
                traktConfigured = configured,
                dialog = SettingsDialog.TraktAuth,
                traktAuth = TraktAuthUiState(
                    error = if (!configured) TraktAuthError.NOT_CONFIGURED else null,
                ),
            )
        }
        if (configured && !state().traktConnected) {
            startDeviceAuth()
        } else if (configured && state().traktConnected) {
            loadAccount()
        }
    }

    /** Cancel polling and close the Trakt dialog (BACK / outside tap / 取消). */
    fun dismissDialog() {
        traktAuthJob?.cancel()
        traktAuthJob = null
        updateState { current ->
            if (current.dialog != SettingsDialog.TraktAuth && current.traktAuth == null) {
                current
            } else {
                current.copy(dialog = null, traktAuth = null)
            }
        }
    }

    /** Requests a fresh device code (re)starting the interval-paced token poll. */
    fun startDeviceAuth() {
        traktAuthJob?.cancel()
        traktAuthJob = null
        if (!isConfigured()) {
            updateState { current ->
                if (current.dialog != SettingsDialog.TraktAuth) {
                    current
                } else {
                    current.copy(
                        traktConfigured = false,
                        traktAuth = TraktAuthUiState(error = TraktAuthError.NOT_CONFIGURED),
                    )
                }
            }
            return
        }
        updateState { current ->
            if (current.dialog != SettingsDialog.TraktAuth) {
                current
            } else {
                current.copy(traktAuth = TraktAuthUiState(loading = true))
            }
        }
        traktAuthJob = scope.launch {
            val result = try {
                traktDataSource.requestDeviceCode()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                TraktDeviceCodeResult.NetworkError
            }
            if (state().dialog != SettingsDialog.TraktAuth) return@launch
            when (result) {
                TraktDeviceCodeResult.NotConfigured ->
                    updateAuthError(TraktAuthError.NOT_CONFIGURED)
                TraktDeviceCodeResult.NetworkError ->
                    updateAuthError(TraktAuthError.NETWORK)
                is TraktDeviceCodeResult.Success -> {
                    val code = result.code
                    val expiresAt = wallClock.nowMillis() + code.expiresInSeconds * 1_000L
                    updateState { current ->
                        if (current.dialog != SettingsDialog.TraktAuth) {
                            current
                        } else {
                            current.copy(
                                traktAuth = TraktAuthUiState(
                                    loading = false,
                                    userCode = code.userCode,
                                    verificationUrl = code.verificationUrl,
                                    expiresAtEpochMs = expiresAt,
                                ),
                            )
                        }
                    }
                    pollDeviceToken(code, expiresAt)
                }
            }
        }
    }

    /** Best-effort token revoke, then local clear; the UI is never blocked on network. */
    fun disconnect() {
        if (state().traktAuth?.disconnectInProgress == true) return
        updateState { current ->
            current.copy(
                traktAuth = (current.traktAuth ?: TraktAuthUiState()).copy(
                    disconnectInProgress = true,
                ),
            )
        }
        scope.launch {
            try {
                traktDataSource.disconnect(revoke = true)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                DiagnosticLog.w(TAG, "Trakt disconnect failed: ${error.javaClass.simpleName}")
            } finally {
                traktAuthJob?.cancel()
                traktAuthJob = null
                traktAccountJob?.cancel()
                traktAccountJob = null
                updateState { current ->
                    current.copy(
                        traktConnected = false,
                        dialog = if (current.dialog == SettingsDialog.TraktAuth) null else current.dialog,
                        traktAuth = null,
                        traktUsername = "",
                        traktAvatarUrl = null,
                        toast = newToast(textProvider.traktDisconnected()),
                    )
                }
            }
        }
    }

    /** Local-only toggle; persisted in the separate Trakt DataStore (zero network). */
    fun setScrobbleEnabled(enabled: Boolean) {
        if (!state().traktConnected) return
        scope.launch {
            try {
                traktDataSource.setScrobbleEnabled(enabled)
                updateState { it.copy(traktScrobbleEnabled = enabled) }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                // Keep the previous value when persistence fails.
            }
        }
    }

    private fun isConfigured(): Boolean = try {
        traktDataSource.credentials().isConfigured
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        false
    }

    /** Loads the connected Trakt username/avatar after the user opens the Trakt dialog. */
    private fun loadAccount() {
        if (traktAccountJob?.isActive == true) return
        traktAccountJob = scope.launch {
            val account = try {
                traktDataSource.fetchAccount()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
            if (account != null) {
                updateState {
                    it.copy(
                        traktUsername = account.username,
                        traktAvatarUrl = account.avatarUrl,
                    )
                }
            }
        }
    }

    private suspend fun pollDeviceToken(code: TraktDeviceCode, expiresAtEpochMs: Long) {
        while (currentCoroutineContext().isActive) {
            delay(code.intervalSeconds * 1_000L)
            if (wallClock.nowMillis() >= expiresAtEpochMs) {
                updateAuthError(TraktAuthError.EXPIRED)
                return
            }
            if (state().dialog != SettingsDialog.TraktAuth) return
            val result = try {
                traktDataSource.pollDeviceToken(code.deviceCode)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                TraktTokenPollResult.NetworkError
            }
            when (result) {
                is TraktTokenPollResult.Success -> {
                    DiagnosticLog.i(TAG, "Trakt connected")
                    updateState {
                        it.copy(
                            traktConnected = true,
                            traktAuth = TraktAuthUiState(),
                            toast = newToast(textProvider.traktConnected()),
                        )
                    }
                    loadAccount()
                    return
                }
                TraktTokenPollResult.Pending -> Unit
                TraktTokenPollResult.SlowDown -> delay(code.intervalSeconds * 1_000L)
                TraktTokenPollResult.Expired -> {
                    updateAuthError(TraktAuthError.EXPIRED)
                    return
                }
                TraktTokenPollResult.Denied -> {
                    updateAuthError(TraktAuthError.DENIED)
                    return
                }
                TraktTokenPollResult.Invalid, TraktTokenPollResult.NotConfigured -> {
                    updateAuthError(TraktAuthError.INVALID)
                    return
                }
                TraktTokenPollResult.NetworkError -> {
                    updateAuthError(TraktAuthError.NETWORK)
                    return
                }
            }
        }
    }

    private fun updateAuthError(error: TraktAuthError) {
        updateState { current ->
            if (current.dialog != SettingsDialog.TraktAuth) {
                current
            } else {
                current.copy(
                    traktAuth = (current.traktAuth ?: TraktAuthUiState()).copy(
                        loading = false,
                        error = error,
                    ),
                )
            }
        }
    }

    private companion object {
        const val TAG: String = "Settings"
    }
}
