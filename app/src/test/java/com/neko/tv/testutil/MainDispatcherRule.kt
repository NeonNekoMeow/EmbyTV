package com.neko.tv.testutil

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * Replaces Dispatchers.Main with a [StandardTestDispatcher] sharing its scheduler with
 * `runTest(rule.testDispatcher)`. ViewModel debounce/cooldown/Splash holds can then be driven
 * deterministically with advanceTimeBy/runCurrent instead of Thread.sleep.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val testDispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {

    /** Scheduler shared by [testDispatcher] and `runTest(rule.testDispatcher)`. */
    val scheduler get() = testDispatcher.scheduler

    override fun starting(description: Description) {
        Dispatchers.setMain(testDispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}
