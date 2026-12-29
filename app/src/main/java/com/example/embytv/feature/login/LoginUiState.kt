package com.example.embytv.feature.login

import androidx.annotation.StringRes
import com.example.embytv.core.auth.SavedServer

/** Single-page multi-step login flow; one screen, five visible states. */
enum class LoginStep {
    SERVER,
    USERS,
    MANUAL,
    PASSWORD,
    SUCCESS,
}

/** Selected public user carried from the USERS step into the PASSWORD step. */
data class LoginSelectedUser(
    val id: String,
    val name: String,
    val primaryImageTag: String? = null,
    val hasPassword: Boolean = true,
)

/** One toast message with an increasing id so identical texts can re-trigger. */
data class LoginToast(
    val id: Long,
    @param:StringRes val messageRes: Int,
    val formatArg: String? = null,
)

data class LoginUiState(
    val step: LoginStep = LoginStep.SERVER,
    /** Address field: scheme + host (+ base path), without the port when it was split out. */
    val serverAddress: String = "",
    /** Port field; digits only, default 8096. */
    val serverPort: String = "8096",
    val isConnecting: Boolean = false,
    @param:StringRes val connectErrorRes: Int? = null,
    val connectedServerUrl: String = "",
    val serverName: String = "",
    val serverVersion: String = "",
    /** Saved server rows (most recent first) collected from SavedServerStore. */
    val savedServers: List<SavedServer> = emptyList(),
    /** Normalized URL connected successfully during this UI session (green status dot). */
    val connectedThisSessionUrl: String = "",
    val publicUsers: List<PublicUserEntry> = emptyList(),
    val isLoadingUsers: Boolean = false,
    @param:StringRes val usersErrorRes: Int? = null,
    val selectedUser: LoginSelectedUser? = null,
    /** Where Back from PASSWORD goes: MANUAL when login started from manual entry. */
    val passwordReturnStep: LoginStep = LoginStep.USERS,
    val username: String = "",
    /** Single password field shared by MANUAL and PASSWORD steps; cleared when leaving. */
    val password: String = "",
    val passwordVisible: Boolean = false,
    val autoLogin: Boolean = true,
    val isLoggingIn: Boolean = false,
    @param:StringRes val loginErrorRes: Int? = null,
    val welcomeUserName: String = "",
    val toast: LoginToast? = null,
)

/** Public user row rendered as an avatar card on the USERS step. */
data class PublicUserEntry(
    val id: String,
    val name: String,
    val primaryImageTag: String? = null,
    val hasPassword: Boolean = true,
)
