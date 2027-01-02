package com.neko.tv.feature.settings

import com.neko.tv.core.danmaku.DanmakuCacheStore
import com.neko.tv.core.danmaku.DanmakuComment
import com.neko.tv.core.danmaku.DanmakuConfig
import com.neko.tv.core.danmaku.DanmakuConfigStore
import com.neko.tv.core.danmaku.DanmakuDisplayArea
import com.neko.tv.core.danmaku.DanmakuModeFilter
import com.neko.tv.core.danmaku.DanmakuRepository
import com.neko.tv.core.danmaku.InMemoryDanmakuConfigStore
import com.neko.tv.core.danmaku.NoOpDanmakuProvider
import java.io.IOException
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

class DanmakuConfigControllerTest {

    private class RecordingCacheStore(
        var onClear: suspend () -> Unit = {},
    ) : DanmakuCacheStore {
        var clearCalls = 0

        override suspend fun get(
            itemId: String,
            candidateId: String,
            serverUrl: String,
            source: String?,
        ): List<DanmakuComment>? = null

        override suspend fun put(
            itemId: String,
            candidateId: String,
            comments: List<DanmakuComment>,
            serverUrl: String,
            source: String?,
        ) = Unit

        override suspend fun clear() {
            clearCalls += 1
            onClear()
        }
    }

    private fun controller(
        scope: CoroutineScope,
        host: SettingsControllerHost,
        configStore: DanmakuConfigStore,
        cacheStore: DanmakuCacheStore = RecordingCacheStore(),
    ): DanmakuConfigController = DanmakuConfigController(
        scope = scope,
        danmakuConfigStore = configStore,
        danmakuRepository = DanmakuRepository(
            provider = NoOpDanmakuProvider,
            cache = cacheStore,
            configStore = configStore,
        ),
        textProvider = SettingsTextProvider.DEFAULT,
        state = host.state,
        updateState = host.updateState,
        newToast = host.newToast,
    )

