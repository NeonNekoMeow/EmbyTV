package com.neko.tv.core.player

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerPlaybackRepositoryTest {

    @Test
    fun fetchPlan_returnsDirectPlayTrailerPlan_withoutServerIdentity() = runBlocking {
        val repository = TrailerPlaybackRepository(
            streamUrl = "https://cdn.example.com/trailer.mp4",
            title = "官方预告",
        )
        val plan = repository.fetchPlan(
            itemId = "ignored",
            mediaSourceId = null,
            engineType = PlayerEngineType.MEDIA3,
            enableDirectPlay = true,
            itemTitle = "",
        )
        assertEquals("trailer", plan.itemId)
        assertEquals("", plan.userId)
        assertEquals("", plan.serverUrl)
        assertEquals("官方预告", plan.itemTitle)
        assertEquals("https://cdn.example.com/trailer.mp4", plan.streamUrl)
        assertTrue(plan.isDirectPlay)
        assertEquals("trailer", plan.mediaSourceId)
        assertTrue(repository.reportPlaying(plan, 0L, null, null).isSuccess)
        assertTrue(repository.reportProgress(plan, 1_000L, null, null, "timeupdate").isSuccess)
        assertTrue(repository.reportStopped(plan, 1_000L).isSuccess)
    }
}
