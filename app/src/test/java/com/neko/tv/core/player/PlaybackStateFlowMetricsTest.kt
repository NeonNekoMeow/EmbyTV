package com.neko.tv.core.player

import com.neko.tv.core.logging.DiagnosticLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlaybackStateFlowMetricsTest {

    @Before
    fun setUp() {
        PlaybackStateFlowMetrics.resetForTests()
        DiagnosticLog.clear()
    }

    @After
    fun tearDown() {
        PlaybackStateFlowMetrics.resetForTests()
        DiagnosticLog.clear()
    }

    @Test
    fun countersIncrement_andSummaryLogIsThrottledToInterval() {
        PlaybackStateFlowMetrics.recordPositionPoll()
        PlaybackStateFlowMetrics.recordPositionRefresh()
        PlaybackStateFlowMetrics.recordEngineStateEmit()
        PlaybackStateFlowMetrics.recordEngineToControllerUpdate()
        PlaybackStateFlowMetrics.recordViewModelCollect()
        PlaybackStateFlowMetrics.recordViewModelChromeUpdate()
        PlaybackStateFlowMetrics.recordViewModelProgressUpdate()

        val snapshot = PlaybackStateFlowMetrics.snapshot()
        assertEquals(1L, snapshot.positionPolls)
        assertEquals(1L, snapshot.positionRefreshes)
        assertEquals(1L, snapshot.engineStateEmits)
        assertEquals(1L, snapshot.engineToControllerUpdates)
        assertEquals(1L, snapshot.viewModelCollects)
        assertEquals(1L, snapshot.viewModelChromeUpdates)
        assertEquals(1L, snapshot.viewModelProgressUpdates)

        // First call only arms the sample window; no log yet.
        assertFalse(PlaybackStateFlowMetrics.maybeLogSummary(1_000L))
        assertTrue(DiagnosticLog.snapshot().none { it.message.contains("State copy summary") })

        val interval = PlaybackStateFlowMetrics.SUMMARY_INTERVAL_MILLIS
        assertFalse(PlaybackStateFlowMetrics.maybeLogSummary(1_000L + interval - 1L))
        assertTrue(PlaybackStateFlowMetrics.maybeLogSummary(1_000L + interval))

        val logged = DiagnosticLog.snapshot().joinToString("\n") { it.message }
        assertTrue(logged.contains("State copy summary"))
        assertTrue(logged.contains("polls=1"))
        assertTrue(logged.contains("refreshes=1"))
        assertTrue(logged.contains("engineEmits=1"))
        assertTrue(logged.contains("controllerUpdates=1"))
        assertTrue(logged.contains("vmCollects=1"))
        assertTrue(logged.contains("chromeUpdates=1"))
        assertTrue(logged.contains("progressUpdates=1"))

        // Throttled again until the next interval, then emits another summary.
        assertFalse(PlaybackStateFlowMetrics.maybeLogSummary(1_000L + interval + 500L))
        assertTrue(PlaybackStateFlowMetrics.maybeLogSummary(1_000L + interval * 2L))
        assertEquals(2, DiagnosticLog.snapshot().count { it.message.contains("State copy summary") })
    }
}
