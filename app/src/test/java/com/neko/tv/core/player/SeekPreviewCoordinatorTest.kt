package com.neko.tv.core.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SeekPreviewCoordinatorTest {

    private class FakeSeekSource(
        private val result: SeekPreviewThumbnailSet?,
    ) : SeekPreviewSource {
        val calls = mutableListOf<Pair<String, String?>>()

        override suspend fun loadThumbnailSet(
            itemId: String,
            mediaSourceId: String?,
        ): SeekPreviewThumbnailSet? {
            calls += itemId to mediaSourceId
            return result
        }
    }

    private fun plan(itemId: String = "movie-1", mediaSourceId: String = "source-1") =
        PlaybackSessionPlan(
            itemId = itemId,
            userId = "user-1",
            serverUrl = "http://emby.invalid",
            itemTitle = "Movie",
            streamUrl = "http://emby.invalid/Videos/$itemId/stream.mkv?Static=true",
            isDirectPlay = true,
            playSessionId = "ps-1",
            mediaSourceId = mediaSourceId,
        )

    private fun buildCoordinator(
        scope: CoroutineScope,
        source: SeekPreviewSource,
        state: MutableStateFlow<PlayerSessionState>,
    ) = SeekPreviewCoordinator(
        scope = scope,
        source = source,
        state = state,
        isDestroyed = { false },
    )

    @Test
    fun request_loadsThumbnailSetOnce_andResolvesClosestFrameUrl() = runTest {
        val source = FakeSeekSource(
            SeekPreviewThumbnailSet(
                aspectRatio = 2f,
                thumbnails = listOf(
                    SeekPreviewThumbnail(0L, "zero"),
                    SeekPreviewThumbnail(100_000_000L, "ten"),
                ),
            ),
        )
        val state = MutableStateFlow(
            PlayerSessionState(plan = plan(), seekPreviewMs = 5_000L, durationMs = 60_000L),
        )
        val coordinator = buildCoordinator(backgroundScope, source, state)

        coordinator.request(5_000L)
        runCurrent()
        assertEquals(1, source.calls.size)
        assertEquals("movie-1" to "source-1", source.calls.single())
        val firstUrl = state.value.seekPreviewImageUrl
        assertNotNull(firstUrl)
        assertTrue(firstUrl!!.contains("PositionTicks=0"))
        assertEquals(2f, state.value.seekPreviewImageAspectRatio, 0.0001f)

        coordinator.request(12_000L)
        runCurrent()
        assertEquals(1, source.calls.size)
        val secondUrl = state.value.seekPreviewImageUrl
        assertNotNull(secondUrl)
        assertTrue(secondUrl!!.contains("PositionTicks=100000000"))
    }

    @Test
    fun failedLoad_isRememberedWithoutRetry_andClearsStalePreviewUrl() = runTest {
        val source = FakeSeekSource(null)
        val state = MutableStateFlow(
            PlayerSessionState(
                plan = plan(),
                seekPreviewMs = 1_000L,
                seekPreviewImageUrl = "http://stale-preview",
            ),
        )
        val coordinator = buildCoordinator(backgroundScope, source, state)

        coordinator.request(1_000L)
        runCurrent()
        assertEquals(1, source.calls.size)
        assertNull(state.value.seekPreviewImageUrl)

        coordinator.request(2_000L)
        runCurrent()
        assertEquals(1, source.calls.size)
    }

    @Test
    fun reset_clearsFailureMemory_andAllowsReload() = runTest {
        val source = FakeSeekSource(null)
        val state = MutableStateFlow(
            PlayerSessionState(plan = plan(), seekPreviewMs = 0L),
        )
        val coordinator = buildCoordinator(backgroundScope, source, state)

        coordinator.request(0L)
        runCurrent()
        assertEquals(1, source.calls.size)

        coordinator.reset()
        coordinator.request(0L)
        runCurrent()
        assertEquals(2, source.calls.size)
    }

    @Test
    fun request_ignoresMissingSeekPreviewTarget_whenWritingUrl() = runTest {
        val source = FakeSeekSource(
            SeekPreviewThumbnailSet(
                thumbnails = listOf(SeekPreviewThumbnail(0L, "zero")),
            ),
        )
        val state = MutableStateFlow(
            PlayerSessionState(plan = plan(), seekPreviewMs = 1_000L),
        )
        val coordinator = buildCoordinator(backgroundScope, source, state)

        state.value = state.value.copy(seekPreviewMs = null)
        coordinator.request(1_000L)
        runCurrent()
        assertEquals(1, source.calls.size)
        assertNull(state.value.seekPreviewImageUrl)
    }
}
