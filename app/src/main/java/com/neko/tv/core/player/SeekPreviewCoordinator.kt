package com.neko.tv.core.player

import com.neko.tv.core.logging.DiagnosticLog
import com.neko.tv.core.network.EmbyImageUrlBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Lazily loads Emby 4.9 generated seek-preview thumbnails once per played item/media source,
 * remembers failures without retrying, and resolves the closest frame URL for the current
 * preview target. Image bytes are fetched by Coil through the shared auth-scoped client.
 */
internal class SeekPreviewCoordinator(
    private val scope: CoroutineScope,
    private val source: SeekPreviewSource,
    private val state: MutableStateFlow<PlayerSessionState>,
    private val isDestroyed: () -> Boolean,
) {
    private var previewSet: SeekPreviewThumbnailSet? = null
    private var previewSetFor: String? = null
    private var previewFailedFor: String? = null
    private var loadJob: Job? = null

    fun reset() {
        loadJob?.cancel()
        loadJob = null
        previewSet = null
        previewSetFor = null
        previewFailedFor = null
    }

    fun request(targetMs: Long) {
        val plan = state.value.plan ?: return
        val key = keyFor(plan)
        val loaded = previewSet?.takeIf { previewSetFor == key }
        if (loaded != null) {
            updateFrame(plan, loaded, targetMs)
            return
        }
        if (source === NoOpSeekPreviewSource) return
        if (previewFailedFor == key || loadJob?.isActive == true) return
        loadJob = scope.launch {
            val result = try {
                source.loadThumbnailSet(plan.itemId, plan.mediaSourceId)
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
            if (isDestroyed()) return@launch
            val currentPlan = state.value.plan ?: return@launch
            if (keyFor(currentPlan) != key) return@launch
            if (result == null || !result.isUsable) {
                previewFailedFor = key
                DiagnosticLog.i(TAG, "Seek previews unavailable item=${plan.itemId.take(64)}")
                if (state.value.seekPreviewImageUrl != null) {
                    state.update { it.copy(seekPreviewImageUrl = null) }
                }
                return@launch
            }
            previewSet = result
            previewSetFor = key
            DiagnosticLog.i(TAG, "Seek previews loaded count=${result.thumbnails.size}")
            val target = state.value.seekPreviewMs ?: return@launch
            updateFrame(currentPlan, result, target)
        }
    }

    private fun keyFor(plan: PlaybackSessionPlan): String =
        "${plan.itemId}|${plan.mediaSourceId}"

    private fun updateFrame(
        plan: PlaybackSessionPlan,
        set: SeekPreviewThumbnailSet,
        targetMs: Long,
    ) {
        val frame = set.frameFor(targetMs) ?: return
        val url = runCatching {
            EmbyImageUrlBuilder.seekPreview(
                serverUrl = plan.serverUrl,
                itemId = plan.itemId,
                imageTag = frame.imageTag,
                positionTicks = frame.positionTicks,
                mediaSourceId = plan.mediaSourceId,
            )
        }.getOrNull() ?: return
        state.update {
            if (it.seekPreviewMs == null) {
                it
            } else {
                it.copy(
                    seekPreviewImageUrl = url,
                    seekPreviewImageAspectRatio = set.aspectRatio,
                )
            }
        }
    }

    private companion object {
        const val TAG: String = "Playback"
    }
}
