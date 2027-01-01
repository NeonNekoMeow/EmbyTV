package com.neko.tv.feature.splash

import com.neko.tv.R
import com.neko.tv.core.auth.AuthError
import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.AutoLoginPreference
import com.neko.tv.core.auth.LaunchSessionState
import com.neko.tv.core.auth.LaunchTimeouts
import com.neko.tv.core.auth.SavedServer
import com.neko.tv.core.auth.SavedServerStore
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.UserDto
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.testutil.FakeEmbyApi
import com.neko.tv.testutil.FakeSessionPersistence
import com.neko.tv.testutil.MainDispatcherRule
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

/**
 * Deterministic JVM tests for the launch splash coordinator.
 *
 * Main/ViewModel holds advance on virtual time; session verification uses the in-memory
 * [FakeEmbyApi] (gates via CompletableDeferred) instead of MockWebServer header delays.
 * SessionManager timeouts still use its real LaunchTimeouts (short 200ms) because it owns an IO
 * scope; the abandoned-response check completes the deferred gate instead of sleeping 900ms.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SplashViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private lateinit var api: FakeEmbyApi
    private lateinit var store: FakeSessionPersistence
    private lateinit var savedStore: FakeSavedServerStore
    private lateinit var manager: SessionManager
    private val verificationRequests = AtomicInteger(0)

    @Before
    fun setUp() {
        api = FakeEmbyApi()
        store = FakeSessionPersistence(deviceId = DEVICE_ID)
        savedStore = FakeSavedServerStore()
        api.onUserInfo = { userId ->
            verificationRequests.incrementAndGet()
            UserDto(id = userId, name = "Alice")
        }
    }

    private fun savedSession() = AuthSession(
        serverUrl = SERVER_URL,
        serverName = "Living Room",
        serverId = "server-1",
        sessionId = "session-1",
        userId = USER_ID,
        userName = "Alice",
        accessToken = "saved-token",
        deviceId = DEVICE_ID,
    )

    private fun buildManager(timeouts: LaunchTimeouts = LaunchTimeouts()): SessionManager {
        val cache = TtlCache<String, Any>()
        val limiter = NetworkRequestLimiter()
        val repository = AuthRepository(api = api, cache = cache, limiter = limiter)
        return SessionManager(
            repository = repository,
            sessionStore = store,
            cache = cache,
            savedServerStore = savedStore,
            launchTimeouts = timeouts,
        )
    }

    private fun launch(
        session: AuthSession? = null,
        savedServers: List<SavedServer> = emptyList(),
        timeouts: LaunchTimeouts = LaunchTimeouts(),
        bootHoldMillis: Long = 0L,
        readyHoldMillis: Long = 0L,
        authHoldMillis: Long = 0L,
        toastMillis: Long = 80L,
    ): SplashViewModel {
        store.session = session
        savedStore.servers.value = savedServers
        manager = buildManager(timeouts)
        manager.start()
        return SplashViewModel(manager, savedStore).apply {
            this.bootHoldMillis = bootHoldMillis
            this.readyHoldMillis = readyHoldMillis
            this.authHoldMillis = authHoldMillis
            this.toastMillis = toastMillis
            start()
        }
    }

    private fun httpError(code: Int): HttpException =
        HttpException(Response.error<Any>(code, "{}".toResponseBody("application/json".toMediaType())))

    private fun startTest(block: suspend TestScope.() -> Unit) = runTest(mainRule.testDispatcher) {
        block()
    }

    private suspend fun TestScope.awaitState(
        vm: SplashViewModel,
        label: String = "state",
        timeoutMs: Long = 4_000L,
        predicate: (SplashUiState) -> Boolean,
    ): SplashUiState {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (true) {
            runCurrent()
            val last = vm.uiState.value
            if (predicate(last)) return last
            if (System.nanoTime() > deadline) {
                throw AssertionError(
                    "Timed out waiting for splash state ($label); last=$last requests=${verificationRequests.get()}",
                )
            }
            withContext(Dispatchers.Default) { delay(2L) }
        }
    }

    @Test
    fun coldStart_validSession_showsConnectThenReady_andFinishesWithOneVerification() = startTest {
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        api.onUserInfo = { userId ->
            verificationRequests.incrementAndGet()
            started.complete(Unit)
            gate.await()
            UserDto(id = userId, name = "Alice")
        }
        val vm = launch(session = savedSession())
        awaitState(vm, "connect") { it.mode == SplashMode.CONNECT }
        assertEquals("Living Room", vm.uiState.value.serverName)
        assertEquals(SERVER_URL, vm.uiState.value.serverUrl)
        assertFalse(vm.uiState.value.launchFinished)
        assertTrue(started.isCompleted)

        gate.complete(Unit)
        awaitState(vm, "ready") { it.launchFinished }
        assertEquals(SplashMode.READY, vm.uiState.value.mode)
        assertEquals("Alice", vm.uiState.value.userName)
        assertEquals(1, verificationRequests.get())
        assertTrue(manager.authState.value is AuthState.Authenticated)
    }

    @Test
    fun coldStart_verificationFinishesDuringBoot_skipsConnect() = startTest {
        val modes = mutableListOf<SplashMode>()
        val verified = CompletableDeferred<Unit>()
        api.onUserInfo = { userId ->
            verificationRequests.incrementAndGet()
            UserDto(id = userId, name = "Alice").also { verified.complete(Unit) }
        }
        val vm = launch(session = savedSession(), bootHoldMillis = 120L)
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(mainRule.scheduler)) {
            vm.uiState.collect { state ->
                if (modes.lastOrNull() != state.mode) modes += state.mode
            }
        }
        awaitState(vm, "boot pending") { it.mode == SplashMode.BOOT }
        withContext(Dispatchers.Default) {
            kotlinx.coroutines.withTimeout(3_000L) { verified.await() }
        }
        val deadline = System.nanoTime() + 2_000_000_000L
        while (manager.authState.value !is AuthState.Authenticated && System.nanoTime() < deadline) {
            runCurrent()
            withContext(Dispatchers.Default) { delay(2L) }
        }
        runCurrent()
        advanceTimeBy(120L)
        awaitState(vm, "ready") { it.launchFinished }
        collector.cancel()
        assertEquals(SplashMode.READY, vm.uiState.value.mode)
        assertFalse(
            "connect must be skipped when verification finished during boot",
            modes.contains(SplashMode.CONNECT),
        )
        assertEquals(1, verificationRequests.get())
    }

    @Test
    fun coldStart_verificationFailure_showsFail_noAutoRetry_andRetryRecovers() = startTest {
        var calls = 0
        api.onUserInfo = { userId ->
            verificationRequests.incrementAndGet()
            calls++
            if (calls == 1) throw httpError(500)
            UserDto(id = userId, name = "Alice")
        }
        val vm = launch(session = savedSession())
        awaitState(vm, "fail") { it.mode == SplashMode.FAIL }
        assertEquals(AuthError.ServerError, vm.uiState.value.error)
        assertFalse(vm.uiState.value.launchFinished)
        advanceTimeBy(200L)
        runCurrent()
        assertEquals(1, verificationRequests.get())

        vm.onConfirm() // primary button: 重试
        awaitState(vm, "ready after retry") { it.launchFinished }
        assertEquals(SplashMode.READY, vm.uiState.value.mode)
        assertEquals(2, verificationRequests.get())
        assertTrue(manager.authState.value is AuthState.Authenticated)
    }

    @Test
    fun coldStart_failureDuringBoot_keepsErrorWhenFailIsShown() = startTest {
        // Verification fails while the boot hold is still running: the boot decision itself
        // reports FAIL and must carry the real error instead of an empty fail panel.
        api.onUserInfo = {
            verificationRequests.incrementAndGet()
            throw httpError(500)
        }
        val vm = launch(session = savedSession(), bootHoldMillis = 300L)
        val deadline = System.nanoTime() + 3_000_000_000L
        while ((manager.restoreState.value !is com.neko.tv.core.auth.SessionRestoreState.Failed) &&
            System.nanoTime() < deadline
        ) {
            runCurrent()
            withContext(Dispatchers.Default) { delay(2L) }
        }
        runCurrent()
        assertEquals(SplashMode.BOOT, vm.uiState.value.mode)
        advanceTimeBy(300L)
        runCurrent()
        assertEquals(SplashMode.FAIL, vm.uiState.value.mode)
        assertEquals(AuthError.ServerError, vm.uiState.value.error)
        assertFalse(vm.uiState.value.launchFinished)
        assertEquals(1, verificationRequests.get())
    }

    @Test
    fun coldStart_401_showsAuth_andAutoFinishesToLogin() = startTest {
        api.onUserInfo = {
            verificationRequests.incrementAndGet()
            throw httpError(401)
        }
        val vm = launch(session = savedSession())
        awaitState(vm, "auth finished") { it.launchFinished }
        assertEquals(SplashMode.AUTH, vm.uiState.value.mode)
        assertEquals(1, verificationRequests.get())
        assertNull(store.session)
        // The launch still remembers which saved session started this launch.
        val launchSession = manager.launchSession.value
        assertTrue(launchSession is LaunchSessionState.Saved)
        assertEquals(savedSession().userName, (launchSession as LaunchSessionState.Saved).session.userName)
    }

    @Test
    fun coldStart_noSession_noSavedServers_showsFirst_andAddServerFinishes() = startTest {
        val vm = launch(session = null, savedServers = emptyList())
        awaitState(vm, "first") { it.mode == SplashMode.FIRST }
        assertFalse(vm.uiState.value.launchFinished)
        assertEquals(0, verificationRequests.get())
        vm.onConfirm()
        runCurrent()
        assertTrue(vm.uiState.value.launchFinished)
    }

    @Test
    fun coldStart_noSession_withSavedServers_handsOffToLoginWithoutFirst() = startTest {
        val saved = SavedServer("http://192.168.1.10:8096", "家庭服务器", 1_000L)
        val vm = launch(session = null, savedServers = listOf(saved))
        awaitState(vm, "finished") { it.launchFinished }
        assertEquals(SplashMode.BOOT, vm.uiState.value.mode)
        assertEquals(0, verificationRequests.get())
    }

    @Test
    fun coldStart_timeout_becomesFailTimeout_withoutLateOverwrite() = startTest {
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        api.onUserInfo = { userId ->
            verificationRequests.incrementAndGet()
            started.complete(Unit)
            gate.await()
            UserDto(id = userId, name = "Alice")
        }
        val vm = launch(
            session = savedSession(),
            timeouts = LaunchTimeouts(connectMillis = 200L, overallMillis = 3_000L),
        )
        awaitState(vm, "timeout fail") { it.mode == SplashMode.FAIL }
        assertEquals(AuthError.Timeout, vm.uiState.value.error)
        assertFalse(vm.uiState.value.launchFinished)
        assertTrue(started.isCompleted)

        // The abandoned delayed response must never flip the fail panel to ready later.
        gate.complete(Unit)
        val deadline = System.nanoTime() + 200_000_000L
        while (System.nanoTime() < deadline) {
            runCurrent()
            withContext(Dispatchers.Default) { delay(5L) }
        }
        runCurrent()
        assertEquals(SplashMode.FAIL, vm.uiState.value.mode)
        assertEquals(AuthError.Timeout, vm.uiState.value.error)
        assertFalse(vm.uiState.value.launchFinished)
        assertEquals(1, verificationRequests.get())
    }

    @Test
    fun retryFromFail_showsRetryingToast_andRecovers() = startTest {
        var calls = 0
        api.onUserInfo = { userId ->
            verificationRequests.incrementAndGet()
            calls++
            if (calls == 1) throw httpError(500)
            UserDto(id = userId, name = "Alice")
        }
        val vm = launch(session = savedSession())
        awaitState(vm, "fail") { it.mode == SplashMode.FAIL }
        assertEquals(AuthError.ServerError, vm.uiState.value.error)
        vm.onConfirm() // 重试
        assertEquals(R.string.splash_toast_retrying, vm.uiState.value.toast?.messageRes)
        awaitState(vm, "ready") { it.launchFinished }
        assertEquals(SplashMode.READY, vm.uiState.value.mode)
        assertEquals(2, verificationRequests.get())
    }

    @Test
    fun failFocus_switchesWithDpad_andSwitchServerFinishesToLogin() = startTest {
        api.onUserInfo = {
            verificationRequests.incrementAndGet()
            throw httpError(500)
        }
        val vm = launch(session = savedSession())
        awaitState(vm, "fail") { it.mode == SplashMode.FAIL }
        assertEquals(0, vm.uiState.value.focusedIndex)

        vm.onMoveFocus(SplashDirection.LEFT)
        assertEquals(0, vm.uiState.value.focusedIndex)
        vm.onMoveFocus(SplashDirection.RIGHT)
        assertEquals(1, vm.uiState.value.focusedIndex)
        vm.onMoveFocus(SplashDirection.RIGHT)
        assertEquals(1, vm.uiState.value.focusedIndex)
        vm.onMoveFocus(SplashDirection.DOWN)
        assertEquals(1, vm.uiState.value.focusedIndex)

        vm.onConfirm() // secondary button: 切换服务器
        runCurrent()
        assertTrue(vm.uiState.value.launchFinished)
        // The saved token is kept until the user actually signs in to another server.
        assertEquals(savedSession(), store.session)
        assertEquals(1, verificationRequests.get())
    }

    @Test
    fun backOnFirst_showsToast_andDoesNotFinish() = startTest {
        val vm = launch(session = null, savedServers = emptyList())
        awaitState(vm, "first") { it.mode == SplashMode.FIRST }
        vm.onBack()
        runCurrent()
        assertFalse(vm.uiState.value.launchFinished)
        assertEquals(R.string.splash_toast_already_home, vm.uiState.value.toast?.messageRes)
        assertEquals(SplashMode.FIRST, vm.uiState.value.mode)
    }

    @Test
    fun autoStates_ignoreFocusAndBack() = startTest {
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        api.onUserInfo = { userId ->
            verificationRequests.incrementAndGet()
            started.complete(Unit)
            gate.await()
            UserDto(id = userId, name = "Alice")
        }
        val vm = launch(session = savedSession())
        awaitState(vm, "connect") { it.mode == SplashMode.CONNECT }
        vm.onBack()
        vm.onConfirm()
        vm.onMoveFocus(SplashDirection.RIGHT)
        runCurrent()
        assertFalse(vm.uiState.value.launchFinished)
        assertEquals(0, vm.uiState.value.focusedIndex)
        assertNull(vm.uiState.value.toast)

        gate.complete(Unit)
        awaitState(vm, "ready") { it.launchFinished }
        assertEquals(SplashMode.READY, vm.uiState.value.mode)
        vm.onBack()
        runCurrent()
        assertTrue(vm.uiState.value.launchFinished)
        assertNull(vm.uiState.value.toast)
    }

    @Test
    fun backOnFail_finishesToLogin() = startTest {
        api.onUserInfo = {
            verificationRequests.incrementAndGet()
            throw httpError(500)
        }
        val vm = launch(session = savedSession())
        awaitState(vm, "fail") { it.mode == SplashMode.FAIL }
        vm.onBack()
        runCurrent()
        assertTrue(vm.uiState.value.launchFinished)
        assertFalse(manager.authState.value is AuthState.Authenticated)
    }

    private class FakeSavedServerStore : SavedServerStore {
        val servers = MutableStateFlow<List<SavedServer>>(emptyList())
        private val autoLogin = MutableStateFlow(AutoLoginPreference())

        override val savedServers: Flow<List<SavedServer>> = servers

        override val autoLoginPreference: Flow<AutoLoginPreference> = autoLogin

        override suspend fun recordConnectedServer(
            serverUrl: String,
            name: String,
            connectedAtEpochMs: Long,
        ) {
            servers.value = listOf(SavedServer(serverUrl, name, connectedAtEpochMs)) +
                servers.value.filterNot { it.serverUrl == serverUrl }
        }

        override suspend fun setAutoLogin(enabled: Boolean, userId: String) {
            autoLogin.value = AutoLoginPreference(enabled = enabled, userId = userId)
        }

        override suspend fun autoLoginPreferenceSnapshot(): AutoLoginPreference = autoLogin.value
    }

    private companion object {
        const val USER_ID = "user-1"
        const val DEVICE_ID = "device-uuid-1234"
        const val SERVER_URL = "http://emby.test"
    }
}
