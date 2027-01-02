package com.neko.tv.core.player

import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.ThumbnailSetDto
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/** One generated seek-preview frame position (Emby BIF thumbnail set). */
data class SeekPreviewThumbnail(
    val positionTicks: Long,
    val imageTag: String,
)

/** Emby preview thumbnail metadata for one item/media source. */
data class SeekPreviewThumbnailSet(
    val aspectRatio: Float = DEFAULT_ASPECT_RATIO,
    val thumbnails: List<SeekPreviewThumbnail> = emptyList(),
) {
    val isUsable: Boolean get() = thumbnails.isNotEmpty()

    /**
     * Returns the frame whose start position is closest at or before [positionMs]; before the
     * first frame the first one is returned, and a missing set returns null.
     */
    fun frameFor(positionMs: Long): SeekPreviewThumbnail? {
        if (thumbnails.isEmpty()) return null
        val ticks = PlaybackTicks.fromMs(positionMs.coerceAtLeast(0L))
        if (ticks <= thumbnails.first().positionTicks) return thumbnails.first()
        var low = 0
        var high = thumbnails.lastIndex
        var found = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (thumbnails[mid].positionTicks <= ticks) {
                found = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return thumbnails[found]
    }

    companion object {
        const val DEFAULT_ASPECT_RATIO: Float = 16f / 9f

        /** Parses Emby's `ThumbnailSet`; returns null when no valid frames are present. */
        fun fromDto(dto: ThumbnailSetDto): SeekPreviewThumbnailSet? {
            val frames = dto.thumbnails
                .asSequence()
                .filter { it.imageTag.isNotBlank() && it.positionTicks >= 0L }
                .map { SeekPreviewThumbnail(positionTicks = it.positionTicks, imageTag = it.imageTag) }
                .distinctBy { it.positionTicks }
                .sortedBy { it.positionTicks }
                .toList()
            if (frames.isEmpty()) return null
            val aspect = dto.aspectRatio.toFloat().takeIf { it.isFinite() && it > 0f }
                ?: DEFAULT_ASPECT_RATIO
            return SeekPreviewThumbnailSet(aspectRatio = aspect, thumbnails = frames)
        }
    }
}

/** Local metadata source for Emby generated seek previews; one request per played item. */
interface SeekPreviewSource {
    suspend fun loadThumbnailSet(itemId: String, mediaSourceId: String?): SeekPreviewThumbnailSet?
}

object NoOpSeekPreviewSource : SeekPreviewSource {
    override suspend fun loadThumbnailSet(itemId: String, mediaSourceId: String?): SeekPreviewThumbnailSet? = null
}

@Singleton
class DefaultSeekPreviewSource @Inject constructor(
    private val api: EmbyApi,
    private val limiter: NetworkRequestLimiter,
) : SeekPreviewSource {
    override suspend fun loadThumbnailSet(
        itemId: String,
        mediaSourceId: String?,
    ): SeekPreviewThumbnailSet? {
        if (itemId.isBlank()) return null
        val dto = limiter.withPermit {
            api.getThumbnailSet(
                itemId = itemId,
                width = EmbyApi.SEEK_PREVIEW_WIDTH,
                mediaSourceId = mediaSourceId?.takeIf { it.isNotBlank() },
            )
        }
        return SeekPreviewThumbnailSet.fromDto(dto)
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SeekPreviewModule {
    @Binds
    @Singleton
    abstract fun bindSeekPreviewSource(impl: DefaultSeekPreviewSource): SeekPreviewSource
}
