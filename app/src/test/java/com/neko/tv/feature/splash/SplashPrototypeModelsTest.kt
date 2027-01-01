package com.neko.tv.feature.splash

import com.neko.tv.R
import com.neko.tv.core.auth.AuthError
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.LaunchSessionState
import com.neko.tv.core.auth.SessionRestoreState
import com.neko.tv.core.datastore.AuthSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SplashPrototypeModelsTest {

    private val session = AuthSession(
        serverUrl = "http://192.168.1.10:8096",
        serverName = "家庭服务器",
        serverId = "server-1",
        sessionId = "session-1",
        userId = "user-1",
        userName = "Alex",
        accessToken = "token",
        deviceId = "device",
    )

    @Test
    fun modes_containOnlyTheSixRealStates() {
        assertEquals(
            listOf("BOOT", "CONNECT", "FIRST", "FAIL", "AUTH", "READY"),
            SplashMode.entries.map { it.name },
        )
    }

    @Test
    fun buttons_existOnlyForFirstAndFail() {
        assertEquals(emptyList<SplashAction>(), splashButtons(SplashMode.BOOT))
        assertEquals(emptyList<SplashAction>(), splashButtons(SplashMode.CONNECT))
        assertEquals(emptyList<SplashAction>(), splashButtons(SplashMode.AUTH))
        assertEquals(emptyList<SplashAction>(), splashButtons(SplashMode.READY))
        assertEquals(listOf(SplashAction.ADD_SERVER), splashButtons(SplashMode.FIRST))
        assertEquals(
            listOf(SplashAction.RETRY, SplashAction.SWITCH_SERVER),
            splashButtons(SplashMode.FAIL),
        )
        assertEquals(SplashAction.RETRY, splashActionAt(SplashMode.FAIL, 0))
        assertEquals(SplashAction.SWITCH_SERVER, splashActionAt(SplashMode.FAIL, 1))
        assertNull(splashActionAt(SplashMode.FAIL, 2))
        assertNull(splashActionAt(SplashMode.FIRST, 1))
        assertEquals(0, splashInitialFocus(SplashMode.FAIL))
    }

    @Test
    fun focus_movesLeftRightWithinRow_andClamps() {
        assertEquals(0, moveSplashFocus(SplashMode.FAIL, 0, SplashDirection.LEFT))
        assertEquals(1, moveSplashFocus(SplashMode.FAIL, 0, SplashDirection.RIGHT))
        assertEquals(1, moveSplashFocus(SplashMode.FAIL, 1, SplashDirection.RIGHT))
        assertEquals(0, moveSplashFocus(SplashMode.FAIL, 1, SplashDirection.LEFT))
        // Single-button row never changes index.
        assertEquals(0, moveSplashFocus(SplashMode.FIRST, 0, SplashDirection.LEFT))
        assertEquals(0, moveSplashFocus(SplashMode.FIRST, 0, SplashDirection.RIGHT))
        // Up/down never move (only one row).
        assertEquals(1, moveSplashFocus(SplashMode.FAIL, 1, SplashDirection.UP))
        assertEquals(0, moveSplashFocus(SplashMode.FAIL, 0, SplashDirection.DOWN))
        // Auto states have no focusable buttons.
        assertEquals(0, moveSplashFocus(SplashMode.CONNECT, 1, SplashDirection.RIGHT))
    }

    @Test
    fun backBehavior_matchesPrototype() {
        assertEquals(SplashBackBehavior.TOAST_ALREADY_HOME, splashBackBehavior(SplashMode.FIRST))
        assertEquals(SplashBackBehavior.SWITCH_SERVER, splashBackBehavior(SplashMode.FAIL))
        assertEquals(SplashBackBehavior.IGNORE, splashBackBehavior(SplashMode.BOOT))
        assertEquals(SplashBackBehavior.IGNORE, splashBackBehavior(SplashMode.CONNECT))
        assertEquals(SplashBackBehavior.IGNORE, splashBackBehavior(SplashMode.AUTH))
        assertEquals(SplashBackBehavior.IGNORE, splashBackBehavior(SplashMode.READY))
    }

    @Test
    fun afterBoot_loadingStaysBoot() {
        assertEquals(
            SplashBootDecision.Show(SplashMode.BOOT),
            splashAfterBoot(
                LaunchSessionState.Loading,
                savedServerCount = 0,
                restore = SessionRestoreState.Checking,
                auth = AuthState.Unauthenticated,
                expired = false,
            ),
        )
    }

    @Test
    fun afterBoot_noSession_dependsOnSavedServers() {
        assertEquals(
            SplashBootDecision.Show(SplashMode.FIRST),
            splashAfterBoot(
                LaunchSessionState.None,
                savedServerCount = 0,
                restore = SessionRestoreState.Idle,
                auth = AuthState.Unauthenticated,
                expired = false,
            ),
        )
        assertEquals(
            SplashBootDecision.FinishToLogin,
            splashAfterBoot(
                LaunchSessionState.None,
                savedServerCount = 2,
                restore = SessionRestoreState.Idle,
                auth = AuthState.Unauthenticated,
                expired = false,
            ),
        )
    }

    @Test
    fun afterBoot_savedSession_mapsRestoreAndAuthStates() {
        val saved = LaunchSessionState.Saved(session)
        assertEquals(
            SplashBootDecision.Show(SplashMode.CONNECT),
            splashAfterBoot(
                saved,
                1,
                SessionRestoreState.Checking,
                AuthState.Unauthenticated,
                expired = false,
            ),
        )
        assertEquals(
            SplashBootDecision.Show(SplashMode.FAIL, error = AuthError.Timeout),
            splashAfterBoot(
                saved,
                1,
                SessionRestoreState.Failed(AuthError.Timeout),
                AuthState.Unauthenticated,
                expired = false,
            ),
        )
        assertEquals(
            SplashBootDecision.Show(SplashMode.READY, "Alex"),
            splashAfterBoot(
                saved,
                1,
                SessionRestoreState.Idle,
                AuthState.Authenticated(session),
                expired = false,
            ),
        )
        // 401 cleared the session before boot finished → login expired.
        assertEquals(
            SplashBootDecision.Show(SplashMode.AUTH),
            splashAfterBoot(
                saved,
                1,
                SessionRestoreState.Idle,
                AuthState.Unauthenticated,
                expired = true,
            ),
        )
        // Restore went Idle before Authenticated was published: never misreport as expired.
        assertEquals(
            SplashBootDecision.Show(SplashMode.CONNECT),
            splashAfterBoot(
                saved,
                1,
                SessionRestoreState.Idle,
                AuthState.Unauthenticated,
                expired = false,
            ),
        )
    }

    @Test
    fun errorText_mapsToShortHonestPhrases() {
        assertEquals(R.string.splash_error_timeout, splashErrorTextRes(AuthError.Timeout))
        assertEquals(R.string.splash_error_network, splashErrorTextRes(AuthError.Unreachable))
        assertEquals(R.string.splash_error_not_emby, splashErrorTextRes(AuthError.NotEmbyServer))
        assertEquals(R.string.splash_error_server, splashErrorTextRes(AuthError.ServerError))
        assertEquals(
            R.string.splash_error_invalid_response,
            splashErrorTextRes(AuthError.InvalidResponse),
        )
        assertEquals(R.string.splash_error_generic, splashErrorTextRes(AuthError.Unknown))
        assertEquals(R.string.splash_error_generic, splashErrorTextRes(AuthError.InvalidCredentials))
        assertEquals(R.string.splash_error_generic, splashErrorTextRes(AuthError.InvalidServerUrl))
    }

    @Test
    fun failSubtitle_dropsBlankParts() {
        assertEquals(
            "家庭服务器 · http://192.168.1.10:8096 · 连接超时",
            joinSplashParts(listOf("家庭服务器", "http://192.168.1.10:8096", "连接超时")),
        )
        assertEquals(
            "http://192.168.1.10:8096 · 连接超时",
            joinSplashParts(listOf("  ", "http://192.168.1.10:8096", "连接超时")),
        )
        assertEquals("连接超时", joinSplashParts(listOf("", "", "连接超时")))
        assertEquals("", joinSplashParts(listOf(" ", "")))
    }
}