    @Test
    fun collectConfig_mirrorsStore_andSetEnabledWritesStore() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val configStore = InMemoryDanmakuConfigStore(DanmakuConfig(enabled = false))
        val controller = controller(scope, host, configStore)
        try {
            controller.collectConfig()
            assertEquals(configStore.config.value, host.current.danmakuConfig)
            assertFalse(host.current.danmakuConfig.enabled)

            controller.setEnabled(true)
            assertTrue(configStore.config.value.enabled)
            assertTrue(host.current.danmakuConfig.enabled)

            configStore.update { it.copy(serverUrl = "http://danmaku.test") }
            assertEquals("http://danmaku.test", host.current.danmakuConfig.serverUrl)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun applyOption_mapsEveryKey_andClampsRanges() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val configStore = InMemoryDanmakuConfigStore()
        val controller = controller(scope, host, configStore)
        try {
            controller.applyOption("danmaku/area", "half")
            assertEquals(DanmakuDisplayArea.HALF, configStore.config.value.displayArea)
            controller.applyOption("danmaku/area", "quarter")
            assertEquals(DanmakuDisplayArea.QUARTER, configStore.config.value.displayArea)
            controller.applyOption("danmaku/area", "unknown")
            assertEquals(DanmakuDisplayArea.FULL, configStore.config.value.displayArea)

            controller.applyOption("danmaku/opacity", "5")
            assertEquals(20, configStore.config.value.opacityPercent)
            controller.applyOption("danmaku/opacity", "150")
            assertEquals(100, configStore.config.value.opacityPercent)
            controller.applyOption("danmaku/opacity", "55")
            assertEquals(55, configStore.config.value.opacityPercent)
            controller.applyOption("danmaku/opacity", "not-a-number")
            assertEquals(55, configStore.config.value.opacityPercent)

            controller.applyOption("danmaku/font_size", "10")
            assertEquals(50, configStore.config.value.fontSizePercent)
            controller.applyOption("danmaku/font_size", "300")
            assertEquals(200, configStore.config.value.fontSizePercent)
            controller.applyOption("danmaku/font_size", "120")
            assertEquals(120, configStore.config.value.fontSizePercent)

            controller.applyOption("danmaku/speed", "10")
            assertEquals(50, configStore.config.value.speedPercent)
            controller.applyOption("danmaku/speed", "250")
            assertEquals(200, configStore.config.value.speedPercent)
            controller.applyOption("danmaku/speed", "75")
            assertEquals(75, configStore.config.value.speedPercent)

            controller.applyOption("danmaku/density", "1")
            assertEquals(25, configStore.config.value.densityPercent)
            controller.applyOption("danmaku/density", "999")
            assertEquals(200, configStore.config.value.densityPercent)
            controller.applyOption("danmaku/density", "150")
            assertEquals(150, configStore.config.value.densityPercent)

            controller.applyOption("danmaku/mode", "top")
            assertEquals(DanmakuModeFilter.TOP_ONLY, configStore.config.value.modeFilter)
            controller.applyOption("danmaku/mode", "bogus")
            assertEquals(DanmakuModeFilter.ALL, configStore.config.value.modeFilter)

            controller.applyOption("danmaku/offset", "-9999")
            assertEquals(-5000, configStore.config.value.timeOffsetMs)
            controller.applyOption("danmaku/offset", "9999")
            assertEquals(5000, configStore.config.value.timeOffsetMs)
            controller.applyOption("danmaku/offset", "1234")
            assertEquals(1234, configStore.config.value.timeOffsetMs)
            controller.applyOption("danmaku/offset", "bad")
            assertEquals(1234, configStore.config.value.timeOffsetMs)

            val beforeUnknown = configStore.config.value
            controller.applyOption("danmaku/unknown", "value")
            assertEquals(beforeUnknown, configStore.config.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun openEditor_prefillsFormattedFields_andEditorUpdatesTruncateAndClearError() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val configStore = InMemoryDanmakuConfigStore(
            DanmakuConfig(
                enabled = true,
                serverUrl = "http://danmaku.test",
                apiToken = "token-1",
                blockedKeywords = listOf("spoiler", "foo"),
                blockedColors = listOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt()),
                blockedUsers = listOf("user-a", "user-b"),
                blockedRegexes = listOf("a.*", "b+"),
            ),
        )
        val controller = controller(scope, host, configStore)
        try {
            // Editor updates are ignored before the editor is open.
            controller.updateUrl("ignored")
            assertNull(host.current.danmakuEditor)
            assertNull(host.current.dialog)

            controller.openEditor()
            assertEquals(SettingsDialog.DanmakuEditor, host.current.dialog)
            val editor = host.current.danmakuEditor!!
            assertEquals("http://danmaku.test", editor.serverUrl)
            assertEquals("token-1", editor.apiToken)
            assertEquals("spoiler, foo", editor.blockedKeywords)
            assertEquals("#FF0000, #00FF00", editor.blockedColors)
            assertEquals("user-a\nuser-b", editor.blockedUsers)
            assertEquals("a.*\nb+", editor.blockedRegexes)
            assertFalse(editor.tokenVisible)
            assertNull(editor.error)

            controller.updateUrl("x".repeat(400))
            assertEquals(300, host.current.danmakuEditor!!.serverUrl.length)
            controller.updateToken("t".repeat(400))
            assertEquals(300, host.current.danmakuEditor!!.apiToken.length)
            controller.updateBlockedKeywords("k".repeat(1300))
            assertEquals(1200, host.current.danmakuEditor!!.blockedKeywords.length)
            controller.updateBlockedColors("c".repeat(700))
            assertEquals(600, host.current.danmakuEditor!!.blockedColors.length)
            controller.updateBlockedUsers("u".repeat(1300))
            assertEquals(1200, host.current.danmakuEditor!!.blockedUsers.length)
            controller.updateBlockedRegexes("r".repeat(2500))
            assertEquals(2400, host.current.danmakuEditor!!.blockedRegexes.length)
            controller.toggleTokenVisibility()
            assertTrue(host.current.danmakuEditor!!.tokenVisible)
            controller.toggleTokenVisibility()
            assertFalse(host.current.danmakuEditor!!.tokenVisible)

            controller.dismissEditor()
            assertNull(host.current.dialog)
            assertNull(host.current.danmakuEditor)

            controller.openEditor()
            assertEquals("http://danmaku.test", host.current.danmakuEditor!!.serverUrl)
            controller.dismissEditor()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun saveEditor_invalidUrl_setsErrorAndLeavesStoreAndCacheUntouched() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val configStore = InMemoryDanmakuConfigStore(
            DanmakuConfig(serverUrl = "http://old-danmaku.test"),
        )
        val cacheStore = RecordingCacheStore()
        val controller = controller(scope, host, configStore, cacheStore)
        try {
            controller.openEditor()
            controller.updateUrl("ftp://bad-danmaku.test")
            controller.saveEditor()

            assertEquals(DanmakuEditorError.INVALID_URL, host.current.danmakuEditor?.error)
            assertEquals(SettingsDialog.DanmakuEditor, host.current.dialog)
            assertEquals("http://old-danmaku.test", configStore.config.value.serverUrl)
            assertEquals(0, cacheStore.clearCalls)
            assertNull(host.current.toast)

            controller.updateUrl("not a url")
            controller.saveEditor()
            assertEquals(DanmakuEditorError.INVALID_URL, host.current.danmakuEditor?.error)
            assertEquals("http://old-danmaku.test", configStore.config.value.serverUrl)
            assertEquals(0, cacheStore.clearCalls)

            // Editing the URL clears the previous inline error.
            controller.updateUrl("http://good.test")
            assertNull(host.current.danmakuEditor?.error)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun saveEditor_valid_trimsParses_clearsCacheOnlyOnEndpointChange_andToasts() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val configStore = InMemoryDanmakuConfigStore(
            DanmakuConfig(serverUrl = "http://old-danmaku.test", apiToken = "old-token"),
        )
        val cacheStore = RecordingCacheStore()
        val controller = controller(scope, host, configStore, cacheStore)
        try {
            controller.collectConfig()
            controller.openEditor()
            controller.updateUrl("  http://new-danmaku.test/  ")
            controller.updateToken("  new-token  ")
            controller.updateBlockedKeywords("spoiler, spoiler, foo，bar")
            controller.updateBlockedColors("#FF0000, invalid, #00FF00")
            controller.updateBlockedUsers("user-a\nuser-b\nuser-a")
            controller.updateBlockedRegexes("a.*\n" + "r".repeat(120))
            controller.saveEditor()

            assertEquals(1, cacheStore.clearCalls)
            val saved = configStore.config.value
            assertEquals("http://new-danmaku.test", saved.serverUrl)
            assertEquals("new-token", saved.apiToken)
            assertEquals(listOf("spoiler", "foo", "bar"), saved.blockedKeywords)
            assertEquals(
                listOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt()),
                saved.blockedColors,
            )
            assertEquals(listOf("user-a", "user-b"), saved.blockedUsers)
            assertEquals(listOf("a.*"), saved.blockedRegexes)
            assertNull(host.current.dialog)
            assertNull(host.current.danmakuEditor)
            val firstToast = host.current.toast!!
            assertEquals("Saved", firstToast.text)

            // Saving an unchanged endpoint does not clear the cache again.
            controller.openEditor()
            controller.updateUrl("http://new-danmaku.test/")
            controller.saveEditor()
            assertEquals(1, cacheStore.clearCalls)
            assertNull(host.current.dialog)
            assertTrue(host.current.toast!!.id > firstToast.id)

            // Token change counts as an endpoint change and clears stale cache once.
            controller.openEditor()
            controller.updateToken("another-token")
            controller.saveEditor()
            assertEquals(2, cacheStore.clearCalls)
            assertEquals("another-token", configStore.config.value.apiToken)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun saveEditor_waitsForCacheClear_beforePublishingNewConfiguration() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val configStore = InMemoryDanmakuConfigStore(
            DanmakuConfig(serverUrl = "http://old-danmaku.test"),
        )
        val clearStarted = CompletableDeferred<Unit>()
        val clearGate = CompletableDeferred<Unit>()
        val cacheStore = RecordingCacheStore {
            clearStarted.complete(Unit)
            clearGate.await()
        }
        val controller = controller(scope, host, configStore, cacheStore)
        try {
            controller.collectConfig()
            controller.openEditor()
            controller.updateUrl("http://new-danmaku.test")
            controller.saveEditor()

            assertTrue(clearStarted.isCompleted)
            assertEquals(1, cacheStore.clearCalls)
            assertEquals("http://old-danmaku.test", configStore.config.value.serverUrl)
            assertNotNull(host.current.dialog)

            clearGate.complete(Unit)
            assertEquals("http://new-danmaku.test", configStore.config.value.serverUrl)
            assertNull(host.current.dialog)
            assertNull(host.current.danmakuEditor)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun saveEditor_cacheClearFailure_doesNotBlockSavingConfiguration() = runBlocking {
        val scope = unconfinedTestScope()
        val host = SettingsControllerHost()
        val configStore = InMemoryDanmakuConfigStore(
            DanmakuConfig(serverUrl = "http://old-danmaku.test"),
        )
        val cacheStore = RecordingCacheStore { throw IOException("cache failure") }
        val controller = controller(scope, host, configStore, cacheStore)
        try {
            controller.collectConfig()
            controller.openEditor()
            controller.updateUrl("http://new-danmaku.test")
            controller.saveEditor()

            assertEquals(1, cacheStore.clearCalls)
            assertEquals("http://new-danmaku.test", configStore.config.value.serverUrl)
            assertNull(host.current.dialog)
            assertEquals("Saved", host.current.toast?.text)
        } finally {
            scope.cancel()
        }
    }
}
