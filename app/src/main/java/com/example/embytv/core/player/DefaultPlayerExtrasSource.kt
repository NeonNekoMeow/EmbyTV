package com.example.embytv.core.player

import com.example.embytv.core.detail.ChapterInfo
import com.example.embytv.core.detail.DetailRepository
import com.example.embytv.core.detail.DetailResult
import com.example.embytv.core.detail.IntroSegment
import com.example.embytv.core.network.EmbyApi
import com.example.embytv.core.network.NetworkRequestLimiter
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/**
 * Production extras source. Uses DetailRepository's 60s TtlCache for item metadata and the
 * series-wide episode list; `GET MediaSegments/{itemId}` is called at most once per item by the
 * controller's queried-item set. All HTTP calls are gated by [NetworkRequestLimiter].
 */
@Singleton
class DefaultPlayerExtrasSource @Inject constructor(
    private val detailRepository: DetailRepository,
    private val api: EmbyApi,
    private val limiter: NetworkRequestLimiter,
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
        )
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

    override suspend fun loadIntroSegment(itemId: String): IntroSegment? {
        return try {
            val response = limiter.withPermit { api.getMediaSegments(itemId) }
            response.items
                .firstOrNull { segment ->
                    segment.type.equals("Intro", ignoreCase = true) &&
                        segment.endTicks > segment.startTicks
                }
                ?.let { segment ->
                    IntroSegment(
                        startMs = PlaybackTicks.toMs(segment.startTicks),
                        endMs = PlaybackTicks.toMs(segment.endTicks),
                    )
                }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            // 404 / missing endpoint / network failures are silent: feature simply not available.
            null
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
