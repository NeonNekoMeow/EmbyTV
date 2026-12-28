package com.example.embytv.core.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.FlowPreview

/**
 * Merges rapid D-pad / long-press seek preview updates into one actual engine seek.
 *
 * Consecutive updates within [debounceMillis] only replace the previewed target; the engine's
 * `seekTo` is invoked once after the stream goes quiet.
 */
@OptIn(FlowPreview::class)
class SeekDebouncer(
    scope: CoroutineScope,
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MILLIS,
    private val onSeek: suspend (Long) -> Unit,
) {
    private val requests = MutableSharedFlow<Long>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private val collector = scope.launch {
        requests.debounce(debounceMillis).collect { targetMs -> onSeek(targetMs) }
    }

    fun request(targetMs: Long) {
        requests.tryEmit(targetMs.coerceAtLeast(0L))
    }

    fun cancel() {
        collector.cancel()
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MILLIS: Long = 500L
    }
}
