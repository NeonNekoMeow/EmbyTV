package com.neko.tv.feature.settings

import com.neko.tv.core.common.WallClock
import com.neko.tv.core.trakt.FakeTraktDataSource
import com.neko.tv.core.trakt.TraktAccount
import com.neko.tv.core.trakt.TraktClientCredentials
import com.neko.tv.core.trakt.TraktDataSource
import com.neko.tv.core.trakt.TraktDeviceCode
import com.neko.tv.core.trakt.TraktDeviceCodeResult
import com.neko.tv.core.trakt.TraktStoredSession
import com.neko.tv.core.trakt.TraktTokenPollResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TraktAccountControllerTest {

    private fun controller(
        scope: CoroutineScope,
        host: SettingsControllerHost,
        trakt: TraktDataSource,
        nowMs: () -> Long = { 1_000L },
        textProvider: SettingsTextProvider = SettingsTextProvider.DEFAULT,
    ): TraktAccountController = TraktAccountController(
        scope = scope,
        traktDataSource = trakt,
        wallClock = WallClock { nowMs() },
        textProvider = textProvider,
        state = host.state,
        updateState = host.updateState,
        newToast = host.newToast,
    )

    private fun deviceCode(
        userCode: String = "UC-42",
        expiresInSeconds: Int = 600,
        intervalSeconds: Int = 0,
    ) = TraktDeviceCode(
        deviceCode = "device-1",
        userCode = userCode,
        verificationUrl = "https://auth.trakt.tv/activate",
        expiresInSeconds = expiresInSeconds,
        intervalSeconds = intervalSeconds,
    )

    @Test
    fun observeState_readsLocalStatusAndCollectsScrobbleToggle_withoutTraktRequests() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val trakt = FakeTraktDataSource(
            credentials = TraktClientCredentials("cid", "secret"),
            connected = true,
            initialScrobbleEnabled = false,
        )
        val controller = controller(scope, host, trakt)
        try {
            controller.observeState()
            assertTrue(host.current.traktConfigured)
            assertTrue(host.current.traktConnected)
            assertFalse(host.current.traktScrobbleEnabled)
            assertTrue(trakt.deviceCodeRequests.isEmpty())
            assertTrue(trakt.pollRequests.isEmpty())
            assertEquals(0, trakt.accountCalls)

            controller.setScrobbleEnabled(true)
            assertTrue(host.current.traktScrobbleEnabled)
            assertTrue(trakt.enabledState.value)
            assertTrue(trakt.deviceCodeRequests.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun setScrobbleEnabled_whenDisconnected_isIgnored() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val trakt = FakeTraktDataSource(connected = false, initialScrobbleEnabled = true)
        val controller = controller(scope, host, trakt)
        try {
            controller.observeState()
            assertFalse(host.current.traktConnected)
            assertTrue(host.current.traktScrobbleEnabled)

            controller.setScrobbleEnabled(false)
            assertTrue(host.current.traktScrobbleEnabled)
            assertTrue(trakt.enabledState.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun unconfiguredDialog_isHonest_andNeverRequestsDeviceCode() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val trakt = FakeTraktDataSource(
            credentials = TraktClientCredentials("", ""),
            connected = false,
        )
        val controller = controller(scope, host, trakt)
        try {
            controller.observeState()
            assertFalse(host.current.traktConfigured)

            controller.openDialog()
            assertEquals(SettingsDialog.TraktAuth, host.current.dialog)
            assertFalse(host.current.traktConfigured)
            assertEquals(TraktAuthError.NOT_CONFIGURED, host.current.traktAuth?.error)
            assertFalse(host.current.traktAuth!!.loading)
            assertFalse(host.current.traktAuth!!.hasPendingCode)
            assertTrue(trakt.deviceCodeRequests.isEmpty())
            assertTrue(trakt.pollRequests.isEmpty())

            // Explicit re-request still reports NOT_CONFIGURED without device-code calls.
            controller.startDeviceAuth()
            assertEquals(TraktAuthError.NOT_CONFIGURED, host.current.traktAuth?.error)
            assertTrue(trakt.deviceCodeRequests.isEmpty())

            controller.dismissDialog()
            assertNull(host.current.dialog)
            assertNull(host.current.traktAuth)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun deviceCodeFlow_pollsOnInterval_thenSuccessConnectsAndLoadsAccount() = runTest {
        val trakt = FakeTraktDataSource(
            connected = false,
            deviceCodeResult = TraktDeviceCodeResult.Success(
                deviceCode(expiresInSeconds = 35, intervalSeconds = 10),
            ),
        )
        trakt.pollResults.add(TraktTokenPollResult.Pending)
        trakt.pollResults.add(TraktTokenPollResult.Pending)
        trakt.pollResults.add(
            TraktTokenPollResult.Success(
                TraktStoredSession("access-1", "refresh-1", 1_000L, 2_000L),
            ),
        )
        trakt.accountResult = TraktAccount(
            username = "alice",
            displayName = "Alice",
            avatarUrl = "https://img.test/a.png",
        )
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val host = SettingsControllerHost()
        val controller = controller(scope, host, trakt, nowMs = { 1_000L })

        controller.observeState()
        runCurrent()
        assertTrue(host.current.traktConfigured)
        assertFalse(host.current.traktConnected)

        controller.openDialog()
        assertEquals(SettingsDialog.TraktAuth, host.current.dialog)
        assertTrue(host.current.traktAuth!!.loading)
        runCurrent()

        val pendingAuth = host.current.traktAuth!!
        assertFalse(pendingAuth.loading)
        assertTrue(pendingAuth.hasPendingCode)
        assertEquals("UC-42", pendingAuth.userCode)
        assertEquals("https://auth.trakt.tv/activate", pendingAuth.verificationUrl)
        assertEquals(36_000L, pendingAuth.expiresAtEpochMs)
        assertEquals(1, trakt.deviceCodeRequests.size)
        assertTrue(trakt.pollRequests.isEmpty())

        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(listOf("device-1"), trakt.pollRequests)
        assertTrue(host.current.traktAuth!!.hasPendingCode)
        assertFalse(host.current.traktConnected)

        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(2, trakt.pollRequests.size)
        assertFalse(host.current.traktConnected)

        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(3, trakt.pollRequests.size)
        assertTrue(host.current.traktConnected)
        assertEquals(TraktAuthUiState(), host.current.traktAuth)
        assertEquals(SettingsTextProvider.DEFAULT.traktConnected(), host.current.toast?.text)

        runCurrent()
        assertEquals(1, trakt.accountCalls)
        assertEquals("alice", host.current.traktUsername)
        assertEquals("https://img.test/a.png", host.current.traktAvatarUrl)
        scope.cancel()
    }

    @Test
    fun slowDown_waitsExtraIntervalBeforeNextPoll() = runTest {
        val trakt = FakeTraktDataSource(
            connected = false,
            deviceCodeResult = TraktDeviceCodeResult.Success(
                deviceCode(expiresInSeconds = 600, intervalSeconds = 10),
            ),
        )
        trakt.pollResults.add(TraktTokenPollResult.SlowDown)
        trakt.pollResults.add(TraktTokenPollResult.Success(TraktStoredSession("a", "r", 1, 2)))
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val host = SettingsControllerHost()
        val controller = controller(scope, host, trakt, nowMs = { 1_000L })

        controller.openDialog()
        runCurrent()
        assertEquals(1, trakt.deviceCodeRequests.size)
        assertTrue(trakt.pollRequests.isEmpty())

        // First poll at +10s returns SlowDown; the existing code delays one interval inside the
        // SlowDown branch and then another interval at the top of the poll loop before polling.
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(1, trakt.pollRequests.size)

        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(1, trakt.pollRequests.size)

        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(2, trakt.pollRequests.size)
        assertTrue(host.current.traktConnected)
        scope.cancel()
    }

    @Test
    fun pollTerminalResults_mapToExactErrors_andStopPolling() = runBlocking {
        val cases = listOf(
            TraktTokenPollResult.Denied to TraktAuthError.DENIED,
            TraktTokenPollResult.Expired to TraktAuthError.EXPIRED,
            TraktTokenPollResult.Invalid to TraktAuthError.INVALID,
            TraktTokenPollResult.NotConfigured to TraktAuthError.INVALID,
            TraktTokenPollResult.NetworkError to TraktAuthError.NETWORK,
        )
        cases.forEach { (pollResult, expectedError) ->
            val scope = unconfinedTestScope()
            val host = SettingsControllerHost()
            val trakt = FakeTraktDataSource(
                connected = false,
                deviceCodeResult = TraktDeviceCodeResult.Success(
                    deviceCode(expiresInSeconds = 600, intervalSeconds = 0),
                ),
            )
            trakt.pollResults.add(pollResult)
            val controller = controller(scope, host, trakt)
            try {
                controller.openDialog()
                val auth = host.current.traktAuth!!
                assertEquals(expectedError, auth.error)
                assertFalse(auth.loading)
                assertFalse(auth.hasPendingCode)
                assertFalse(host.current.traktConnected)
                assertEquals(listOf("device-1"), trakt.pollRequests)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun deviceCodeErrors_mapToNetworkOrNotConfigured() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val trakt = FakeTraktDataSource(
            connected = false,
            deviceCodeResult = TraktDeviceCodeResult.NetworkError,
        )
        val controller = controller(scope, host, trakt)
        try {
            controller.openDialog()
            assertEquals(SettingsDialog.TraktAuth, host.current.dialog)
            assertEquals(TraktAuthError.NETWORK, host.current.traktAuth?.error)
            assertFalse(host.current.traktAuth!!.loading)
            assertEquals(1, trakt.deviceCodeRequests.size)
            assertTrue(trakt.pollRequests.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun poll_expiryCheckRunsBeforeNextPoll() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val trakt = FakeTraktDataSource(
            connected = false,
            deviceCodeResult = TraktDeviceCodeResult.Success(
                deviceCode(expiresInSeconds = 0, intervalSeconds = 0),
            ),
        )
        val controller = controller(scope, host, trakt, nowMs = { 5_000L })
        try {
            controller.openDialog()
            assertEquals(TraktAuthError.EXPIRED, host.current.traktAuth?.error)
            assertFalse(host.current.traktConnected)
            assertTrue(trakt.pollRequests.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun dismissDialog_cancelsInFlightPolling() = runTest {
        val trakt = FakeTraktDataSource(
            connected = false,
            deviceCodeResult = TraktDeviceCodeResult.Success(
                deviceCode(expiresInSeconds = 600, intervalSeconds = 10),
            ),
        )
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val host = SettingsControllerHost()
        val controller = controller(scope, host, trakt, nowMs = { 1_000L })

        controller.openDialog()
        runCurrent()
        assertTrue(host.current.traktAuth!!.hasPendingCode)

        controller.dismissDialog()
        assertNull(host.current.dialog)
        assertNull(host.current.traktAuth)

        advanceTimeBy(30_000L)
        runCurrent()
        assertTrue(trakt.pollRequests.isEmpty())
        scope.cancel()
    }

    @Test
    fun connectedDialog_loadsAccountMetadata_andDisconnectClearsWithoutPolling() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val trakt = FakeTraktDataSource(
            credentials = TraktClientCredentials("cid", "secret"),
            connected = true,
            deviceCodeResult = TraktDeviceCodeResult.Success(deviceCode()),
        )
        trakt.accountResult = TraktAccount(
            username = "alice",
            displayName = "Alice",
            avatarUrl = "https://img.test/a.png",
        )
        val controller = controller(scope, host, trakt)
        try {
            controller.observeState()
            controller.openDialog()
            assertEquals(SettingsDialog.TraktAuth, host.current.dialog)
            assertTrue(trakt.deviceCodeRequests.isEmpty())
            assertTrue(trakt.pollRequests.isEmpty())
            assertEquals(1, trakt.accountCalls)
            assertEquals("alice", host.current.traktUsername)
            assertEquals("https://img.test/a.png", host.current.traktAvatarUrl)

            // Re-opening while the dialog is visible does not re-fetch account metadata.
            controller.openDialog()
            assertEquals(1, trakt.accountCalls)

            controller.disconnect()
            assertFalse(host.current.traktConnected)
            assertNull(host.current.dialog)
            assertNull(host.current.traktAuth)
            assertEquals("", host.current.traktUsername)
            assertNull(host.current.traktAvatarUrl)
            assertEquals(SettingsTextProvider.DEFAULT.traktDisconnected(), host.current.toast?.text)
            assertEquals(1, trakt.disconnectCalls)
            assertEquals(true, trakt.lastDisconnectRevoke)
            assertTrue(trakt.deviceCodeRequests.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
