package com.neko.tv.core.player

import com.neko.tv.core.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NextEpisodeCoordinatorTest {

    private fun episode(id: String, name: String = "Episode $id") = PlayerEpisode(
        id = id,
        name = name,
        seasonNumber = 1,
        episodeNumber = id.takeLast(1).toIntOrNull() ?: 1,
    )

    private fun seriesState(
        currentEpisodeId: String = "ep-1",
        next: PlayerEpisode? = episode("ep-2"),
    ) = PlayerSessionState(
        itemId = currentEpisodeId,
        currentEpisodeId = currentEpisodeId,
        isEpisode = true,
        seriesId = "series-1",
        isPlaying = true,
        isReady = true,
        nextEpisode = next,
    )

    private fun buildCoordinator(
        scope: CoroutineScope,
        state: MutableStateFlow<PlayerSessionState>,
        repository: PlaybackRepository = RecordingPlaybackRepository(),
        settings: () -> AppSettings = { AppSettings() },
        isForeground: () -> Boolean = { true },
        isDestroyed: () -> Boolean = { false },
        isPassoutExpired: () -> Boolean = { false },
        hasRequestedSeriesEpisodes: (String) -> Boolean = { true },
        playedEpisodes: MutableList<Pair<String, String>> = mutableListOf(),
    ) = NextEpisodeCoordinator(
        scope = scope,
        state = state,
        repository = repository,
        settings = settings,
        isForeground = isForeground,
        isDestroyed = isDestroyed,
        isPassoutExpired = isPassoutExpired,
        hasRequestedSeriesEpisodes = hasRequestedSeriesEpisodes,
        playEpisode = { id, name -> playedEpisodes += id to name },
    )

    @Test
    fun showPrompt_publishesPrompt_andPrefetchesPlanOnlyOnce() = runTest {
        val repository = RecordingPlaybackRepository()
        val state = MutableStateFlow(seriesState())
        val played = mutableListOf<Pair<String, String>>()
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            repository = repository,
            settings = { AppSettings(autoPlayNext = true, nextEpisodeCountdownSeconds = 5) },
            playedEpisodes = played,
        )

        coordinator.showPrompt(episode("ep-2", "第 2 集"))
        runCurrent()
        val prompt = state.value.nextEpisodePrompt
        assertNotNull(prompt)
        assertEquals("ep-2", prompt!!.episode.id)
        assertEquals(5, prompt?.secondsRemaining)
        assertEquals(listOf("ep-2"), repository.fetchAttempts)

        coordinator.showPrompt(episode("ep-2", "第 2 集"))
        runCurrent()
        assertEquals(1, repository.fetchAttempts.size)
        assertEquals(5, state.value.nextEpisodePrompt?.secondsRemaining)

        val plan = coordinator.consumePrefetchedPlan("ep-2")
        assertNotNull(plan)
        assertEquals("ep-2", plan!!.itemId)
        assertNull(coordinator.consumePrefetchedPlan("ep-2"))
        assertEquals("ep-2", repository.requestedItems.single())
    }

    @Test
    fun countdown_reachesZero_andPlaysNextEpisodeOnce() = runTest {
        val repository = RecordingPlaybackRepository()
        val state = MutableStateFlow(seriesState())
        val played = mutableListOf<Pair<String, String>>()
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            repository = repository,
            settings = { AppSettings(autoPlayNext = true, nextEpisodeCountdownSeconds = 5) },
            playedEpisodes = played,
        )

        coordinator.showPrompt(episode("ep-2", "第 2 集"))
        runCurrent()
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(4, state.value.nextEpisodePrompt?.secondsRemaining)

        advanceTimeBy(4_100L)
        runCurrent()
        assertNull(state.value.nextEpisodePrompt)
        assertEquals(listOf("ep-2" to "第 2 集"), played)

        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(1, played.size)
    }

    @Test
    fun cancel_blocksPromptForCurrentItem_andOnPlaybackEndedSkipsAutoNext() = runTest {
        val state = MutableStateFlow(seriesState())
        val played = mutableListOf<Pair<String, String>>()
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            playedEpisodes = played,
        )

        coordinator.showPrompt(episode("ep-2"))
        runCurrent()
        assertNotNull(state.value.nextEpisodePrompt)
        assertTrue(coordinator.isPromptBlockedFor("ep-1"))
        assertFalse(coordinator.isPromptBlockedFor("ep-9"))

        coordinator.cancel()
        assertNull(state.value.nextEpisodePrompt)
        assertTrue(coordinator.isPromptBlockedFor("ep-1"))

        advanceTimeBy(10_000L)
        runCurrent()
        assertTrue(played.isEmpty())
        coordinator.onPlaybackEnded()
        assertTrue(played.isEmpty())

        // Dismissal survives per-item resets; the pending prompt marker does not.
        coordinator.resetForNewItem()
        assertTrue(coordinator.isPromptBlockedFor("ep-1"))
    }

    @Test
    fun resetForNewItem_clearsPendingPromptMarker() = runTest {
        val state = MutableStateFlow(seriesState())
        val coordinator = buildCoordinator(scope = backgroundScope, state = state)

        coordinator.showPrompt(episode("ep-2"))
        runCurrent()
        assertTrue(coordinator.isPromptBlockedFor("ep-1"))

        coordinator.resetForNewItem()
        assertFalse(coordinator.isPromptBlockedFor("ep-1"))
    }

    @Test
    fun freezeCountdown_stopsTicks_andResumeCountdownContinues() = runTest {
        val state = MutableStateFlow(seriesState())
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            settings = { AppSettings(autoPlayNext = true, nextEpisodeCountdownSeconds = 5) },
        )

        coordinator.showPrompt(episode("ep-2"))
        runCurrent()
        advanceTimeBy(2_100L)
        runCurrent()
        assertEquals(3, state.value.nextEpisodePrompt?.secondsRemaining)

        coordinator.freezeCountdown()
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(3, state.value.nextEpisodePrompt?.secondsRemaining)

        state.value = state.value.copy(isPlaying = false)
        coordinator.resumeCountdownIfNeeded()
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(3, state.value.nextEpisodePrompt?.secondsRemaining)

        state.value = state.value.copy(isPlaying = true)
        coordinator.resumeCountdownIfNeeded()
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(2, state.value.nextEpisodePrompt?.secondsRemaining)
    }

    @Test
    fun resolveIfNeeded_resolvesNextEpisodeOnce_afterEpisodesAreRequested() = runTest {
        val episodes = listOf(episode("ep-1"), episode("ep-2"), episode("ep-3"))
        val state = MutableStateFlow(
            PlayerSessionState(
                itemId = "ep-1",
                currentEpisodeId = "ep-1",
                isEpisode = true,
                seriesId = "series-1",
                episodes = episodes,
            ),
        )
        var requested = false
        val coordinator = buildCoordinator(
            scope = backgroundScope,
            state = state,
            hasRequestedSeriesEpisodes = { requested },
        )

        coordinator.resolveIfNeeded("ep-1")
        assertNull(state.value.nextEpisode)

        requested = true
        coordinator.resolveIfNeeded("ep-1")
        assertEquals("ep-2", state.value.nextEpisode?.id)

        state.value = state.value.copy(episodes = episodes.reversed())
        coordinator.resolveIfNeeded("ep-1")
        assertEquals("ep-2", state.value.nextEpisode?.id)
    }
}
