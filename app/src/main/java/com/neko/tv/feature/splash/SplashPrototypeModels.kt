package com.neko.tv.feature.splash

import androidx.annotation.StringRes
import com.neko.tv.R
import com.neko.tv.core.auth.AuthError
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.LaunchSessionState
import com.neko.tv.core.auth.SessionRestoreState

/**
 * Pure state/focus/timing math for the launch splash prototype (`emby-splash.html`).
 *
 * The prototype's `update` state is intentionally omitted: Emby `/System/Info/Public` exposes
 * no minimum client version and the app has no online update channel, so faking that state
 * would violate the project's honesty rules.
 */
enum class SplashMode {
    BOOT,
    CONNECT,
    FIRST,
    FAIL,
    AUTH,
    READY,
}

enum class SplashAction {
    ADD_SERVER,
    RETRY,
    SWITCH_SERVER,
}

enum class SplashDirection { LEFT, RIGHT, UP, DOWN }

enum class SplashBackBehavior {
    IGNORE,
    TOAST_ALREADY_HOME,
    SWITCH_SERVER,
}

object SplashTiming {
    const val BOOT_MILLIS: Long = 1_400L
    const val READY_MILLIS: Long = 1_200L
    const val AUTH_MILLIS: Long = 1_400L
    const val PANEL_DELAY_MILLIS: Long = 900L
    const val LOGO_DELAY_MILLIS: Long = 150L
    const val LOGO_FADE_MILLIS: Long = 700L
    const val NAME_DELAY_MILLIS: Long = 120L
    const val NAME_FADE_MILLIS: Long = 500L
    const val PANEL_IN_MILLIS: Long = 340L
    const val GLOW_FADE_MILLIS: Long = 1_100L
    const val TOAST_MILLIS: Long = 1_600L
    const val SPINNER_PERIOD_MILLIS: Long = 900L
}

/** Buttons shown in one row for [mode]; auto states expose none. */
fun splashButtons(mode: SplashMode): List<SplashAction> = when (mode) {
    SplashMode.FIRST -> listOf(SplashAction.ADD_SERVER)
    SplashMode.FAIL -> listOf(SplashAction.RETRY, SplashAction.SWITCH_SERVER)
    SplashMode.BOOT,
    SplashMode.CONNECT,
    SplashMode.AUTH,
    SplashMode.READY,
    -> emptyList()
}

fun splashInitialFocus(mode: SplashMode): Int = 0

/** Left/right clamp inside the single button row; up/down never move (no other rows). */
fun moveSplashFocus(mode: SplashMode, index: Int, direction: SplashDirection): Int {
    val count = splashButtons(mode).size
    if (count == 0) return 0
    val safe = index.coerceIn(0, count - 1)
    return when (direction) {
        SplashDirection.LEFT -> (safe - 1).coerceAtLeast(0)
        SplashDirection.RIGHT -> (safe + 1).coerceAtMost(count - 1)
        SplashDirection.UP,
        SplashDirection.DOWN,
        -> safe
    }
}

fun splashActionAt(mode: SplashMode, index: Int): SplashAction? =
    splashButtons(mode).getOrNull(index)

fun splashBackBehavior(mode: SplashMode): SplashBackBehavior = when (mode) {
    SplashMode.FIRST -> SplashBackBehavior.TOAST_ALREADY_HOME
    SplashMode.FAIL -> SplashBackBehavior.SWITCH_SERVER
    SplashMode.BOOT,
    SplashMode.CONNECT,
    SplashMode.AUTH,
    SplashMode.READY,
    -> SplashBackBehavior.IGNORE
}

/** Outcome of the 1.4s boot hold, derived only from real session/restore/auth state. */
sealed interface SplashBootDecision {
    data class Show(
        val mode: SplashMode,
        val userName: String = "",
        /** Failure reason carried when boot finishes after verification already failed. */
        val error: AuthError? = null,
    ) : SplashBootDecision
    data object FinishToLogin : SplashBootDecision
}

/**
 * - Saved session verifying → CONNECT, failed → FAIL, verified → READY with the real user name,
 *   already revoked (401 cleared the session while idle) → AUTH.
 * - No saved session: no saved server at all → FIRST, otherwise hand off to the login page whose
 *   SERVER step already lists the saved servers.
 */
fun splashAfterBoot(
    launch: LaunchSessionState,
    savedServerCount: Int,
    restore: SessionRestoreState,
    auth: AuthState,
    expired: Boolean,
): SplashBootDecision = when (launch) {
    LaunchSessionState.Loading -> SplashBootDecision.Show(SplashMode.BOOT)
    LaunchSessionState.None -> if (savedServerCount == 0) {
        SplashBootDecision.Show(SplashMode.FIRST)
    } else {
        SplashBootDecision.FinishToLogin
    }
    is LaunchSessionState.Saved -> when {
        restore is SessionRestoreState.Failed -> SplashBootDecision.Show(
            SplashMode.FAIL,
            error = restore.error,
        )
        restore == SessionRestoreState.Checking -> SplashBootDecision.Show(SplashMode.CONNECT)
        auth is AuthState.Authenticated -> SplashBootDecision.Show(
            SplashMode.READY,
            auth.session.userName,
        )
        expired -> SplashBootDecision.Show(SplashMode.AUTH)
        // Restore went Idle before the token was published as Authenticated: keep waiting on
        // the connect panel until the auth state arrives (never misreport an expired login).
        else -> SplashBootDecision.Show(SplashMode.CONNECT)
    }
}

/** Short error phrase used in the fail panel subtitle (`name · url · phrase`). */
@StringRes
fun splashErrorTextRes(error: AuthError): Int = when (error) {
    AuthError.Timeout -> R.string.splash_error_timeout
    AuthError.Unreachable -> R.string.splash_error_network
    AuthError.TlsCertificate -> R.string.splash_error_tls_certificate
    AuthError.NotEmbyServer -> R.string.splash_error_not_emby
    AuthError.ServerError -> R.string.splash_error_server
    AuthError.InvalidResponse -> R.string.splash_error_invalid_response
    AuthError.InvalidCredentials,
    AuthError.InvalidServerUrl,
    AuthError.Unknown,
    -> R.string.splash_error_generic
}

/** Joins non-blank fail subtitle parts with the prototype separator. */
fun joinSplashParts(parts: List<String>): String =
    parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ")
