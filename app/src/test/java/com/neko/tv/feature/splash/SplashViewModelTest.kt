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
import com.neko.tv.core.datastore.SessionPersistence
import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.EmbyAuthInterceptor
import com.neko.tv.core.network.EmbyBaseUrlInterceptor
import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/** JVM tests for the launch splash coordinator against MockWebServer + real SessionManager. */
@OptIn(ExperimentalCoroutinesApi::class)
class SplashViewModelTest {

    private lateinit var server: MockWebServer
    private lateinit var store: FakeSessionPersistence
    private lateinit var savedStore: FakeSavedServerStore
    private lateinit var dispatcher: SplashDispatcher
    private lateinit var serverUrl: String
    private lateinit var manager: SessionManager

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server = MockWebServer()
        server.start()
        serverUrl = server.url("/").toString().trimEnd('/')
        store = FakeSessionPersistence()
        savedStore = FakeSavedServerStore()
        dispatcher = SplashDispatcher()
        server.dispatcher = dispatcher
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    private fun savedSession() = AuthSession(
        serverUrl = serverUrl,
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
        val client = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .addInterceptor(EmbyBaseUrlInterceptor(store))
            .addInterceptor(EmbyAuthInterceptor(store))
            .build()
        val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
        val api = Retrofit.Builder()
            .baseUrl(EmbyDefaults.PLACEHOLDER_BASE_URL)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(EmbyApi::class.java)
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

    @Test
    fun coldStart_validSession_showsConnectThenReady_andFinishesWithOneVerification() {
        dispatcher.delayFirstMillis = 200L
        val vm = launch(session = savedSession())
        awaitState(vm) { it.mode == SplashMode.CONNECT }
        assertEquals("Living Room", vm.uiState.value.serverName)
        assertEquals(serverUrl, vm.uiState.value.serverUrl)
        assertFalse(vm.uiState.value.launchFinished)

        awaitState(vm) { it.launchFinished }
        assertEquals(SplashMode.READY, vm.uiState.value.mode)
        assertEquals("Alice", vm.uiState.value.userName)
        assertEquals(1, dispatcher.searchRequests())
        assertTrue(manager.authState.value is AuthState.Authenticated)
    }

    @Test
    fun coldStart_verificationFinishesDuringBoot_skipsConnect() {
        val modes = CopyOnWriteArrayList<SplashMode>()
        val vm = launch(session = savedSession(), bootHoldMillis = 120L)
        val collector = Thread {
            while (!vm.uiState.value.launchFinished) {
                val mode = vm.uiState.value.mode
                if (modes.lastOrNull() != mode) modes += mode
                Thread.sleep(5L)
            }
            val mode = vm.uiState.value.mode
            if (modes.lastOrNull() != mode) modes += mode
        }.apply { start() }
        awaitState(vm) { it.launchFinished }
        collector.join(2_000L)
        assertEquals(SplashMode.READY, vm.uiState.value.mode)
        assertFalse(
            "connect must be skipped when verification finished during boot",
            modes.contains(SplashMode.CONNECT),
        )
        assertEquals(1, dispatcher.searchRequests())
    }

    @Test
    fun coldStart_verificationFailure_showsFail_noAutoRetry_andRetryRecovers() {
        dispatcher.enqueue(500, 200)
        val vm = launch(session = savedSession())
        awaitState(vm) { it.mode == SplashMode.FAIL }
        assertEquals(AuthError.ServerError, vm.uiState.value.error)
        assertFalse(vm.uiState.value.launchFinished)
        Thread.sleep(200L)
        assertEquals(1, dispatcher.searchRequests())

        vm.onConfirm() // primary button: 重试
        awaitState(vm) { it.launchFinished }
        assertEquals(SplashMode.READY, vm.uiState.value.mode)
        assertEquals(2, dispatcher.searchRequests())
        assertTrue(manager.authState.value is AuthState.Authenticated)
    }

    @Test
    fun coldStart_failureDuringBoot_keepsErrorWhenFailIsShown() {
        // Verification fails while the boot hold is still running: the boot decision itself
        // reports FAIL and must carry the real error instead of an empty fail panel.
        dispatcher.enqueue(500)
        val vm = launch(session = savedSession(), bootHoldMillis = 300L)
        awaitState(vm) { it.mode == SplashMode.FAIL }
        assertEquals(AuthError.ServerError, vm.uiState.value.error)
        assertFalse(vm.uiState.value.launchFinished)
        assertEquals(1, dispatcher.searchRequests())
    }

    @Test
    fun coldStart_401_showsAuth_andAutoFinishesToLogin() {
        dispatcher.enqueue(401)
        val vm = launch(session = savedSession())
        awaitState(vm) { it.launchFinished }
        assertEquals(SplashMode.AUTH, vm.uiState.value.mode)
        assertEquals(1, dispatcher.searchRequests())
        assertNull(store.session)
        // The launch still remembers which saved session started this launch.
        val launchSession = manager.launchSession.value
        assertTrue(launchSession is LaunchSessionState.Saved)
        assertEquals(savedSession().userName, (launchSession as LaunchSessionState.Saved).session.userName)
    }

    @Test
    fun coldStart_noSession_noSavedServers_showsFirst_andAddServerFinishes() {
        val vm = launch(session = null, savedServers = emptyList())
        awaitState(vm) { it.mode == SplashMode.FIRST }
        assertFalse(vm.uiState.value.launchFinished)
        assertEquals(0, dispatcher.searchRequests())
        vm.onConfirm()
        assertTrue(vm.uiState.value.launchFinished)
    }

    @Test
    fun coldStart_noSession_withSavedServers_handsOffToLoginWithoutFirst() {
        val saved = SavedServer("http://192.168.1.10:8096", "家庭服务器", 1_000L)
        val vm = launch(session = null, savedServers = listOf(saved))
        awaitState(vm) { it.launchFinished }
        assertEquals(SplashMode.BOOT, vm.uiState.value.mode)
        assertEquals(0, dispatcher.searchRequests())
    }

    @Test
    fun coldStart_timeout_becomesFailTimeout_withoutLateOverwrite() {
        dispatcher.delayFirstMillis = 800L
        dispatcher.enqueue(200, 200)
        val vm = launch(
            session = savedSession(),
            timeouts = LaunchTimeouts(connectMillis = 200L, overallMillis = 3_000L),
        )
        awaitState(vm) { it.mode == SplashMode.FAIL }
        assertEquals(AuthError.Timeout, vm.uiState.value.error)
        assertFalse(vm.uiState.value.launchFinished)

        // The abandoned delayed response must never flip the fail panel to ready later.
        Thread.sleep(900L)
        assertEquals(SplashMode.FAIL, vm.uiState.value.mode)
        assertEquals(AuthError.Timeout, vm.uiState.value.error)
        assertFalse(vm.uiState.value.launchFinished)
        assertEquals(1, dispatcher.searchRequests())
    }

    @Test
    fun retryFromFail_showsRetryingToast_andRecovers() {
        dispatcher.enqueue(500, 200)
        val vm = launch(session = savedSession())
        awaitState(vm) { it.mode == SplashMode.FAIL }
        assertEquals(AuthError.ServerError, vm.uiState.value.error)
        vm.onConfirm() // 重试
        assertEquals(R.string.splash_toast_retrying, vm.uiState.value.toast?.messageRes)
        awaitState(vm) { it.launchFinished }
        assertEquals(SplashMode.READY, vm.uiState.value.mode)
        assertEquals(2, dispatcher.searchRequests())
    }

    @Test
    fun failFocus_switchesWithDpad_andSwitchServerFinishesToLogin() {
        dispatcher.enqueue(500)
        val vm = launch(session = savedSession())
        awaitState(vm) { it.mode == SplashMode.FAIL }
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
        assertTrue(vm.uiState.value.launchFinished)
        // The saved token is kept until the user actually signs in to another server.
        assertEquals(savedSession(), store.session)
        assertEquals(1, dispatcher.searchRequests())
    }

    @Test
    fun backOnFirst_showsToast_andDoesNotFinish() {
        val vm = launch(session = null, savedServers = emptyList())
        awaitState(vm) { it.mode == SplashMode.FIRST }
        vm.onBack()
        assertFalse(vm.uiState.value.launchFinished)
        assertEquals(R.string.splash_toast_already_home, vm.uiState.value.toast?.messageRes)
        assertEquals(SplashMode.FIRST, vm.uiState.value.mode)
    }

    @Test
    fun autoStates_ignoreFocusAndBack() {
        dispatcher.delayFirstMillis = 250L
        val vm = launch(session = savedSession())
        awaitState(vm) { it.mode == SplashMode.CONNECT }
        vm.onBack()
        vm.onConfirm()
        vm.onMoveFocus(SplashDirection.RIGHT)
        assertFalse(vm.uiState.value.launchFinished)
        assertEquals(0, vm.uiState.value.focusedIndex)
        assertNull(vm.uiState.value.toast)

        awaitState(vm) { it.launchFinished }
        assertEquals(SplashMode.READY, vm.uiState.value.mode)
        vm.onBack()
        assertTrue(vm.uiState.value.launchFinished)
        assertNull(vm.uiState.value.toast)
    }

    @Test
    fun backOnFail_finishesToLogin() {
        dispatcher.enqueue(500)
        val vm = launch(session = savedSession())
        awaitState(vm) { it.mode == SplashMode.FAIL }
        vm.onBack()
        assertTrue(vm.uiState.value.launchFinished)
        assertFalse(manager.authState.value is AuthState.Authenticated)
    }

    private fun awaitState(
        vm: SplashViewModel,
        label: String = "state",
        timeoutMs: Long = 4_000L,
        predicate: (SplashUiState) -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last: SplashUiState? = null
        while (System.currentTimeMillis() < deadline) {
            last = vm.uiState.value
            if (predicate(last)) return
            Thread.sleep(10L)
        }
        throw AssertionError(
            "Timed out waiting for splash state ($label); last=$last requests=${dispatcher.searchRequests()}",
        )
    }

    private class SplashDispatcher : Dispatcher() {
        private val codes = ConcurrentLinkedQueue<Int>()
        private val searchCount = AtomicInteger(0)
        private val firstDelayed = java.util.concurrent.atomic.AtomicBoolean(false)

        @Volatile
        var delayFirstMillis: Long = 0L

        fun enqueue(vararg responseCodes: Int) {
            responseCodes.forEach { codes.add(it) }
        }

        fun searchRequests(): Int = searchCount.get()

        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path ?: ""
            if (request.method == "GET" && path.startsWith("/Users/")) {
                searchCount.incrementAndGet()
                val code = codes.poll() ?: 200
                val response = if (code == 200) {
                    jsonResponse("""{"Id":"$USER_ID","Name":"Alice"}""")
                } else {
                    MockResponse().setResponseCode(code).setBody("{}")
                }
                val delay = delayFirstMillis
                if (delay > 0L && firstDelayed.compareAndSet(false, true)) {
                    response.setHeadersDelay(delay, TimeUnit.MILLISECONDS)
                }
                return response
            }
            return MockResponse().setResponseCode(404)
        }

        private fun jsonResponse(body: String): MockResponse = MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body)
    }

    private class FakeSessionPersistence : SessionPersistence {
        @Volatile
        var session: AuthSession? = null

        override fun currentSnapshot(): SessionSnapshot =
            SessionSnapshot(session = session, deviceId = DEVICE_ID)

        override suspend fun getOrCreateDeviceId(): String = DEVICE_ID

        override suspend fun loadSession(): AuthSession? = session

        override suspend fun saveSession(session: AuthSession) {
            this.session = session
        }

        override suspend fun saveSessionInMemory(session: AuthSession) {
            this.session = session
        }

        override suspend fun clearSession() {
            session = null
        }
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
    }
}
