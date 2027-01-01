package com.neko.tv.feature.login

import com.neko.tv.R
import com.neko.tv.core.auth.AuthRepository
import com.neko.tv.core.auth.AuthState
import com.neko.tv.core.auth.AutoLoginPreference
import com.neko.tv.core.auth.LoginResult
import com.neko.tv.core.auth.SavedServer
import com.neko.tv.core.auth.SavedServerStore
import com.neko.tv.core.auth.SessionManager
import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.datastore.SessionPersistence
import com.neko.tv.core.datastore.SessionSnapshot
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.EmbyBaseUrlInterceptor
import com.neko.tv.core.network.EmbyAuthInterceptor
import com.neko.tv.core.network.EmbyDefaults
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

/**
 * JVM tests for the five-step login ViewModel (SERVER / USERS / MANUAL / PASSWORD / SUCCESS),
 * its in-flight locks, the address+port field rules and epoch resets, using the real
 * SessionManager/Retrofit/OkHttp stack against MockWebServer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LoginViewModelTest {

    private lateinit var server: MockWebServer
    private lateinit var store: FakeSessionPersistence
    private lateinit var savedServerStore: FakeSavedServerStore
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
        savedServerStore = FakeSavedServerStore()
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
        manager = SessionManager(
            repository = repository,
            sessionStore = store,
            cache = cache,
            savedServerStore = savedServerStore,
        )
        viewModel = LoginViewModel(
            sessionManager = manager,
            authRepository = repository,
            savedServerStore = savedServerStore,
        )
        viewModel.successHoldMillis = 50L
    }

    @After
    fun tearDown() {
        server.shutdown()
        Dispatchers.resetMain()
    }

    @Test
    fun connect_repeatedWhileInFlight_sendsOneProbe_andEntersUsersStep() = runBlocking {
        val requestReceived = CountDownLatch(1)
        val releaseResponse = CountDownLatch(1)
        val probeRequests = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "GET" && request.path == "/System/Info/Public") {
                    probeRequests.incrementAndGet()
                    requestReceived.countDown()
                    releaseResponse.await(5, TimeUnit.SECONDS)
                    return publicInfoJson(serverName = "Living Room", version = "4.8.0.0")
                }
                return MockResponse().setResponseCode(404)
            }
        }

        try {
            viewModel.onServerAddressChange("  $serverUrl  ")
            viewModel.connect()
            assertTrue("probe should reach MockWebServer", requestReceived.await(5, TimeUnit.SECONDS))
            assertTrue(viewModel.uiState.value.isConnecting)

            // Repeated triggers while the first request is in flight must be ignored.
            viewModel.connect()
            viewModel.connect()
            assertEquals(1, server.requestCount)

            releaseResponse.countDown()
            val users = withTimeout(5_000L) {
                viewModel.uiState.first { it.step == LoginStep.USERS }
            }

            assertFalse(users.isConnecting)
            assertEquals(serverUrl, users.connectedServerUrl)
            assertEquals("Living Room", users.serverName)
            assertEquals("4.8.0.0", users.serverVersion)
            // The follow-up GET /Users/Public may already be in flight; only the probe count
            // matters for the in-flight lock assertion.
            assertEquals(1, probeRequests.get())
        } finally {
            releaseResponse.countDown()
        }
    }

    @Test
    fun connect_invalidPort_showsError_withoutAnyNetworkRequest() {
        viewModel.onServerAddressChange(serverUrl)
        viewModel.onServerPortChange("70000")
        viewModel.connect()

        assertEquals(R.string.login_error_invalid_port, viewModel.uiState.value.connectErrorRes)
        assertEquals(LoginStep.SERVER, viewModel.uiState.value.step)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun connect_missingAddress_showsError_withoutAnyNetworkRequest() {
        viewModel.onServerPortChange("8096")
        viewModel.connect()

        assertEquals(R.string.login_error_enter_address, viewModel.uiState.value.connectErrorRes)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun onSavedServerClick_splitsPortFromUrl_connectsAndEntersUsersStep() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "GET" && request.path == "/System/Info/Public" ->
                    publicInfoJson(serverName = "Living Room", version = "4.8.0.0")

                request.method == "GET" && request.path == "/Users/Public" ->
                    jsonResponse("""[{"Id":"u1","Name":"Alice","HasPassword":true}]""")

                else -> MockResponse().setResponseCode(404)
            }
        }

        viewModel.onSavedServerClicked(serverUrl)

        val users = withTimeout(5_000L) {
            viewModel.uiState.first { it.step == LoginStep.USERS }
        }
        withTimeout(5_000L) {
            viewModel.uiState.first { it.publicUsers.isNotEmpty() || it.usersErrorRes != null }
        }
        val expectedPort = serverUrl.substringAfterLast(':')
        assertEquals(serverUrl.substringBeforeLast(':'), users.serverAddress)
        assertEquals(expectedPort, users.serverPort)
        assertEquals(serverUrl, users.connectedServerUrl)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun manualLogin_repeatedWhileInFlight_sendsOnePost_andClearsCredentialsOnSuccess() = runBlocking {
        val loginReceived = CountDownLatch(1)
        val releaseLogin = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "GET" && request.path == "/System/Info/Public" ->
                    publicInfoJson(serverName = "Living Room", version = "4.8.0.0")

                request.method == "GET" && request.path == "/Users/Public" ->
                    jsonResponse("""[{"Id":"u1","Name":"Alice","HasPassword":true}]""")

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
            viewModel.onServerAddressChange(serverUrl)
            viewModel.connect()
            withTimeout(5_000L) {
                viewModel.uiState.first { it.step == LoginStep.USERS }
            }
            withTimeout(5_000L) {
                viewModel.uiState.first { it.publicUsers.isNotEmpty() || it.usersErrorRes != null }
            }

            viewModel.openManualEntry()
            assertEquals(LoginStep.MANUAL, viewModel.uiState.value.step)

            assertFalse(viewModel.uiState.value.passwordVisible)
            viewModel.togglePasswordVisibility()
            assertTrue(viewModel.uiState.value.passwordVisible)
            viewModel.togglePasswordVisibility()
            assertFalse(viewModel.uiState.value.passwordVisible)

            viewModel.onUsernameChange("alice")
            viewModel.onPasswordChange("secret-password")
            viewModel.submitManualLogin()
            assertTrue("login POST should reach MockWebServer", loginReceived.await(5, TimeUnit.SECONDS))
            assertTrue(viewModel.uiState.value.isLoggingIn)
            assertEquals(AuthState.Authenticating, manager.authState.value)

            // Repeated triggers while the first POST is pending must send no extra request.
            viewModel.submitManualLogin()
            viewModel.submitManualLogin()
            assertEquals(3, server.requestCount) // 1 probe + 1 users + 1 login

            releaseLogin.countDown()
            val authenticated = withTimeout(5_000L) {
                manager.authState.first { it is AuthState.Authenticated }
            } as AuthState.Authenticated
            withTimeout(5_000L) {
                viewModel.uiState.first { !it.isLoggingIn }
            }

            assertEquals(3, server.requestCount)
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
            val users = server.takeRequest()
            val login = server.takeRequest()
            assertEquals("/System/Info/Public", probe.path)
            assertEquals("/Users/Public", users.path)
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
    fun manualLogin_emptyPassword_blockedWithoutAnyRequest() = runBlocking {
        viewModel.onUsernameChange("alice")
        viewModel.submitManualLogin()

        assertEquals(R.string.login_error_enter_password, viewModel.uiState.value.loginErrorRes)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun passwordStep_success_showsWelcome_clearsCredentialsBeforeAuthenticatedPublishes() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "GET" && request.path == "/System/Info/Public" ->
                    publicInfoJson(serverName = "Living Room", version = "4.8.0.0")

                request.method == "GET" && request.path == "/Users/Public" -> jsonResponse(
                    """[{"Id":"u1","Name":"Alice","HasPassword":true,"PrimaryImageTag":"tag-1"}]""",
                )

                request.method == "POST" && request.path == "/Users/AuthenticateByName" -> jsonResponse(
                    """
                    {
                      "AccessToken":"access-token-123",
                      "ServerId":"server-1",
                      "SessionId":"session-1",
                      "User":{"Id":"user-7","Name":"Alice"}
                    }
                    """.trimIndent(),
                )

                else -> MockResponse().setResponseCode(404)
            }
        }

        viewModel.onServerAddressChange(serverUrl)
        viewModel.connect()
        withTimeout(5_000L) { viewModel.uiState.first { it.step == LoginStep.USERS } }
        withTimeout(5_000L) { viewModel.uiState.first { it.publicUsers.isNotEmpty() } }

        viewModel.onUserClicked(viewModel.uiState.value.publicUsers.first())
        assertEquals(LoginStep.PASSWORD, viewModel.uiState.value.step)
        assertEquals("Alice", viewModel.uiState.value.selectedUser?.name)
        assertEquals("", viewModel.uiState.value.password)

        viewModel.onPasswordChange("secret")
        viewModel.submitPasswordLogin()

        // The beforeAuthenticatedPublish callback flips to SUCCESS and clears the password
        // strictly before Authenticated is published.
        val success = withTimeout(5_000L) {
            viewModel.uiState.first { it.step == LoginStep.SUCCESS }
        }
        assertEquals("", success.password)
        assertEquals("", success.username)
        assertEquals("Alice", success.welcomeUserName)
        assertEquals(AuthState.Authenticating, manager.authState.value)
        assertNull(store.session)

        val authenticated = withTimeout(5_000L) {
            manager.authState.first { it is AuthState.Authenticated }
        } as AuthState.Authenticated
        assertEquals("Alice", authenticated.session.userName)
        assertEquals(authenticated.session, store.session)
    }

    @Test
    fun passwordStep_emptyPassword_blockedWithoutRequest() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "GET" && request.path == "/System/Info/Public" ->
                    publicInfoJson(serverName = "Living Room", version = "4.8.0.0")

                request.method == "GET" && request.path == "/Users/Public" ->
                    jsonResponse("""[{"Id":"u1","Name":"Alice","HasPassword":true}]""")

                else -> MockResponse().setResponseCode(404)
            }
        }

        viewModel.onServerAddressChange(serverUrl)
        viewModel.connect()
        withTimeout(5_000L) { viewModel.uiState.first { it.step == LoginStep.USERS } }
        withTimeout(5_000L) { viewModel.uiState.first { it.publicUsers.isNotEmpty() } }
        viewModel.onUserClicked(viewModel.uiState.value.publicUsers.first())

        viewModel.submitPasswordLogin()
        assertEquals(R.string.login_error_enter_password, viewModel.uiState.value.loginErrorRes)
        assertEquals(2, server.requestCount) // probe + users, no login POST
    }

    @Test
    fun publicUserWithoutPassword_failedLogin_keepsSelectedUserForRetry() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "GET" && request.path == "/System/Info/Public" ->
                    publicInfoJson(serverName = "Living Room", version = "4.8.0.0")
                request.method == "GET" && request.path == "/Users/Public" ->
                    jsonResponse("""[{"Id":"u1","Name":"Kid","HasPassword":false}]""")
                request.method == "POST" && request.path == "/Users/AuthenticateByName" ->
                    MockResponse().setResponseCode(401).setBody("{}")
                else -> MockResponse().setResponseCode(404)
            }
        }
        viewModel.onServerAddressChange(serverUrl)
        viewModel.connect()
        withTimeout(5_000L) { viewModel.uiState.first { it.publicUsers.isNotEmpty() } }
        viewModel.onUserClicked(viewModel.uiState.value.publicUsers.first())
        val failed = withTimeout(5_000L) {
            viewModel.uiState.first { it.loginErrorRes != null && !it.isLoggingIn }
        }
        assertEquals(LoginStep.PASSWORD, failed.step)
        assertEquals("Kid", failed.selectedUser?.name)
        assertEquals(R.string.login_error_invalid_credentials, failed.loginErrorRes)
    }

    @Test
    fun publicUserWithoutPassword_logsInDirectly_withEmptyPasswordBody() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "GET" && request.path == "/System/Info/Public" ->
                    publicInfoJson(serverName = "Living Room", version = "4.8.0.0")

                request.method == "GET" && request.path == "/Users/Public" ->
                    jsonResponse("""[{"Id":"u1","Name":"Kid","HasPassword":false}]""")

                request.method == "POST" && request.path == "/Users/AuthenticateByName" -> jsonResponse(
                    """
                    {
                      "AccessToken":"access-token-123",
                      "ServerId":"server-1",
                      "SessionId":"session-1",
                      "User":{"Id":"u1","Name":"Kid"}
                    }
                    """.trimIndent(),
                )

                else -> MockResponse().setResponseCode(404)
            }
        }

        viewModel.onServerAddressChange(serverUrl)
        viewModel.connect()
        withTimeout(5_000L) { viewModel.uiState.first { it.step == LoginStep.USERS } }
        withTimeout(5_000L) { viewModel.uiState.first { it.publicUsers.isNotEmpty() } }

        viewModel.onUserClicked(viewModel.uiState.value.publicUsers.first())

        val authenticated = withTimeout(5_000L) {
            manager.authState.first { it is AuthState.Authenticated }
        } as AuthState.Authenticated
        assertEquals("Kid", authenticated.session.userName)

        val login = server.takeRequest()
        assertEquals("GET", login.method)
        server.takeRequest()
        val post = server.takeRequest()
        assertEquals("/Users/AuthenticateByName", post.path)
        val body = Json.parseToJsonElement(post.body.readUtf8()).jsonObject
        assertEquals("Kid", body["Username"]?.jsonPrimitive?.content)
        assertEquals("", body["Pw"]?.jsonPrimitive?.content)
    }

    @Test
    fun backWalksStepMachine_andBackOnServerKeepsState() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "GET" && request.path == "/System/Info/Public" ->
                    publicInfoJson(serverName = "Living Room", version = "4.8.0.0")

                request.method == "GET" && request.path == "/Users/Public" ->
                    jsonResponse("""[{"Id":"u1","Name":"Alice","HasPassword":true}]""")

                else -> MockResponse().setResponseCode(404)
            }
        }

        viewModel.onServerAddressChange(serverUrl)
        viewModel.connect()
        withTimeout(5_000L) { viewModel.uiState.first { it.step == LoginStep.USERS } }
        withTimeout(5_000L) { viewModel.uiState.first { it.publicUsers.isNotEmpty() } }

        // USERS → PASSWORD → back → USERS.
        viewModel.onUserClicked(viewModel.uiState.value.publicUsers.first())
        assertEquals(LoginStep.PASSWORD, viewModel.uiState.value.step)
        viewModel.onPasswordChange("partial")
        viewModel.backFromPassword()
        assertEquals(LoginStep.USERS, viewModel.uiState.value.step)
        assertEquals("", viewModel.uiState.value.password)
        assertNull(viewModel.uiState.value.selectedUser)

        // USERS → MANUAL → back → USERS → back → SERVER.
        viewModel.openManualEntry()
        assertEquals(LoginStep.MANUAL, viewModel.uiState.value.step)
        viewModel.backFromManualToUsers()
        assertEquals(LoginStep.USERS, viewModel.uiState.value.step)
        viewModel.backFromUsersToServer()
        assertEquals(LoginStep.SERVER, viewModel.uiState.value.step)

        // Back on the SERVER step only raises a toast; inputs and step survive.
        val addressBefore = viewModel.uiState.value.serverAddress
        viewModel.backOnServerStep()
        assertEquals(LoginStep.SERVER, viewModel.uiState.value.step)
        assertEquals(addressBefore, viewModel.uiState.value.serverAddress)
        assertEquals(R.string.login_toast_already_home, viewModel.uiState.value.toast?.messageRes)
    }

    @Test
    fun loginEpochChange_resetsToServerStep_whileSameEpochKeepsInput() {
        viewModel.syncLoginEpoch(0)
        viewModel.onServerAddressChange("192.168.1.50")
        viewModel.onServerPortChange("8096")
        assertEquals("192.168.1.50", viewModel.uiState.value.serverAddress)
        assertEquals("8096", viewModel.uiState.value.serverPort)

        // Configuration change: same epoch must preserve what the user typed.
        viewModel.syncLoginEpoch(0)
        assertEquals("192.168.1.50", viewModel.uiState.value.serverAddress)
        assertEquals("8096", viewModel.uiState.value.serverPort)

        // Logout or 401 cleanup increments the epoch and must reset to step A.
        viewModel.syncLoginEpoch(1)
        assertEquals(LoginUiState(), viewModel.uiState.value)
    }

    @Test
    fun loginEpochChange_preservesSavedServersAfterLogout() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "GET" && request.path == "/System/Info/Public" ->
                    publicInfoJson(serverName = "Living Room", version = "4.8.0.0")
                request.method == "GET" && request.path == "/Users/Public" ->
                    jsonResponse("""[]""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        viewModel.onServerAddressChange(serverUrl)
        viewModel.connect()
        withTimeout(5_000L) { viewModel.uiState.first { it.step == LoginStep.USERS } }
        val saved = withTimeout(5_000L) {
            viewModel.uiState.first { it.savedServers.isNotEmpty() }.savedServers
        }
        assertTrue(saved.any { it.serverUrl == serverUrl })

        // Logout increments the epoch; the saved-server list must stay visible on the SERVER step.
        viewModel.syncLoginEpoch(1)
        val reset = viewModel.uiState.value
        assertEquals(LoginStep.SERVER, reset.step)
        assertEquals(saved, reset.savedServers)
    }

    @Test
    fun loginInitialFocus_dependsOnlyOnStepAndStableLists_soErrorsDoNotStealFocus() {
        val serverStates = listOf(
            LoginUiState(),
            LoginUiState(isConnecting = true),
            LoginUiState(connectErrorRes = R.string.login_error_unreachable),
        )
        assertTrue(serverStates.all { loginInitialFocus(it.step, it) == LoginInitialFocus.ADDRESS_FIELD })

        val usersError = LoginUiState(step = LoginStep.USERS, usersErrorRes = R.string.login_error_unreachable)
        assertEquals(LoginInitialFocus.RETRY_USERS_BUTTON, loginInitialFocus(usersError.step, usersError))

        val usersEmpty = LoginUiState(step = LoginStep.USERS)
        assertEquals(LoginInitialFocus.MANUAL_BUTTON, loginInitialFocus(usersEmpty.step, usersEmpty))

        val usersList = LoginUiState(
            step = LoginStep.USERS,
            publicUsers = listOf(PublicUserEntry(id = "u1", name = "Alice")),
        )
        assertEquals(LoginInitialFocus.FIRST_USER_CARD, loginInitialFocus(usersList.step, usersList))

        val manualStates = listOf(
            LoginUiState(step = LoginStep.MANUAL),
            LoginUiState(step = LoginStep.MANUAL, isLoggingIn = true),
            LoginUiState(
                step = LoginStep.MANUAL,
                loginErrorRes = R.string.login_error_invalid_credentials,
            ),
        )
        assertTrue(manualStates.all { loginInitialFocus(it.step, it) == LoginInitialFocus.USERNAME_FIELD })

        val passwordState = LoginUiState(
            step = LoginStep.PASSWORD,
            selectedUser = LoginSelectedUser(id = "u1", name = "Alice"),
        )
        assertEquals(LoginInitialFocus.PASSWORD_FIELD, loginInitialFocus(passwordState.step, passwordState))
    }

    @Test
    fun toggleAutoLogin_flipsInMemoryFlag_andRaisesToast() {
        assertTrue(viewModel.uiState.value.autoLogin)
        viewModel.toggleAutoLogin()
        assertFalse(viewModel.uiState.value.autoLogin)
        assertEquals(
            R.string.login_autologin_disabled_toast,
            viewModel.uiState.value.toast?.messageRes,
        )
        viewModel.toggleAutoLogin()
        assertTrue(viewModel.uiState.value.autoLogin)
        assertEquals(
            R.string.login_autologin_enabled_toast,
            viewModel.uiState.value.toast?.messageRes,
        )
    }

    @Test
    fun autoLoginFalse_keepsSessionInMemory_only() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "GET" && request.path == "/System/Info/Public" ->
                    publicInfoJson(serverName = "Living Room", version = "4.8.0.0")

                request.method == "GET" && request.path == "/Users/Public" ->
                    jsonResponse("""[{"Id":"u1","Name":"Alice","HasPassword":true}]""")

                request.method == "POST" && request.path == "/Users/AuthenticateByName" -> jsonResponse(
                    """
                    {
                      "AccessToken":"access-token-123",
                      "ServerId":"server-1",
                      "SessionId":"session-1",
                      "User":{"Id":"user-7","Name":"Alice"}
                    }
                    """.trimIndent(),
                )

                else -> MockResponse().setResponseCode(404)
            }
        }

        viewModel.onServerAddressChange(serverUrl)
        viewModel.connect()
        withTimeout(5_000L) { viewModel.uiState.first { it.step == LoginStep.USERS } }
        viewModel.toggleAutoLogin() // autoLogin = false
        viewModel.openManualEntry()
        viewModel.onUsernameChange("alice")
        viewModel.onPasswordChange("secret")
        viewModel.submitManualLogin()

        withTimeout(5_000L) { manager.authState.first { it is AuthState.Authenticated } }

        // In-memory login: the running snapshot sees the session, nothing is persisted.
        assertEquals(store.currentSnapshot().session?.accessToken, "access-token-123")
        assertNull(store.persistedSession)
        val autoLoginPref = savedServerStore.autoLoginPreference.first()
        assertFalse(autoLoginPref.enabled)
        assertEquals("user-7", autoLoginPref.userId)
    }

    @Test
    fun pendingServerSwitch_consumesTargetOnceAndRunsSavedServerConnect() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    request.method == "POST" && path == "/Sessions/Logout" ->
                        MockResponse().setResponseCode(200)
                    path == "/System/Info/Public" ->
                        publicInfoJson(serverName = "Second Server", version = "4.8.0.0")
                    path.endsWith("/Users/Public") -> jsonResponse("[]")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        assertTrue(manager.switchServer(serverUrl))
        assertEquals(serverUrl, manager.pendingSwitchServerUrl.value)

        viewModel.connectPendingSwitchServer()
        // Wait for USERS step and the follow-up public-users request so the snapshot below is stable.
        val users = withTimeout(5_000L) {
            viewModel.uiState.first { it.step == LoginStep.USERS && !it.isLoadingUsers }
        }
        assertEquals("Second Server", users.serverName)
        assertEquals(serverUrl, users.connectedServerUrl)
        assertFalse(users.isConnecting)
        assertNull(manager.pendingSwitchServerUrl.value)

        // A second call without a new pending target does nothing (no extra probe).
        val requestsAfterConnect = server.requestCount
        viewModel.connectPendingSwitchServer()
        Thread.sleep(100L)
        assertEquals(requestsAfterConnect, server.requestCount)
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

        @Volatile
        var persistedSession: AuthSession? = null

        override fun currentSnapshot(): SessionSnapshot =
            SessionSnapshot(session = session, deviceId = deviceId)

        override suspend fun getOrCreateDeviceId(): String {
            deviceId?.let { return it }
            return "generated-device-uuid".also { deviceId = it }
        }

        override suspend fun loadSession(): AuthSession? = persistedSession

        override suspend fun saveSession(session: AuthSession) {
            this.session = session
            this.persistedSession = session
            if (deviceId == null) deviceId = session.deviceId
        }

        override suspend fun saveSessionInMemory(session: AuthSession) {
            this.session = session
            if (deviceId == null) deviceId = session.deviceId
        }

        override suspend fun clearSession() {
            session = null
            persistedSession = null
        }
    }

    private class FakeSavedServerStore : SavedServerStore {
        private val servers = MutableStateFlow<List<SavedServer>>(emptyList())
        private val autoLogin = MutableStateFlow(AutoLoginPreference())

        override val savedServers: Flow<List<SavedServer>> = servers

        override val autoLoginPreference: Flow<AutoLoginPreference> = autoLogin

        override suspend fun recordConnectedServer(
            serverUrl: String,
            name: String,
            connectedAtEpochMs: Long,
        ) {
            servers.value =
                listOf(SavedServer(serverUrl, name, connectedAtEpochMs)) +
                    servers.value.filterNot { it.serverUrl == serverUrl }
        }

        override suspend fun setAutoLogin(enabled: Boolean, userId: String) {
            autoLogin.value = AutoLoginPreference(enabled = enabled, userId = userId)
        }

        override suspend fun autoLoginPreferenceSnapshot(): AutoLoginPreference = autoLogin.value
    }

    private companion object {
        const val DEVICE_ID = "device-uuid-1234"
    }
}
