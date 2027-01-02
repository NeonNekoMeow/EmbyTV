package com.neko.tv.feature.settings

import com.neko.tv.core.datastore.AuthSession
import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.network.ItemsResultDto
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.core.settings.ClearHistoryResult
import com.neko.tv.core.settings.SettingsRepository
import com.neko.tv.testutil.FakeEmbyApi
import com.neko.tv.testutil.FakeSessionPersistence
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class WatchHistoryControllerTest {

    private fun controller(
        scope: CoroutineScope,
        host: SettingsControllerHost,
        userIdProvider: () -> String = { "user-1" },
        textProvider: SettingsTextProvider = SettingsTextProvider.DEFAULT,
        clearHistory: suspend (String) -> ClearHistoryResult,
    ): WatchHistoryController = WatchHistoryController(
        scope = scope,
        userIdProvider = userIdProvider,
        clearHistory = clearHistory,
        textProvider = textProvider,
        state = host.state,
        updateState = host.updateState,
        newToast = host.newToast,
    )

    @Test
    fun messageMapping_distinguishesAllFailedPartialTruncatedAndSuccess() {
        val text = SettingsTextProvider.DEFAULT
        assertEquals(
            text.clearHistoryAllFailed(),
            clearWatchHistoryMessage(ClearHistoryResult(0, 2, false), text),
        )
        assertEquals(
            text.clearHistoryPartial(3, 2),
            clearWatchHistoryMessage(ClearHistoryResult(3, 2, true), text),
        )
        assertEquals(
            text.clearHistoryTruncated(3),
            clearWatchHistoryMessage(ClearHistoryResult(3, 0, true), text),
        )
        assertEquals(
            text.clearHistory(3),
            clearWatchHistoryMessage(ClearHistoryResult(3, 0, false), text),
        )
        assertEquals(
            text.clearHistoryTruncated(0),
            clearWatchHistoryMessage(ClearHistoryResult(0, 0, true), text),
        )
    }

    @Test
    fun confirmClear_guardsInFlight_andShowsMappedToast() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val controller = controller(scope, host) {
            calls += 1
            gate.await()
            ClearHistoryResult(clearedCount = 5, failedCount = 0, truncated = false)
        }
        try {
            controller.requestClear()
            assertEquals(SettingsDialog.ClearHistoryConfirm, host.current.dialog)

            controller.confirmClear()
            assertEquals(1, calls)
            assertTrue(host.current.isClearingHistory)
            assertEquals(SettingsDialog.ClearHistoryConfirm, host.current.dialog)

            // Repeated confirm, request and dismiss are all ignored while clearing.
            controller.confirmClear()
            assertEquals(1, calls)
            controller.requestClear()
            controller.dismissClear()
            assertEquals(SettingsDialog.ClearHistoryConfirm, host.current.dialog)

            gate.complete(Unit)
            val finished = host.current
            assertFalse(finished.isClearingHistory)
            assertNull(finished.dialog)
            val firstToast = finished.toast!!
            assertEquals("Cleared 5 watch history entries", firstToast.text)

            // In-flight state is released after completion, so a new wipe works.
            controller.requestClear()
            controller.dismissClear()
            assertNull(host.current.dialog)
            controller.requestClear()
            controller.confirmClear()
            assertEquals(2, calls)
            assertFalse(host.current.isClearingHistory)
            assertNull(host.current.dialog)
            assertTrue(host.current.toast!!.id > firstToast.id)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun confirmClear_blankUserId_closesDialogWithoutCalling_andReleasesInFlightGuard() =
        runBlocking {
            val scope = unconfinedTestScope()
            val host = SettingsControllerHost()
            var userId = ""
            var calls = 0
            val controller = controller(
                scope,
                host,
                userIdProvider = { userId },
                clearHistory = {
                    calls += 1
                    ClearHistoryResult(clearedCount = 1, failedCount = 0, truncated = false)
                },
            )
            try {
                controller.requestClear()
                controller.confirmClear()
                assertEquals(0, calls)
                assertNull(host.current.dialog)
                assertFalse(host.current.isClearingHistory)
                assertNull(host.current.toast)

                userId = "user-1"
                controller.requestClear()
                controller.confirmClear()
                assertEquals(1, calls)
                assertNull(host.current.dialog)
                assertEquals("Cleared 1 watch history entries", host.current.toast?.text)
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun confirmClear_failureShowsAllFailedToast_withoutLeakingExceptionText() = runBlocking {
        DiagnosticLog.clear()
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val controller = controller(scope, host) {
            throw IOException("disk failure token=secret-history-token")
        }
        try {
            controller.requestClear()
            controller.confirmClear()
            assertFalse(host.current.isClearingHistory)
            assertNull(host.current.dialog)
            assertEquals(
                SettingsTextProvider.DEFAULT.clearHistoryAllFailed(),
                host.current.toast?.text,
            )
            val logged = DiagnosticLog.snapshot().joinToString("\n") { it.message }
            assertTrue(logged.contains("Clear history failed: IOException"))
            assertFalse(logged.contains("secret-history-token"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun confirmClear_doesNotSwallowCancellation_andStillReleasesInFlightGuard() = runBlocking {
        DiagnosticLog.clear()
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        var calls = 0
        val controller = controller(scope, host) {
            calls += 1
            throw CancellationException("left the screen")
        }
        try {
            controller.requestClear()
            controller.confirmClear()
            assertEquals(1, calls)
            // Cancellation propagates before result/error state updates; no failed toast is shown.
            assertTrue(host.current.isClearingHistory)
            assertEquals(SettingsDialog.ClearHistoryConfirm, host.current.dialog)
            assertNull(host.current.toast)
            assertTrue(
                DiagnosticLog.snapshot().none { it.message.contains("Clear history failed") },
            )

            // The finally block still released the in-flight lock.
            host.update { it.copy(isClearingHistory = false) }
            controller.confirmClear()
            assertEquals(2, calls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun confirmClear_realRepository_paginatesAndCountsPerItemFailures() = runBlocking {
        val api = FakeEmbyApi()
        val firstPage = (1..200).map { index ->
            MediaItemDto(id = "item-$index", name = "Item $index", type = "Movie")
        }
        val secondPage = listOf(
            MediaItemDto(id = "item-201", name = "Item 201", type = "Movie"),
        )
        val pageStarts = mutableListOf<Int>()
        api.onPlayedItems = { userId, startIndex, limit ->
            assertEquals("user-1", userId)
            assertEquals(200, limit)
            pageStarts += startIndex
            if (startIndex == 0) {
                ItemsResultDto(items = firstPage, totalRecordCount = 201)
            } else {
                ItemsResultDto(items = secondPage, totalRecordCount = 201)
            }
        }
        val deleteCalls = mutableListOf<String>()
        api.onMarkUnplayed = { _, itemId ->
            deleteCalls += itemId
            if (itemId == "item-3" || itemId == "item-201") {
                throw IOException("delete failed")
            }
            Response.success(Unit)
        }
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
        val repository = SettingsRepository(
            api = api,
            cache = TtlCache(),
            limiter = NetworkRequestLimiter(),
            sessionProvider = sessionStore,
        )
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val controller = controller(scope, host) { userId ->
            repository.clearWatchHistory(userId)
        }
        try {
            controller.requestClear()
            controller.confirmClear()

            assertEquals(listOf(0, 200), pageStarts)
            assertEquals(201, deleteCalls.size)
            assertEquals("item-1", deleteCalls.first())
            assertEquals("item-201", deleteCalls.last())
            assertFalse(host.current.isClearingHistory)
            assertNull(host.current.dialog)
            assertEquals(
                SettingsTextProvider.DEFAULT.clearHistoryPartial(199, 2),
                host.current.toast?.text,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun confirmClear_truncatedResult_showsTruncatedToast() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val controller = controller(scope, host) {
            ClearHistoryResult(clearedCount = 120, failedCount = 0, truncated = true)
        }
        try {
            controller.requestClear()
            controller.confirmClear()
            assertNotNull(host.current.toast)
            assertEquals(
                SettingsTextProvider.DEFAULT.clearHistoryTruncated(120),
                host.current.toast?.text,
            )
        } finally {
            scope.cancel()
        }
    }
}
