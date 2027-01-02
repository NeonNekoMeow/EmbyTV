package com.neko.tv.feature.settings

import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.NetworkTypeProvider
import com.neko.tv.core.network.SystemInfoDto
import com.neko.tv.core.network.TransportErrorCategory
import com.neko.tv.core.network.UserDto
import com.neko.tv.core.network.UserPolicyDto
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.core.settings.SettingsRepository
import com.neko.tv.testutil.FakeEmbyApi
import com.neko.tv.testutil.FakeSessionPersistence
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class SystemInfoControllerTest {

    private class FakeNetworkProvider(
        var label: String = "wifi",
        var connected: Boolean = true,
        var validated: Boolean = true,
    ) : NetworkTypeProvider {
        override fun isCellular(): Boolean = false
        override fun isConnected(): Boolean = connected
        override fun hasValidatedInternet(): Boolean = validated
        override fun transportLabel(): String = label
    }

    private class Fixture {
        val api = FakeEmbyApi()
        val sessionStore = FakeSessionPersistence(
            initial = AuthSession(
                serverUrl = "http://emby.test",
                serverName = "Living Room",
                serverId = "server-1",
                sessionId = "session-1",
                userId = "user-1",
                userName = "Alice",
                accessToken = "access-token",
                deviceId = "device-1",
            ),
            deviceId = "device-1",
        )
        val host = SettingsControllerHost()
        val scopeInstance = unconfinedTestScope()
        var nowMs: Long = 1_000L
        private val cache = TtlCache<String, Any>(clock = { nowMs })
        val repository = SettingsRepository(
            api = api,
            cache = cache,
            limiter = NetworkRequestLimiter(),
            sessionProvider = sessionStore,
            clock = { nowMs },
        )

        fun controller(
            networkProvider: NetworkTypeProvider = NetworkTypeProvider.NONE,
            networkIoDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
            localIpv4Provider: () -> String = { "192.168.1.50" },
        ): SystemInfoController = SystemInfoController(
            scope = scopeInstance,
            settingsRepository = repository,
            sessionProvider = sessionStore,
            networkTypeProvider = networkProvider,
            clock = { nowMs },
            state = host.state,
            updateState = host.updateState,
            networkIoDispatcher = networkIoDispatcher,
            localIpv4Provider = localIpv4Provider,
        )

        fun close() {
            scopeInstance.cancel()
        }
    }

    @Test
    fun systemInfo_cachedLoadSkipsSecondRequest_andFailureNeedsManualRetry() = runBlocking {
        val fixture = Fixture()
        var calls = 0
        fixture.api.onSystemInfo = {
            calls += 1
            SystemInfoDto(
                id = "srv-1",
                serverName = "Living Room",
                version = "4.8.0.0",
                operatingSystem = "Linux",
            )
        }
        val controller = fixture.controller()
        try {
            controller.loadSystemInfoIfNeeded()
            assertEquals("4.8.0.0", fixture.host.current.systemInfo?.version)
            assertFalse(fixture.host.current.isLoadingSystemInfo)
            assertFalse(fixture.host.current.systemInfoFailed)
            assertEquals(1, calls)

            // The 120s repository cache serves repeat loads without another API call.
            controller.loadSystemInfoIfNeeded()
            assertEquals(1, calls)

            fixture.nowMs += 120_001L
            controller.loadSystemInfoIfNeeded()
            assertEquals(2, calls)
        } finally {
            fixture.close()
        }

        val failing = Fixture()
        var failCalls = 0
        failing.api.onSystemInfo = {
            failCalls += 1
            throw IOException("server down")
        }
        val failingController = failing.controller()
        try {
            failingController.loadSystemInfoIfNeeded()
            assertNull(failing.host.current.systemInfo)
            assertTrue(failing.host.current.systemInfoFailed)
            assertFalse(failing.host.current.isLoadingSystemInfo)
            assertEquals(1, failCalls)

            // Failure is not cached and not auto-retried; only the explicit retry asks again.
            assertEquals(1, failCalls)
            failing.api.onSystemInfo = {
                failCalls += 1
                SystemInfoDto(version = "4.9.0.0")
            }
            failingController.retrySystemInfo()
            assertEquals("4.9.0.0", failing.host.current.systemInfo?.version)
            assertFalse(failing.host.current.systemInfoFailed)
            assertFalse(failing.host.current.isLoadingSystemInfo)
            assertEquals(2, failCalls)
        } finally {
            failing.close()
        }
    }

    @Test
    fun currentUser_loadsOncePerUser_failureRequiresExplicitRetry() = runBlocking {
        val fixture = Fixture()
        var calls = 0
        fixture.api.onUserInfo = { userId ->
            calls += 1
            UserDto(
                id = userId,
                name = "Alice",
                policy = UserPolicyDto(isAdministrator = true),
            )
        }
        val controller = fixture.controller()
        try {
            controller.loadCurrentUserIfNeeded()
            assertEquals(1, calls)
            assertEquals("Alice", fixture.host.current.userName)
            assertTrue(fixture.host.current.isAdmin)
            assertFalse(fixture.host.current.isLoadingUser)
            assertFalse(fixture.host.current.userLoadFailed)

            // Same userId within the page lifetime: marker blocks a second GET.
            controller.loadCurrentUserIfNeeded()
            assertEquals(1, calls)
            controller.loadCurrentUserIfNeeded("")
            assertEquals(1, calls)
        } finally {
            fixture.close()
        }

        val failing = Fixture()
        var failCalls = 0
        var shouldFail = true
        failing.api.onUserInfo = { userId ->
            failCalls += 1
            if (shouldFail) throw IOException("user lookup failed")
            UserDto(id = userId, name = "Alice")
        }
        val failingController = failing.controller()
        try {
            failingController.loadCurrentUserIfNeeded()
            assertTrue(failing.host.current.userLoadFailed)
            assertFalse(failing.host.current.isLoadingUser)
            assertEquals(1, failCalls)

            // Marker survives failure: another plain load does not retry automatically.
            failingController.loadCurrentUserIfNeeded()
            assertEquals(1, failCalls)

            shouldFail = false
            failingController.retryUserLoad()
            assertEquals(2, failCalls)
            assertFalse(failing.host.current.userLoadFailed)
            assertEquals("Alice", failing.host.current.userName)
        } finally {
            failing.close()
        }
    }

    @Test
    fun currentUser_blankUserNameFallsBackToSessionName() = runBlocking {
        val fixture = Fixture()
        fixture.host.update { it.copy(userName = "SessionName") }
        fixture.api.onUserInfo = { userId -> UserDto(id = userId, name = "") }
        val controller = fixture.controller()
        try {
            controller.loadCurrentUserIfNeeded()
            assertEquals("SessionName", fixture.host.current.userName)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun testConnection_measuresLatency_respectsCooldown_andClassifiesErrors() = runBlocking {
        val fixture = Fixture()
        var pingCalls = 0
        fixture.api.onPing = {
            pingCalls += 1
            fixture.nowMs += 42L
            Response.success(200, "PONG".toResponseBody("text/plain".toMediaType()))
        }
        val controller = fixture.controller()
        try {
            controller.testConnection()
            assertEquals(1, pingCalls)
            assertEquals("42", fixture.host.current.connectionTestResult)
            assertFalse(fixture.host.current.connectionTestFailed)
            assertNull(fixture.host.current.connectionTestError)
            assertFalse(fixture.host.current.connectionTestInProgress)

            // 42ms after the accepted press: inside the 2s cooldown, so ignored.
            controller.testConnection()
            assertEquals(1, pingCalls)
            assertEquals("42", fixture.host.current.connectionTestResult)

            // 1999ms after the accepted press: still inside the cooldown.
            fixture.nowMs = 2_999L
            controller.testConnection()
            assertEquals(1, pingCalls)

            // Exactly 2s after the accepted press: accepted again.
            fixture.nowMs = 3_000L
            controller.testConnection()
            assertEquals(2, pingCalls)
            assertEquals("42", fixture.host.current.connectionTestResult)
        } finally {
            fixture.close()
        }

        val failing = Fixture()
        failing.api.onPing = { throw SocketTimeoutException("timeout") }
        val failingController = failing.controller()
        try {
            failingController.testConnection()
            assertTrue(failing.host.current.connectionTestFailed)
            assertEquals(TransportErrorCategory.TIMEOUT, failing.host.current.connectionTestError)
            assertEquals("", failing.host.current.connectionTestResult)
            assertFalse(failing.host.current.connectionTestInProgress)
        } finally {
            failing.close()
        }
    }

    @Test
    fun testConnection_cancellation_resetsInFlightLockAndProgressState() = runBlocking {
        val fixture = Fixture()
        var calls = 0
        fixture.api.onPing = {
            calls += 1
            if (calls == 1) throw kotlinx.coroutines.CancellationException("cancelled")
            Response.success(200, "PONG".toResponseBody("text/plain".toMediaType()))
        }
        val controller = fixture.controller()
        try {
            controller.testConnection()
            assertEquals(1, calls)
            assertFalse(fixture.host.current.connectionTestInProgress)

            fixture.nowMs += 3_000L
            controller.testConnection()
            assertEquals(2, calls)
            assertFalse(fixture.host.current.connectionTestInProgress)
            assertFalse(fixture.host.current.connectionTestFailed)
            assertNull(fixture.host.current.connectionTestError)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun refreshNetworkInfo_mapsTransportStatesAndLocalIp() = runBlocking {
        val fixture = Fixture()
        val provider = FakeNetworkProvider()
        val controller = fixture.controller(
            networkProvider = provider,
            localIpv4Provider = { "192.168.1.50" },
        )
        try {
            controller.refreshNetworkInfo()
            assertEquals("wifi", fixture.host.current.networkLabel)
            assertEquals("192.168.1.50", fixture.host.current.localIp)

            provider.connected = false
            controller.refreshNetworkInfo()
            assertEquals("none", fixture.host.current.networkLabel)

            provider.connected = true
            provider.validated = false
            controller.refreshNetworkInfo()
            assertEquals("no_internet", fixture.host.current.networkLabel)

            provider.validated = true
            provider.label = "ethernet"
            controller.refreshNetworkInfo()
            assertEquals("ethernet", fixture.host.current.networkLabel)

            provider.label = "none"
            controller.refreshNetworkInfo()
            assertEquals("none", fixture.host.current.networkLabel)

            assertEquals(
                "no_internet",
                networkDisplayLabel("wifi", connected = true, validated = false),
            )
            assertEquals("none", networkDisplayLabel("none", connected = false, validated = false))
            assertEquals("wifi", networkDisplayLabel("wifi", connected = true, validated = true))
        } finally {
            fixture.close()
        }
    }
}
