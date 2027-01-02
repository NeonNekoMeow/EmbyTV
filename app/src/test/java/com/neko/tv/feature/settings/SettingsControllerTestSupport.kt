package com.neko.tv.feature.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Minimal stand-in for the ViewModel's `_uiState` aggregation and toast-id sequence so controller
 * tests can observe state transitions after callbacks without constructing a ViewModel.
 */
internal class SettingsControllerHost(initial: SettingsUiState = SettingsUiState()) {
    private val flow = MutableStateFlow(initial)
    private var toastSeq = 0L

    val current: SettingsUiState get() = flow.value

    val state: () -> SettingsUiState = { flow.value }

    val updateState: ((SettingsUiState) -> SettingsUiState) -> Unit = { transform ->
        flow.update(transform)
    }

    val newToast: (String) -> SettingsToast = { text ->
        SettingsToast(++toastSeq, text)
    }

    fun update(transform: (SettingsUiState) -> SettingsUiState) {
        flow.update(transform)
    }
}

internal fun unconfinedTestScope(): CoroutineScope =
    CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
