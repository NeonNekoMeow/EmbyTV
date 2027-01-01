package com.neko.tv.core.danmaku

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DanmakuSessionControllerTest {

    private class FakeProvider : DanmakuProvider {
        var searchResults: List<DanmakuMatchCandidate> = emptyList()
        var comments: List<DanmakuComment> = emptyList()
        var searchError: DanmakuError? = null
        var commentError: DanmakuError? = null
        var failCommentsOnce: Boolean = false
        val searchCalls = mutableListOf<Triple<String, Int?, Int?>>()

        override suspend fun search(
            endpoint: DanmakuEndpoint,
            keyword: String,
            seasonNumber: Int?,
            episodeNumber: Int?,
        ): DanmakuResult<List<DanmakuMatchCandidate>> {
            searchCalls.add(Triple(keyword, seasonNumber, episodeNumber))
            searchError?.let { return DanmakuResult.Failure(it) }
            return DanmakuResult.Success(searchResults)
        }

        override suspend fun fetchComments(
            endpoint: DanmakuEndpoint,
            candidate: DanmakuMatchCandidate,
        ): DanmakuResult<List<DanmakuComment>> {
            if (failCommentsOnce) {
                failCommentsOnce = false
                return DanmakuResult.Failure(DanmakuError.NETWORK)
            }
            commentError?.let { return DanmakuResult.Failure(it) }
            return DanmakuResult.Success(comments)
        }
    }

    private fun controller(
        scope: kotlinx.coroutines.CoroutineScope,
        provider: FakeProvider,
        config: DanmakuConfig = DanmakuConfig(
            enabled = true,
            serverUrl = "http://danmaku.test",
        ),
    ): DanmakuSessionController = DanmakuSessionController(
        repository = DanmakuRepository(
            provider = provider,
            cache = InMemoryDanmakuCacheStore(),
            configStore = InMemoryDanmakuConfigStore(config),
        ),
        configStore = InMemoryDanmakuConfigStore(config),
        scope = scope,
    )

    private fun item() = DanmakuItemRequest(
        itemId = "ep-1",
        keyword = "Show",
        seasonNumber = 1,
        episodeNumber = 2,
    )

    @Test
    fun singleResult_autoLoadsComments() = runTest {
        val provider = FakeProvider().apply {
            searchResults = listOf(DanmakuMatchCandidate("c1", "Show", 1, 2))
            comments = listOf(DanmakuComment(1, 1000, "hello"))
        }
        val controller = controller(backgroundScope, provider)
        advanceUntilIdle()
        controller.onPlaybackItem(item())
        advanceUntilIdle()
        assertEquals(DanmakuLoadState.READY, controller.state.value.loadState)
        assertEquals(1, controller.state.value.comments.size)
        assertEquals("c1", controller.state.value.selectedCandidate?.id)
        assertEquals(Triple("Show", 1, 2), provider.searchCalls.single())

        // Switching back to the same item must not re-search.
        controller.onPlaybackItem(item())
        advanceUntilIdle()
        assertEquals(1, provider.searchCalls.size)
    }

    @Test
    fun multipleResults_needsSelectionAndManualDialogOpens() = runTest {
        val provider = FakeProvider().apply {
            searchResults = listOf(
                DanmakuMatchCandidate("c1", "Show A", 1, 2),
                DanmakuMatchCandidate("c2", "Show B", 1, 2),
            )
            comments = listOf(DanmakuComment(2, 500, "chosen"))
        }
        val controller = controller(backgroundScope, provider)
        advanceUntilIdle()
        controller.onPlaybackItem(item())
        advanceUntilIdle()
        val state = controller.state.value
        assertEquals(DanmakuLoadState.NEEDS_SELECTION, state.loadState)
        assertEquals(2, state.candidates.size)
        assertTrue(state.manualSearch.open)
        assertEquals(2, state.manualSearch.results.size)
        assertTrue(state.comments.isEmpty())

        controller.selectManualCandidate(state.manualSearch.results[1])
        advanceUntilIdle()
        assertEquals(DanmakuLoadState.READY, controller.state.value.loadState)
        assertEquals("c2", controller.state.value.selectedCandidate?.id)
        assertEquals("chosen", controller.state.value.comments.single().text)
        assertFalse(controller.state.value.manualSearch.open)
    }

    @Test
    fun emptySearch_entersEmpty_andManualSearchCanSucceed() = runTest {
        val provider = FakeProvider()
        val controller = controller(backgroundScope, provider)
        advanceUntilIdle()
        controller.onPlaybackItem(item())
        advanceUntilIdle()
        assertEquals(DanmakuLoadState.EMPTY, controller.state.value.loadState)

        controller.openManualSearch()
        controller.updateManualQuery("Other Title")
        controller.updateManualSeason("2")
        controller.updateManualEpisode("5")
        provider.searchResults = listOf(DanmakuMatchCandidate("m1", "Other", 2, 5))
        provider.comments = listOf(DanmakuComment(1, 100, "manual"))
        controller.searchManual()
        advanceUntilIdle()
        assertTrue(controller.state.value.manualSearch.open)
        assertEquals(1, controller.state.value.manualSearch.results.size)

        controller.selectManualCandidate(controller.state.value.manualSearch.results.single())
        advanceUntilIdle()
        assertEquals(DanmakuLoadState.READY, controller.state.value.loadState)
        assertEquals("manual", controller.state.value.comments.single().text)
        assertEquals(Triple("Other Title", 2, 5), provider.searchCalls.last())
    }

    @Test
    fun failure_retriesManually_onlyAfterUserAction() = runTest {
        val provider = FakeProvider().apply {
            searchResults = listOf(DanmakuMatchCandidate("c1", "Show", 1, 2))
            comments = listOf(DanmakuComment(1, 100, "ok"))
            failCommentsOnce = true
        }
        val controller = controller(backgroundScope, provider)
        advanceUntilIdle()
        controller.onPlaybackItem(item())
        advanceUntilIdle()
        assertEquals(DanmakuLoadState.ERROR, controller.state.value.loadState)
        assertEquals(DanmakuError.NETWORK, controller.state.value.error)
        assertEquals(1, provider.searchCalls.size)

        controller.retry()
        advanceUntilIdle()
        assertEquals(DanmakuLoadState.READY, controller.state.value.loadState)
        assertEquals(1, controller.state.value.comments.size)
    }

    @Test
    fun disabledOrUnconfigured_doesNotSearch_andEnablingLaterSearches() = runTest {
        val provider = FakeProvider().apply {
            searchResults = listOf(DanmakuMatchCandidate("c1", "Show"))
            comments = listOf(DanmakuComment(1, 100, "ok"))
        }
        val store = InMemoryDanmakuConfigStore(DanmakuConfig(enabled = false, serverUrl = "http://x"))
        val repository = DanmakuRepository(provider, InMemoryDanmakuCacheStore(), store)
        val controller = DanmakuSessionController(repository, store, backgroundScope)
        advanceUntilIdle()
        controller.onPlaybackItem(item())
        advanceUntilIdle()
        assertTrue(provider.searchCalls.isEmpty())
        assertEquals(DanmakuLoadState.IDLE, controller.state.value.loadState)

        controller.setEnabled(true)
        advanceUntilIdle()
        assertEquals(1, provider.searchCalls.size)
        assertEquals(DanmakuLoadState.READY, controller.state.value.loadState)
    }
}
