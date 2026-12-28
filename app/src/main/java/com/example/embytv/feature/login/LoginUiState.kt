package com.example.embytv.feature.login

import androidx.annotation.StringRes

enum class LoginStep {
    SERVER,
    CREDENTIALS,
}

data class LoginUiState(
    val step: LoginStep = LoginStep.SERVER,
    val serverUrl: String = "",
    val isConnecting: Boolean = false,
    @param:StringRes val connectErrorRes: Int? = null,
    val connectedServerUrl: String = "",
    val serverName: String = "",
    val serverVersion: String = "",
    val username: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    val isLoggingIn: Boolean = false,
    @param:StringRes val loginErrorRes: Int? = null,
)
