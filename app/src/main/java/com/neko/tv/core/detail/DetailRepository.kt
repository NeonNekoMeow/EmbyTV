package com.neko.tv.core.detail

import com.neko.tv.core.home.HomeCacheKeys
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.MediaSourceDto
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.cache.EmbyCacheTtls
import com.neko.tv.core.network.cache.EmbyDetailCache
import com.neko.tv.core.network.cache.EmbyHomeCache
import com.neko.tv.core.network.cache.EmbyLibraryCache
import com.neko.tv.core.network.cache.TtlCache
import com.neko.tv.core.tmdb.TmdbRecommendation
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import retrofit2.HttpException

/**
 * Cached detail/season/episode reads and user-data writes.
 *
 * All reads go through the detail cache partition [TtlCache] (60s) and [NetworkRequestLimiter]
 * (Semaphore(4)). Failures are never cached and never auto-retried. Successful writes invalidate
 * only the exact affected detail keys plus the user's home Resume row and library history/favorite
 * pages (through the injected home/library partitions); they never trigger a page reload.
 */
@Singleton
class DetailRepository @Inject constructor(
    private val api: EmbyApi,
    @param:EmbyDetailCache private val cache: TtlCache<String, Any>,
    private val limiter: NetworkRequestLimiter,
    @param:EmbyHomeCache private val homeCache: TtlCache<String, Any> = cache,
    @param:EmbyLibraryCache private val libraryCache: TtlCache<String, Any> = cache,
) {

    private val invalidationEpoch = AtomicLong(0L)

    suspend fun getItem(userId: String, itemId: String): DetailResult<DetailItem> {
        val key = DetailCacheKeys.item(userId, itemId)
        (cache.get(key) as? DetailItem)?.let { return DetailResult.Success(it) }
        return fetchAndCache(key) {
            val dto = limiter.withPermit { api.getItemDetail(userId, itemId) }
            dto.toDetailItem() ?: throw SerializationException("Detail item missing id")
        }
    }

    suspend fun getSeasons(userId: String, seriesId: String): DetailResult<List<SeasonInfo>> {
        val key = DetailCacheKeys.seasons(userId, seriesId)
        (cache.get(key) as? List<*>)?.filterIsInstance<SeasonInfo>()?.let {
            return DetailResult.Success(it)
        }
        return fetchAndCache(key) {
            limiter.withPermit { api.getSeasons(seriesId, userId) }
                .items
                .mapNotNull { it.toSeasonInfo() }
                .distinctBy { it.id }
        }
    }

    suspend fun getEpisodes(
        userId: String,
        seriesId: String,
        seasonId: String,
    ): DetailResult<List<EpisodeInfo>> {
        val key = DetailCacheKeys.episodes(userId, seriesId, seasonId)
        (cache.get(key) as? List<*>)?.filterIsInstance<EpisodeInfo>()?.let {
            return DetailResult.Success(it)
        }
        return fetchAndCache(key) {
            limiter.withPermit { api.getEpisodes(seriesId, userId, seasonId) }
                .items
                .mapNotNull { dto -> dto.toEpisodeInfo(seriesId) }
                .distinctBy { it.id }
        }
    }

    /** Non-suspend cache peek for playback chapter data; never issues a network request. */
    fun cachedItem(userId: String, itemId: String): DetailItem? =
        cache.get(DetailCacheKeys.item(userId, itemId)) as? DetailItem

    /**
     * All episodes of a series across seasons, cached by seriesId for 60s. Used by the player's
     * episode picker and one-shot next-episode lookup; repeated menu opens within TTL are free.
     */
    suspend fun getSeriesEpisodes(userId: String, seriesId: String): DetailResult<List<EpisodeInfo>> {
        val key = DetailCacheKeys.seriesEpisodes(userId, seriesId)
        (cache.get(key) as? List<*>)?.filterIsInstance<EpisodeInfo>()?.let {
            return DetailResult.Success(it)
        }
        return fetchAndCache(key) {
            limiter.withPermit { api.getSeriesEpisodes(seriesId, userId) }
                .items
                .mapNotNull { dto -> dto.toEpisodeInfo(seriesId) }
                .distinctBy { it.id }
        }
    }

    /** Tab-separated list lookup is never needed; the map above is populated at mapping time. */

    /** Non-suspend cache peek for the series episode list; returns null when not yet cached. */
    fun cachedSeriesEpisodes(userId: String, seriesId: String): List<EpisodeInfo>? =
        (cache.get(DetailCacheKeys.seriesEpisodes(userId, seriesId)) as? List<*>)
            ?.filterIsInstance<EpisodeInfo>()

    fun hasCachedSeriesEpisodes(userId: String, seriesId: String): Boolean =
        cache.get(DetailCacheKeys.seriesEpisodes(userId, seriesId)) != null

    fun hasCachedItem(userId: String, itemId: String): Boolean =
        cache.get(DetailCacheKeys.item(userId, itemId)) != null

    /** EpisodeId -> seriesId learned from any cached series/episode list (never network). */
    private val episodeSeriesMemory = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun rememberEpisodeSeries(episodeId: String, seriesId: String) {
        if (episodeId.isNotBlank() && seriesId.isNotBlank()) {
            episodeSeriesMemory[episodeId] = seriesId
        }
    }

    fun knownSeriesId(episodeId: String): String? = episodeSeriesMemory[episodeId]

    /**
     * Returns the episode's parent series id, scanning the already-cached season/episode lists
     * only (never issues a request). Used when opening an episode detail directly.
     */
    suspend fun resolveSeriesIdFromCacheOrFetch(userId: String, episodeId: String, seriesIds: List<String>): String? {
        knownSeriesId(episodeId)?.let { return it }
        for (seriesId in seriesIds) {
            val seasons = when (val result = getSeasons(userId, seriesId)) {
                is DetailResult.Success -> result.value
                is DetailResult.Failure -> continue
            }
            for (season in seasons) {
                val episodes = when (val result = getEpisodes(userId, seriesId, season.id)) {
                    is DetailResult.Success -> result.value
                    is DetailResult.Failure -> continue
                }
                if (episodes.any { it.id == episodeId }) {
                    rememberEpisodeSeries(episodeId, seriesId)
                    return seriesId
                }
            }
        }
        return null
    }

    fun hasCachedSeasons(userId: String, seriesId: String): Boolean =
        cache.get(DetailCacheKeys.seasons(userId, seriesId)) != null

    fun hasCachedEpisodes(userId: String, seriesId: String, seasonId: String): Boolean =
        cache.get(DetailCacheKeys.episodes(userId, seriesId, seasonId)) != null

    /**
     * Resolves a TMDB recommendation to an Emby library item on demand (only when the user
     * activates a recommendation card). Provider-id lookup runs first; empty/failed lookups fall
     * back to title (+ original title) search with year/type matching. Positive hits cache 10 min
     * and confirmed misses 2 min; network failures are never cached.
     *
     * @return [DetailResult.Success] with the Emby item id, or null when confirmed absent.
     */
    suspend fun findLibraryItemForRecommendation(
        userId: String,
        recommendation: TmdbRecommendation,
        excludeItemIds: Set<String> = emptySet(),
    ): DetailResult<String?> {
        val mediaType = if (recommendation.mediaType.equals("tv", ignoreCase = true)) "tv" else "movie"
        val key = DetailCacheKeys.recommendationMatch(userId, mediaType, recommendation.tmdbId)
        return resolveLibraryMatch(userId, key, recommendation, excludeItemIds)
    }

    /**
     * Resolves an external leaderboard item (Douban/Trakt) on demand. Uses provider-id lookup
     * first when a TMDB id is known, then title (+ original title) search with year/type matching.
     * The cache key is scoped by [lookupKey] so items without a TMDB id never collide on `0`.
     */
    suspend fun findLibraryItemForExternalItem(
        userId: String,
        lookupKey: String,
        mediaType: String,
        tmdbId: Int?,
        title: String,
        originalTitle: String?,
        year: Int?,
    ): DetailResult<String?> {
        val normalizedMediaType = if (mediaType.equals("tv", ignoreCase = true)) "tv" else "movie"
        val effectiveKey = lookupKey.trim().ifEmpty {
            "fallback:$normalizedMediaType:${RecommendationMatcher.normalizeTitle(title)}:${year ?: ""}"
        }
        val key = DetailCacheKeys.externalMatch(userId, effectiveKey)
        val recommendation = TmdbRecommendation(
            tmdbId = tmdbId?.takeIf { it > 0 } ?: 0,
            mediaType = normalizedMediaType,
            title = title,
            originalTitle = originalTitle?.trim()?.takeIf { it.isNotEmpty() },
            year = year,
        )
        return resolveLibraryMatch(userId, key, recommendation, emptySet())
    }

    private suspend fun resolveLibraryMatch(
        userId: String,
        cacheKey: String,
        recommendation: TmdbRecommendation,
        excludeItemIds: Set<String>,
    ): DetailResult<String?> {
        val mediaType = if (recommendation.mediaType.equals("tv", ignoreCase = true)) "tv" else "movie"
        val expectedType = RecommendationMatcher.expectedItemType(mediaType)
        val key = cacheKey
        (cache.get(key) as? String)?.let { cached ->
            return DetailResult.Success(cached.ifEmpty { null })
        }

        var providerLookupFailed = false
        if (recommendation.tmdbId > 0) {
            try {
                val response = limiter.withPermit {
                    api.getItemsByProviderId(
                        userId = userId,
                        providerId = "tmdb.${recommendation.tmdbId}",
                        includeItemTypes = expectedType,
                        fields = RECOMMENDATION_FIELDS,
                    )
                }
                val match = response.items.firstOrNull { item ->
                    item.id.isNotBlank() &&
                        item.id !in excludeItemIds &&
                        item.type.equals(expectedType, ignoreCase = true)
                }
                if (match != null) {
                    cache.put(key, match.id, RECOMMENDATION_MATCH_TTL_MILLIS)
                    return DetailResult.Success(match.id)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                providerLookupFailed = true
            }
        }

        val title = recommendation.title.trim()
        val queries = buildList {
            title.takeIf { it.isNotEmpty() }?.let(::add)
            recommendation.originalTitle
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it != title }
                ?.let(::add)
        }.distinct()
        if (queries.isEmpty()) {
            return if (providerLookupFailed) {
                DetailResult.Failure(DetailLoadError.Unknown)
            } else {
                cache.put(key, MATCH_MISS, RECOMMENDATION_MISS_TTL_MILLIS)
                DetailResult.Success(null)
            }
        }

        var hadSearchFailure = false
        var lastError: Throwable? = null
        for (query in queries) {
            val response = try {
                limiter.withPermit {
                    api.searchItems(
                        userId = userId,
                        searchTerm = query,
                        includeItemTypes = expectedType,
                        limit = 10,
                        fields = RECOMMENDATION_FIELDS,
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (throwable: Throwable) {
                hadSearchFailure = true
                lastError = throwable
                continue
            }
            val candidates = response.items.map { it.toRecommendationCandidate() }
            val matched = RecommendationMatcher.selectBestMatch(
                candidates = candidates,
                recommendation = recommendation,
                excludeIds = excludeItemIds,
            )
            if (matched != null) {
                cache.put(key, matched, RECOMMENDATION_MATCH_TTL_MILLIS)
                return DetailResult.Success(matched)
            }
        }
        if (hadSearchFailure) {
            return DetailResult.Failure(
                mapError(lastError ?: IOException("recommendation lookup failed")),
            )
        }
        cache.put(key, MATCH_MISS, RECOMMENDATION_MISS_TTL_MILLIS)
        return DetailResult.Success(null)
    }

    private fun MediaItemDto.toRecommendationCandidate(): LibraryRecommendationCandidate =
        LibraryRecommendationCandidate(
            id = id,
            name = name,
            type = type,
            productionYear = productionYear,
            originalTitle = originalTitle,
        )

    suspend fun setPlayed(userId: String, itemId: String, played: Boolean): DetailResult<Unit> =
        try {
            limiter.withPermit {
                if (played) api.markPlayed(userId, itemId) else api.markUnplayed(userId, itemId)
            }
            DetailResult.Success(Unit)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            DetailResult.Failure(mapError(throwable))
        }

    suspend fun setFavorite(userId: String, itemId: String, favorite: Boolean): DetailResult<Unit> =
        try {
            limiter.withPermit {
                if (favorite) api.markFavorite(userId, itemId) else api.unmarkFavorite(userId, itemId)
            }
            DetailResult.Success(Unit)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            DetailResult.Failure(mapError(throwable))
        }

    /**
     * Exact invalidation after a successful local user-data update:
     * - this item's detail cache
     * - season/episode caches only when an episode or series changed
     * - the user's home Resume row (never all home rows)
     * - the user's watch-history and favorites collection pages
     */
    fun invalidateAfterUserDataChange(userId: String, item: DetailItem) {
        invalidationEpoch.incrementAndGet()
        cache.invalidate(DetailCacheKeys.item(userId, item.id))
        homeCache.invalidate(HomeCacheKeys.resume(userId))
        libraryCache.invalidateByPrefix(com.neko.tv.core.library.LibraryCacheKeys.historyPrefix(userId))
        libraryCache.invalidateByPrefix(com.neko.tv.core.library.LibraryCacheKeys.favoritePrefix(userId))
        if (item.isEpisode) {
            val seriesId = item.seriesId
            if (!seriesId.isNullOrBlank()) {
                cache.invalidate(DetailCacheKeys.seasons(userId, seriesId))
                cache.invalidate(DetailCacheKeys.seriesEpisodes(userId, seriesId))
                if (!item.seasonId.isNullOrBlank()) {
                    cache.invalidate(DetailCacheKeys.episodes(userId, seriesId, item.seasonId))
                }
            }
        } else if (item.isSeries) {
            cache.invalidate(DetailCacheKeys.seasons(userId, item.id))
            cache.invalidate(DetailCacheKeys.seriesEpisodes(userId, item.id))
        }
    }

    private suspend fun <T : Any> fetchAndCache(
        key: String,
        request: suspend () -> T,
    ): DetailResult<T> {
        val epoch = invalidationEpoch.get()
        return try {
            val value = request()
            if (epoch == invalidationEpoch.get()) {
                cache.put(key, value, EmbyCacheTtls.DETAIL_MILLIS)
            }
            DetailResult.Success(value)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            DetailResult.Failure(mapError(throwable))
        }
    }

    private fun MediaItemDto.toDetailItem(): DetailItem? {
        if (id.isBlank()) return null
        val data = userData
        if (type.equals("Episode", ignoreCase = true) && !seriesId.isNullOrBlank()) {
            rememberEpisodeSeries(id, seriesId)
        }
        val mappedSources = mediaSources.mapNotNull { it.toMediaSourceInfo() }
        return DetailItem(
            id = id,
            name = name,
            type = type,
            overview = overview,
            genres = genres.filter { it.isNotBlank() },
            people = people.mapNotNull { it.name.takeIf(String::isNotBlank) },
            communityRating = communityRating,
            officialRating = officialRating,
            runTimeTicks = runTimeTicks?.coerceAtLeast(0L) ?: 0L,
            productionYear = productionYear,
            studios = studios.mapNotNull { it.name.takeIf(String::isNotBlank) },
            seriesName = seriesName?.takeIf { it.isNotBlank() },
            seriesId = seriesId?.takeIf { it.isNotBlank() },
            seasonName = seasonName?.takeIf { it.isNotBlank() },
            seasonId = seasonId?.takeIf { it.isNotBlank() },
            seasonNumber = parentIndexNumber,
            episodeNumber = indexNumber,
            childCount = childCount,
            imageTag = imageTags?.primary?.takeIf { it.isNotBlank() },
            backdropTag = backdropImageTags.firstOrNull { it.isNotBlank() },
            logoTag = imageTags?.logo?.takeIf { it.isNotBlank() },
            primaryImageAspectRatio = primaryImageAspectRatio,
            mediaSourceIds = mediaSources.mapNotNull { it.id.takeIf(String::isNotBlank) },
            chapters = chapters.map { chapter ->
                ChapterInfo(
                    startPositionTicks = chapter.startPositionTicks.coerceAtLeast(0L),
                    name = chapter.name,
                )
            },
            userData = DetailUserData(
                played = data?.played == true,
                playedPercentage = data?.playedPercentage,
                isFavorite = data?.isFavorite == true,
                playbackPositionTicks = data?.playbackPositionTicks?.coerceAtLeast(0L) ?: 0L,
                playCount = data?.playCount?.coerceAtLeast(0) ?: 0,
            ),
            providerIds = providerIds.filterKeys { it.isNotBlank() }.filterValues { it.isNotBlank() },
            originalTitle = originalTitle?.takeIf { it.isNotBlank() },
            premiereDate = premiereDate?.takeIf { it.isNotBlank() },
            criticRating = criticRating,
            mediaSources = mappedSources,
            credits = people.mapNotNull { person ->
                person.name.takeIf { it.isNotBlank() }?.let {
                    PersonCredit(
                        name = it,
                        role = person.role?.takeIf { value -> value.isNotBlank() },
                        type = person.type?.takeIf { value -> value.isNotBlank() },
                        id = person.id.takeIf { value -> value.isNotBlank() },
                        imageTag = person.primaryImageTag?.takeIf { value -> value.isNotBlank() },
                    )
                }
            },
        )
    }

    private fun MediaSourceDto.toMediaSourceInfo(fallbackId: String? = null): MediaSourceInfo? {
        val sourceId = id.takeIf { it.isNotBlank() } ?: fallbackId?.takeIf { it.isNotBlank() } ?: return null
        val videoStream = mediaStreams.firstOrNull { it.type.equals("Video", ignoreCase = true) }
        val audioStream = mediaStreams.firstOrNull {
            it.type.equals("Audio", ignoreCase = true) && it.isDefault
        } ?: mediaStreams.firstOrNull { it.type.equals("Audio", ignoreCase = true) }
        val subtitles = mediaStreams.filter { it.type.equals("Subtitle", ignoreCase = true) }
        return MediaSourceInfo(
            id = sourceId,
            name = name?.trim().orEmpty(),
            container = container.takeIf { it.isNotBlank() },
            sizeBytes = size?.coerceAtLeast(0L) ?: 0L,
            bitRate = bitRate?.coerceAtLeast(0L) ?: 0L,
            runtimeTicks = runTimeTicks?.coerceAtLeast(0L) ?: 0L,
            video = videoStream?.let { stream ->
                VideoSpec(
                    width = stream.width?.coerceAtLeast(0) ?: 0,
                    height = stream.height?.coerceAtLeast(0) ?: 0,
                    frameRate = stream.realFrameRate?.takeIf { it > 0.0 }
                        ?: stream.averageFrameRate?.takeIf { it > 0.0 }
                        ?: stream.frameRate?.takeIf { it > 0.0 },
                    codec = stream.codec.takeIf { it.isNotBlank() },
                    profile = stream.profile?.takeIf { it.isNotBlank() },
                    videoRange = stream.videoRange?.takeIf { it.isNotBlank() },
                    videoRangeType = stream.videoRangeType?.takeIf { it.isNotBlank() },
                    colorSpace = stream.colorSpace?.takeIf { it.isNotBlank() },
                    colorTransfer = stream.colorTransfer?.takeIf { it.isNotBlank() },
                    colorPrimaries = stream.colorPrimaries?.takeIf { it.isNotBlank() },
                    colorRange = stream.colorRange?.takeIf { it.isNotBlank() },
                    bitDepth = stream.bitDepth?.takeIf { it > 0 },
                )
            },
            audio = audioStream?.let { stream ->
                AudioSpec(
                    codec = stream.codec.takeIf { it.isNotBlank() },
                    channels = stream.channels?.takeIf { it > 0 },
                    channelLayout = stream.channelLayout?.takeIf { it.isNotBlank() },
                    sampleRate = stream.sampleRate?.takeIf { it > 0 },
                    bitRate = stream.bitRate?.takeIf { it > 0 },
                    profile = stream.profile?.takeIf { it.isNotBlank() },
                )
            },
            embeddedSubtitleCount = subtitles.count { !it.isExternal },
            externalSubtitleCount = subtitles.count { it.isExternal },
        )
    }

    private fun MediaItemDto.toSeasonInfo(): SeasonInfo? {
        if (id.isBlank()) return null
        return SeasonInfo(
            id = id,
            name = name,
            seasonNumber = indexNumber ?: parentIndexNumber,
            episodeCount = childCount,
            played = userData?.played == true,
        )
    }

    private fun MediaItemDto.toEpisodeInfo(seriesId: String): EpisodeInfo? {
        if (id.isBlank()) return null
        rememberEpisodeSeries(id, seriesId)
        val data = userData
        val firstSource = mediaSources.firstOrNull()
        val sourceInfo = firstSource?.toMediaSourceInfo(fallbackId = id)
        return EpisodeInfo(
            id = id,
            name = name,
            overview = overview,
            seasonNumber = parentIndexNumber,
            episodeNumber = indexNumber,
            runTimeTicks = runTimeTicks?.coerceAtLeast(0L) ?: 0L,
            imageTag = imageTags?.primary?.takeIf { it.isNotBlank() },
            userData = DetailUserData(
                played = data?.played == true,
                playedPercentage = data?.playedPercentage,
                isFavorite = data?.isFavorite == true,
                playbackPositionTicks = data?.playbackPositionTicks?.coerceAtLeast(0L) ?: 0L,
                playCount = data?.playCount?.coerceAtLeast(0) ?: 0,
            ),
            sizeBytes = sourceInfo?.sizeBytes?.takeIf { it > 0L }
                ?: firstSource?.size?.takeIf { it > 0L },
            mediaSourceId = firstSource?.id?.takeIf { it.isNotBlank() },
            mediaSource = sourceInfo,
        )
    }

    private fun mapError(throwable: Throwable): DetailLoadError = when (throwable) {
        is HttpException -> when (throwable.code()) {
            401, 403 -> DetailLoadError.Unauthorized
            in 500..599 -> DetailLoadError.ServerError
            else -> DetailLoadError.InvalidResponse
        }
        is SerializationException -> DetailLoadError.InvalidResponse
        else -> when (com.neko.tv.core.network.TransportErrorClassifier.classify(throwable)) {
            com.neko.tv.core.network.TransportErrorCategory.TLS_CERTIFICATE ->
                DetailLoadError.TlsCertificate
            com.neko.tv.core.network.TransportErrorCategory.TIMEOUT -> DetailLoadError.Timeout
            com.neko.tv.core.network.TransportErrorCategory.UNREACHABLE ->
                if (throwable is IOException) DetailLoadError.Unreachable else DetailLoadError.Unknown
        }
    }

    companion object {
        const val RECOMMENDATION_MATCH_TTL_MILLIS = 10L * 60L * 1000L
        const val RECOMMENDATION_MISS_TTL_MILLIS = 2L * 60L * 1000L
        private const val MATCH_MISS = ""
        private const val RECOMMENDATION_FIELDS = "ProductionYear,OriginalTitle"
    }
}
