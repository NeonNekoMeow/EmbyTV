package com.neko.tv.feature.home

import com.neko.tv.core.detail.DetailItem
import com.neko.tv.core.detail.DetailRepository
import com.neko.tv.core.detail.DetailResult
import com.neko.tv.core.home.HomeItem
import com.neko.tv.core.tmdb.TmdbRecommendation
import com.neko.tv.core.tmdb.tmdbArtworkTarget
import com.neko.tv.core.trakt.TRAKT_HERO_DEFAULT_LIMIT
import com.neko.tv.core.trakt.TraktContentType
import com.neko.tv.core.trakt.TraktDataSource
import com.neko.tv.core.trakt.TraktEntry
import com.neko.tv.core.trakt.mixTraktHeroEntries
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Plain coordinator for the home hero: Trakt personalized/trending mixing, lazy parent-series
 * metadata hydration for episode-derived heroes, and Series → episode play target resolution.
 *
 * Guards, attempt keys, request counts and stale-result checks match the previous in-ViewModel
 * implementation. UI state is read and updated through the callbacks supplied by [HomeViewModel].
 */
class HomeHeroResolver(
    private val scope: CoroutineScope,
    private val detailRepository: DetailRepository,
    private val trakt: TraktDataSource,
    private val state: () -> HomeUiState,
    private val update: (transform: (HomeUiState) -> HomeUiState) -> Unit,
) {
    private val heroPlayInFlight = AtomicBoolean(false)
    private val heroSeriesInFlight = HashSet<String>()
    private val heroSeriesFailed = HashSet<String>()
    private var traktHeroJob: Job? = null
    private var traktHeroAttemptKey: String? = null

    /** Clears per-user hero guards, in-flight work and hero state when the user/server changes. */
    fun resetForUserChange() {
        heroSeriesInFlight.clear()
        heroSeriesFailed.clear()
        traktHeroJob?.cancel()
        traktHeroJob = null
        traktHeroAttemptKey = null
        update {
            it.copy(heroSeriesMetadata = emptyMap(), traktHeroCandidates = emptyList())
        }
    }

    /**
     * Lazily fills the metadata of an episode-derived hero series. Only the currently displayed
     * hero triggers this, each series is requested at most once until a failure is remembered,
     * and the shared 60s detail cache deduplicates with the detail page. Failures stay hidden.
     */
    fun onHeroSeriesVisible(seriesId: String) {
        val current = state()
        val userId = current.userId
        if (userId.isBlank() || seriesId.isBlank()) return
        if (seriesId in current.heroSeriesMetadata || seriesId in heroSeriesFailed) return
        if (!heroSeriesInFlight.add(seriesId)) return
        scope.launch {
            try {
                when (val result = detailRepository.getItem(userId, seriesId)) {
                    is DetailResult.Success -> {
                        if (state().userId != userId) return@launch
                        val metadata = seriesHeroMetadata(result.value)
                        if (metadata == null) {
                            heroSeriesFailed += seriesId
                            return@launch
                        }
                        update {
                            it.copy(heroSeriesMetadata = it.heroSeriesMetadata + (seriesId to metadata))
                        }
                    }
                    is DetailResult.Failure -> {
                        if (state().userId == userId) heroSeriesFailed += seriesId
                    }
                }
            } finally {
                heroSeriesInFlight -= seriesId
            }
        }
    }

    /**
     * Hero play CTA. Movies and episode-derived heroes (playItemId is already an episode) launch
     * immediately. A Series hero whose play target is still the series id resolves a concrete
     * episode first (in-progress, else first unplayed, else first) via the shared 60s series
     * episode cache; when resolution fails it opens the detail page instead of playing a Series
     * id (which PlaybackInfo answers with no media sources).
     */
    fun playHero(
        candidate: HomeHeroCandidate,
        onPlay: (String) -> Unit,
        onOpenDetail: () -> Unit,
    ) {
        if (!candidate.needsEpisodeResolution()) {
            onPlay(candidate.playItemId)
            return
        }
        val userId = state().userId
        val seriesId = candidate.item.id
        if (seriesId.isBlank()) {
            onOpenDetail()
            return
        }
        if (userId.isBlank()) return
        if (!heroPlayInFlight.compareAndSet(false, true)) return
        scope.launch {
            try {
                val episode = when (val result = detailRepository.getSeriesEpisodes(userId, seriesId)) {
                    is DetailResult.Success -> pickHeroPlayEpisode(result.value)
                    is DetailResult.Failure -> null
                }
                if (state().userId != userId) return@launch
                if (episode != null) {
                    onPlay(episode.id)
                } else {
                    onOpenDetail()
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                if (state().userId == userId) onOpenDetail()
            } finally {
                heroPlayInFlight.set(false)
            }
        }
    }

    fun ensureTraktHero(userId: String, serverUrl: String, force: Boolean) {
        if (userId.isBlank()) return
        val key = "$userId|$serverUrl"
        if (!force && traktHeroAttemptKey == key) return
        traktHeroJob?.cancel()
        traktHeroAttemptKey = key
        traktHeroJob = scope.launch {
            val candidates = try {
                loadTraktHeroCandidates(userId)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
            if (state().userId != userId || state().serverUrl != serverUrl) return@launch
            // null means every Trakt source failed: keep any previous Trakt hero until a refresh.
            if (candidates != null) {
                update { it.copy(traktHeroCandidates = candidates) }
            }
        }
    }

    private suspend fun loadTraktHeroCandidates(userId: String): List<HomeHeroCandidate>? {
        val configured = try {
            trakt.credentials().isConfigured
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            false
        }
        if (!configured) return emptyList()
        val connected = try {
            trakt.isConnected()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            false
        }
        if (!connected) return emptyList()

        val (personalized, trending) = coroutineScope {
            val recommendedDeferred = async { traktEntriesOrNull { trakt.fetchRecommendedEntries() } }
            val trendingDeferred = async { traktEntriesOrNull { trakt.fetchTrendingEntries() } }
            recommendedDeferred.await() to trendingDeferred.await()
        }
        if (personalized == null && trending == null) return null
        val mixed = mixTraktHeroEntries(personalized, trending, TRAKT_HERO_DEFAULT_LIMIT)
        if (mixed.isEmpty()) {
            // Both sources answered with nothing -> fall back to rows. A partial failure with no
            // fresh entries keeps the previously resolved Trakt hero instead of flickering.
            return if (personalized == null || trending == null) null else emptyList()
        }

        val rows = state().rows.flatMap { it.items }
        val rowById = rows
            .filter { it.isHeroResolvableType() }
            .associateBy { it.id }
        val rowByTmdb = rows.mapNotNull { item ->
            if (!item.isHeroResolvableType()) return@mapNotNull null
            val tmdbId = item.tmdbId?.takeIf { it > 0 } ?: return@mapNotNull null
            val mediaType = item.tmdbMediaType?.lowercase()?.takeIf { it == "movie" || it == "tv" }
                ?: return@mapNotNull null
            (mediaType to tmdbId) to item
        }.toMap()

        return coroutineScope {
            mixed.map { entry ->
                async { resolveTraktHeroEntry(userId, entry, rowById, rowByTmdb) }
            }.awaitAll().filterNotNull()
        }
    }

    private suspend fun traktEntriesOrNull(load: suspend () -> List<TraktEntry>?): List<TraktEntry>? =
        try {
            load()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }

    private suspend fun resolveTraktHeroEntry(
        userId: String,
        entry: TraktEntry,
        rowById: Map<String, HomeItem>,
        rowByTmdb: Map<Pair<String, Int>, HomeItem>,
    ): HomeHeroCandidate? {
        val media = entry.media
        val mediaType = when (media.type) {
            TraktContentType.MOVIE -> "movie"
            TraktContentType.SHOW -> "tv"
            TraktContentType.EPISODE -> return null
        }
        val tmdbId = media.ids.tmdb?.takeIf { it > 0 }
        val title = media.title.trim()
        if (tmdbId == null && title.isEmpty()) return null
        if (tmdbId != null) {
            rowByTmdb[mediaType to tmdbId]?.let { item ->
                return HomeHeroCandidate(item = item, playItemId = item.id)
            }
        }
        val recommendation = TmdbRecommendation(
            tmdbId = tmdbId ?: 0,
            mediaType = mediaType,
            title = title,
            year = media.year,
            overview = media.overview,
            rating = media.rating,
        )
        val matchedId = try {
            when (val result = detailRepository.findLibraryItemForRecommendation(userId, recommendation)) {
                is DetailResult.Success -> result.value
                is DetailResult.Failure -> null
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        } ?: return null
        val item = rowById[matchedId] ?: loadHeroHomeItem(userId, matchedId)
        return item?.let { HomeHeroCandidate(item = it, playItemId = it.id) }
    }

    private suspend fun loadHeroHomeItem(userId: String, itemId: String): HomeItem? =
        try {
            when (val result = detailRepository.getItem(userId, itemId)) {
                is DetailResult.Success -> result.value.toHeroHomeItem()
                is DetailResult.Failure -> null
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            null
        }

    private fun seriesHeroMetadata(detail: DetailItem): HomeItem? {
        if (!detail.isSeries) return null
        val artwork = tmdbArtworkTarget("Series", detail.providerIds)
        return HomeItem(
            id = detail.id,
            name = detail.name,
            type = "Series",
            overview = detail.overview?.takeIf { it.isNotBlank() },
            communityRating = detail.communityRating,
            productionYear = detail.productionYear,
            genres = detail.genres,
            originalTitle = detail.originalTitle?.takeIf { it.isNotBlank() },
            runTimeTicks = detail.runTimeTicks.coerceAtLeast(0L),
            tmdbId = artwork?.second,
            tmdbMediaType = artwork?.first,
        )
    }

    private fun HomeItem.isHeroResolvableType(): Boolean =
        type.equals("Movie", ignoreCase = true) || type.equals("Series", ignoreCase = true)

    private fun DetailItem.toHeroHomeItem(): HomeItem? {
        if (id.isBlank()) return null
        val artwork = tmdbArtworkTarget(type, providerIds)
        return HomeItem(
            id = id,
            name = name,
            type = type,
            overview = overview?.takeIf { it.isNotBlank() },
            runTimeTicks = runTimeTicks.coerceAtLeast(0L),
            playbackPositionTicks = userData.playbackPositionTicks.coerceAtLeast(0L),
            imageTag = imageTag,
            backdropTag = backdropTag,
            logoTag = logoTag,
            primaryImageAspectRatio = primaryImageAspectRatio,
            isPlayed = userData.played,
            communityRating = communityRating,
            productionYear = productionYear,
            genres = genres,
            originalTitle = originalTitle?.takeIf { it.isNotBlank() },
            tmdbId = artwork?.second,
            tmdbMediaType = artwork?.first,
        )
    }
}
