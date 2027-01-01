package com.neko.tv.core.player

import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.detail.DetailResult
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Production extras source. Uses DetailRepository's 60s TtlCache for item metadata and the
 * series-wide episode list; no extra per-playback metadata requests are issued here.
 */
@Singleton
class DefaultPlayerExtrasSource @Inject constructor(
    private val detailRepository: DetailRepository,
) : PlayerExtrasSource {

    override suspend fun loadItemContext(userId: String, itemId: String): PlayerItemContext? {
        val item = when (val result = detailRepository.getItem(userId, itemId)) {
            is DetailResult.Success -> result.value
            is DetailResult.Failure -> return null
        }
        // Chapters are extracted only when the (cached) detail response included them; the
        // exact Stage 4 detail query string stays unchanged and playback adds no extra GET here.
        val chapters = item.chapters
        return PlayerItemContext(
            id = item.id,
            name = item.name,
            type = item.type,
            seriesId = item.seriesId,
            seriesName = item.seriesName,
            seasonNumber = item.seasonNumber,
            episodeNumber = item.episodeNumber,
            chapters = chapters,
            providerIds = item.providerIds,
            runTimeMs = item.runTimeTicks / 10_000L,
        )
    }

    override suspend fun loadSeriesProviderIds(userId: String, seriesId: String): Map<String, String> {
        if (seriesId.isBlank()) return emptyMap()
        return when (val result = detailRepository.getItem(userId, seriesId)) {
            is DetailResult.Success -> result.value.providerIds
            is DetailResult.Failure -> emptyMap()
        }
    }

    override suspend fun loadSeriesEpisodes(userId: String, seriesId: String): List<PlayerEpisode> {
        return when (val result = detailRepository.getSeriesEpisodes(userId, seriesId)) {
            is DetailResult.Success -> result.value.map { episode ->
                PlayerEpisode(
                    id = episode.id,
                    name = episode.name,
                    seasonNumber = episode.seasonNumber,
                    episodeNumber = episode.episodeNumber,
                )
            }
            is DetailResult.Failure -> emptyList()
        }
    }

}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlayerExtrasModule {
    @Binds
    @Singleton
    abstract fun bindPlayerExtrasSource(impl: DefaultPlayerExtrasSource): PlayerExtrasSource
}
