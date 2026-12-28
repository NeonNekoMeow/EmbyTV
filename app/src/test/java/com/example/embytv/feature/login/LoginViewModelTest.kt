package com.example.embytv.feature.login

import com.example.embytv.R
import com.example.embytv.core.auth.AuthRepository
import com.example.embytv.core.auth.AuthState
import com.example.embytv.core.auth.SessionManager
import com.example.embytv.core.datastore.AuthSession
import com.example.embytv.core.datastore.SessionPersistence
import com.example.embytv.core.datastore.SessionSnapshot
import com.example.embytv.core.network.EmbyApi
import com.example.embytv.core.network.EmbyBaseUrlInterceptor
import com.example.embytv.core.network.EmbyAuthInterceptor
import com.example.embytv.core.network.EmbyDefaults
import com.example.embytv.core.network.NetworkRequestLimiter
import com.example.embytv.core.network.cache.TtlCache
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * JVM tests for the login ViewModel's in-flight locks and two-step state machine, using the
 * real SessionManager/Retrofit/OkHttp stack against MockWebServer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LoginViewModelTest {

    private lateinit var server: MockWebServer
    private lateinit var store: FakeSessionPersistence
    private lateinit var manager: SessionManager
    private lateinit var viewModel: LoginViewModel
    private lateinit var serverUrl: String

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        server = MockWebServer()
        server.start()
        serverUrl = server.url("/").toString().trimEnd('/')

        store = FakeSessionPersistence(deviceId = DEVICE_ID)
        val cache = TtlCache<String, Any>()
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
        val repository = AuthRepository(api = api, cache = cache, limiter = NetworkRequestLimiter())
        manager = SessionManager(repository = repository, sessionStore = store, cache = cache)
        viewModel = LoginViewModel(sessionManager = manager)
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun connect_repeatedWhileInFlight_sendsOneProbe_andEntersCredentialsStep() = runBlocking {
        val requestReceived = CountDownLatch(1)
        val releaseResponse = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "GET" && request.path == "/System/Info/Public") {
                    requestReceived.countDown()
                    releaseResponse.await(5, TimeUnit.SECONDS)
                    return publicInfoJson(serverName = "Living Room", version = "4.8.0.0")
                }
                return MockResponse().setResponseCode(404)
            }
        }

        try {
            viewModel.onServerUrlChange("  $serverUrl/  ")
            viewModel.connect()
            assertTrue("probe should reach MockWebServer", requestReceived.await(5, TimeUnit.SECONDS))
            assertTrue(viewModel.uiState.value.isConnecting)

            // Repeated triggers while the first request is in flight must be ignored.
            viewModel.connect()
            viewModel.connect()
            assertEquals(1, server.requestCount)

            releaseResponse.countDown()
            val credentials = withTimeout(5_000L) {
                viewModel.uiState.first { it.step == LoginStep.CREDENTIALS }
            }

            assertFalse(credentials.isConnecting)
            assertEquals(serverUrl, credentials.connectedServerUrl)
            assertEquals("Living Room", credentials.serverName)
            assertEquals("4.8.0.0", credentials.serverVersion)
            assertEquals(1, server.requestCount)
        } finally {
            releaseResponse.countDown()
        }
    }

    @Test
    fun login_repeatedWhileInFlight_sendsOnePost_andClearsPasswordOnSuccess() = runBlocking {
        val loginReceived = CountDownLatch(1)
        val releaseLogin = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "GET" && request.path == "/System/Info/Public" ->
                    publicInfoJson(serverName = "Living Room", version = "4.8.0.0")

                request.method == "POST" && request.path == "/Users/AuthenticateByName" -> {
                    loginReceived.countDown()
                    releaseLogin.await(5, TimeUnit.SECONDS)
                    jsonResponse(
                        """
                        {
                          "AccessToken":"access-token-123",
                          "ServerId":"server-1",
                          "SessionId":"session-1",
                          "User":{"Id":"user-7","Name":"Alice"}
                        }
                        """.trimIndent(),
                    )
                }

                else -> MockResponse().setResponseCode(404)
            }
        }

        try {
            viewModel.onServerUrlChange(serverUrl)
            viewModel.connect()
            withTimeout(5_000L) {
                viewModel.uiState.first { it.step == LoginStep.CREDENTIALS }
            }

            assertFalse(viewModel.uiState.value.passwordVisible)
            viewModel.togglePasswordVisibility()
            assertTrue(viewModel.uiState.value.passwordVisible)
            viewModel.togglePasswordVisibility()
            assertFalse(viewModel.uiState.value.passwordVisible)

            viewModel.onUsernameChange("alice")
            viewModel.onPasswordChange("secret-password")
            viewModel.login()
            assertTrue("login POST should reach MockWebServer", loginReceived.await(5, TimeUnit.SECONDS))
            assertTrue(viewModel.uiState.value.isLoggingIn)
            assertEquals(AuthState.Authenticating, manager.authState.value)

            // Repeated triggers while the first POST is pending must send no extra request.
            viewModel.login()
            viewModel.login()
            assertEquals(2, server.requestCount) // 1 probe + 1 login

            releaseLogin.countDown()
            val authenticated = withTimeout(5_000L) {
                manager.authState.first { it is AuthState.Authenticated }
            } as AuthState.Authenticated
            withTimeout(5_000L) {
                viewModel.uiState.first { !it.isLoggingIn }
            }

            assertEquals(2, server.requestCount)
            assertEquals("Alice", authenticated.session.userName)
            assertEquals("user-7", authenticated.session.userId)
            assertEquals("Living Room", authenticated.session.serverName)
            assertEquals(authenticated.session, store.session)

            val state = viewModel.uiState.value
            assertFalse(state.isLoggingIn)
            assertEquals("", state.username)
            assertEquals("", state.password)
            assertFalse(state.passwordVisible)

            val probe = server.takeRequest()
            val login = server.takeRequest()
            assertEquals("/System/Info/Public", probe.path)
            assertEquals("POST", login.method)
            assertEquals("/Users/AuthenticateByName", login.path)
            val body = Json.parseToJsonElement(login.body.readUtf8()).jsonObject
            assertEquals("alice", body["Username"]?.jsonPrimitive?.content)
            assertEquals("secret-password", body["Pw"]?.jsonPrimitive?.content)
        } finally {
            releaseLogin.countDown()
        }
    }

    @Test
    fun loginEpochChange_resetsToServerStep_whileSameEpochKeepsInput() {
        viewModel.syncLoginEpoch(0)
        viewModel.onServerUrlChange("192.168.1.50")
        viewModel.onPortShortcutClick()
        assertEquals("192.168.1.50:8096", viewModel.uiState.value.serverUrl)

        // Configuration change: same epoch must preserve what the user typed.
        viewModel.syncLoginEpoch(0)
        assertEquals("192.168.1.50:8096", viewModel.uiState.value.serverUrl)

        // Logout or 401 cleanup increments the epoch and must reset to step A.
        viewModel.syncLoginEpoch(1)
        assertEquals(LoginUiState(), viewModel.uiState.value)
    }

    @Test
    fun loginInitialFocus_dependsOnlyOnStep_soFailureDoesNotStealFocusFromActionButton() {
        val serverStates = listOf(
            LoginUiState(),
            LoginUiState(isConnecting = true),
            LoginUiState(connectErrorRes = R.string.login_error_unreachable),
        )
        assertTrue(serverStates.all { loginInitialFocus(it.step) == LoginInitialFocus.SERVER_FIELD })

        val credentialsStates = listOf(
            LoginUiState(step = LoginStep.CREDENTIALS),
            LoginUiState(step = LoginStep.CREDENTIALS, isLoggingIn = true),
            LoginUiState(
                step = LoginStep.CREDENTIALS,
                loginErrorRes = R.string.login_error_invalid_credentials,
            ),
        )
        assertTrue(credentialsStates.all { loginInitialFocus(it.step) == LoginInitialFocus.USERNAME_FIELD })
    }

    private fun jsonResponse(body: String): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun publicInfoJson(serverName: String, version: String): MockResponse =
        jsonResponse(
            """{"Id":"server-1","ServerName":"$serverName","Version":"$version","Unknown":true}""",
        )

    private class FakeSessionPersistence(
        initial: AuthSession? = null,
        var deviceId: String? = DEVICE_ID,
    ) : SessionPersistence {
        @Volatile
        var session: AuthSession? = initial

        override fun currentSnapshot(): SessionSnapshot =
            SessionSnapshot(session = session, deviceId = deviceId)

        override suspend fun getOrCreateDeviceId(): String {
            deviceId?.let { return it }
            return "generated-device-uuid".also { deviceId = it }
        }

        override suspend fun loadSession(): AuthSession? = session

        override suspend fun saveSession(session: AuthSession) {
            this.session = session
            if (deviceId == null) deviceId = session.deviceId
        }

        override suspend fun clearSession() {
            session = null
        }
    }

    private companion object {
        const val DEVICE_ID = "device-uuid-1234"
    }
}
