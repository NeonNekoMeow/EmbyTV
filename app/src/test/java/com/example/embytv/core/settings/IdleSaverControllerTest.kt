package com.example.embytv.core.settings

import com.example.embytv.core.common.MonotonicClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IdleSaverControllerTest {

    @Test
    fun saver_firesAfterConfiguredIdleTime_andInteractionResetsIt() = runTest {
        var idle = false
        val controller = IdleSaverController(
            clock = MonotonicClock { testScheduler.currentTime },
            scope = this,
            onIdleChange = { idle = it },
        )
        controller.configure(1)

        advanceTimeBy(59_999L)
        runCurrent()
        assertFalse(idle)
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(idle)

        controller.notifyInteraction()
        runCurrent()
        assertFalse(idle)

        advanceTimeBy(59_999L)
        runCurrent()
        assertFalse(idle)
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(idle)
    }

    @Test
    fun zeroMinutes_neverStartsSaver() = runTest {
        var idle = false
        val controller = IdleSaverController(
            clock = MonotonicClock { testScheduler.currentTime },
            scope = this,
            onIdleChange = { idle = it },
        )
        controller.configure(0)
        advanceTimeBy(60 * 60_000L)
        runCurrent()
        assertFalse(idle)

        controller.configure(2)
        advanceTimeBy(2 * 60_000L)
        runCurrent()
        assertTrue(idle)
    }

    @Test
    fun stopPausesAndHides_startResetsTimer() = runTest {
        var idle = false
        val changes = mutableListOf<Boolean>()
        val controller = IdleSaverController(
            clock = MonotonicClock { testScheduler.currentTime },
            scope = this,
            onIdleChange = { idle = it; changes += it },
        )
        controller.configure(1)
        advanceTimeBy(30_000L)
        runCurrent()
        controller.onStop()
        runCurrent()
        advanceTimeBy(10 * 60_000L)
        runCurrent()
        assertFalse(idle)
        assertFalse(controller.isIdle)

        controller.onStart()
        runCurrent()
        advanceTimeBy(59_999L)
        runCurrent()
        assertFalse(idle)
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(idle)
        assertEquals(listOf(true), changes)
    }

    @Test
    fun appLocale_mapsLanguageTags() {
        assertEquals("zh-CN", AppLanguage.ZH_HANS.languageTag)
        assertEquals("zh-TW", AppLanguage.ZH_HANT.languageTag)
        assertEquals("en", AppLanguage.EN.languageTag)
        assertEquals("ja", AppLanguage.JA.languageTag)
        assertEquals("zh", AppLocale.localeFor(AppLanguage.ZH_HANS).language)
        assertEquals("TW", AppLocale.localeFor(AppLanguage.ZH_HANT).country)
        assertEquals("en", AppLocale.localeFor(AppLanguage.EN).language)
        assertEquals("ja", AppLocale.localeFor(AppLanguage.JA).language)
        assertEquals(AppLanguage.EN, AppLanguage.fromPreference("en"))
        assertEquals(AppLanguage.ZH_HANS, AppLanguage.fromPreference("unknown"))
    }
}
