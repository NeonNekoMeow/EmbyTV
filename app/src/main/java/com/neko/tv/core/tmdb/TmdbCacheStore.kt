package com.neko.tv.core.tmdb

import android.content.Context
import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.cache.AtomicJsonFile
import com.neko.tv.core.network.cache.PersistentTtlCache
import com.neko.tv.core.network.cache.PersistentTtlCodec
import com.neko.tv.core.network.cache.PersistentTtlEntry
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Disk-backed 24h cache for TMDB metadata (config base URL, details, seasons, resolved search
 * ids). Entries expire exactly 24h after the write timestamp; reads never extend the TTL.
 * The JSON file lives under `filesDir/external_cache/` so it survives process restarts and
 * device reboots. Failures/corrupt files are silently ignored; no API keys or URLs are stored.
 */
class TmdbCacheStore internal constructor(
    file: AtomicJsonFile,
    wallClock: WallClock,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    debounceMillis: Long = PersistentTtlCache.DEFAULT_DEBOUNCE_MILLIS,
) {
    internal constructor(
        file: File,
        wallClock: WallClock,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        debounceMillis: Long = PersistentTtlCache.DEFAULT_DEBOUNCE_MILLIS,
    ) : this(AtomicJsonFile(file), wallClock, ioDispatcher, debounceMillis)

    private val cache = PersistentTtlCache(
        file = file,
        wallClock = wallClock,
        codec = TmdbCacheCodec,
        maxEntries = MAX_ENTRIES,
        ttlMillis = TTL_MILLIS,
        ioDispatcher = ioDispatcher,
        debounceMillis = debounceMillis,
    )

    suspend fun getConfig(key: String): String? =
        (cache.get(key) as? TmdbCachedValue.Config)?.baseUrl

    suspend fun putConfig(key: String, baseUrl: String) {
        cache.put(key, TmdbCachedValue.Config(baseUrl))
    }

    suspend fun getMetadata(key: String): TmdbMetadata? =
        (cache.get(key) as? TmdbCachedValue.Metadata)?.metadata

    suspend fun putMetadata(key: String, metadata: TmdbMetadata) {
        cache.put(key, TmdbCachedValue.Metadata(metadata))
    }

    suspend fun getImagePaths(key: String): TmdbImagePaths? =
        (cache.get(key) as? TmdbCachedValue.ImagePaths)?.paths

    suspend fun putImagePaths(key: String, paths: TmdbImagePaths) {
        cache.put(key, TmdbCachedValue.ImagePaths(paths))
    }

    suspend fun getSeason(key: String): Map<Int, TmdbEpisode>? =
        (cache.get(key) as? TmdbCachedValue.Season)?.episodes

    suspend fun putSeason(key: String, episodes: Map<Int, TmdbEpisode>) {
        cache.put(key, TmdbCachedValue.Season(episodes))
    }

    suspend fun getSearchId(key: String): Int? =
        (cache.get(key) as? TmdbCachedValue.SearchId)?.id

    suspend fun putSearchId(key: String, id: Int) {
        cache.put(key, TmdbCachedValue.SearchId(id))
    }

    suspend fun clear() {
        cache.clear()
    }

    suspend fun flush() {
        cache.flush()
    }

    companion object {
        const val FILE_RELATIVE_PATH = "external_cache/tmdb_v1.json"
        const val VERSION = 2
        const val TTL_MILLIS: Long = 24L * 60L * 60L * 1000L
        const val MAX_ENTRIES = 500
    }
}

private sealed interface TmdbCachedValue {
    data class Config(val baseUrl: String) : TmdbCachedValue
    data class Metadata(val metadata: TmdbMetadata) : TmdbCachedValue
    data class Season(val episodes: Map<Int, TmdbEpisode>) : TmdbCachedValue
    data class SearchId(val id: Int) : TmdbCachedValue
    data class ImagePaths(val paths: TmdbImagePaths) : TmdbCachedValue
}

private object TmdbCacheCodec : PersistentTtlCodec<TmdbCachedValue> {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    override fun encode(entries: List<PersistentTtlEntry<TmdbCachedValue>>): String =
        json.encodeToString(
            TmdbCacheFile.serializer(),
            TmdbCacheFile(
                version = TmdbCacheStore.VERSION,
                entries = entries.map { it.toCacheEntry() },
            ),
        )

    override fun decode(text: String): List<PersistentTtlEntry<TmdbCachedValue>>? {
        val parsed = runCatching {
            json.decodeFromString(TmdbCacheFile.serializer(), text)
        }.getOrNull() ?: return null
        if (parsed.version != TmdbCacheStore.VERSION) return null
        return parsed.entries.mapNotNull { entry ->
            val value = entry.toValue() ?: return@mapNotNull null
            PersistentTtlEntry(
                key = entry.key,
                value = value,
                storedAtEpochMs = entry.storedAtEpochMs,
                expiresAtEpochMs = entry.expiresAtEpochMs,
            )
        }
    }
}

private fun PersistentTtlEntry<TmdbCachedValue>.toCacheEntry(): TmdbCacheEntry {
    val cached = value
    return when (cached) {
        is TmdbCachedValue.Config -> TmdbCacheEntry(
            key = key,
            storedAtEpochMs = storedAtEpochMs,
            expiresAtEpochMs = expiresAtEpochMs,
            configBaseUrl = cached.baseUrl,
        )
        is TmdbCachedValue.Metadata -> TmdbCacheEntry(
            key = key,
            storedAtEpochMs = storedAtEpochMs,
            expiresAtEpochMs = expiresAtEpochMs,
            metadata = cached.metadata.toSnapshot(),
        )
        is TmdbCachedValue.Season -> TmdbCacheEntry(
            key = key,
            storedAtEpochMs = storedAtEpochMs,
            expiresAtEpochMs = expiresAtEpochMs,
            season = TmdbSeasonSnapshot(cached.episodes.values.map { it.toSnapshot() }),
        )
        is TmdbCachedValue.SearchId -> TmdbCacheEntry(
            key = key,
            storedAtEpochMs = storedAtEpochMs,
            expiresAtEpochMs = expiresAtEpochMs,
            searchTmdbId = cached.id,
        )
        is TmdbCachedValue.ImagePaths -> TmdbCacheEntry(
            key = key,
            storedAtEpochMs = storedAtEpochMs,
            expiresAtEpochMs = expiresAtEpochMs,
            imagePosterPath = cached.paths.posterPath,
            imageBackdropPath = cached.paths.backdropPath,
            imageLogoPath = cached.paths.logoPath,
        )
    }
}

private fun TmdbCacheEntry.toValue(): TmdbCachedValue? = when {
    configBaseUrl != null -> configBaseUrl.takeIf { it.isNotBlank() }?.let { TmdbCachedValue.Config(it) }
    metadata != null -> TmdbCachedValue.Metadata(metadata.toDomain())
    season != null -> TmdbCachedValue.Season(
        season.episodes.associate { it.episodeNumber to it.toDomain() },
    )
    searchTmdbId != null -> searchTmdbId.takeIf { it > 0 }?.let { TmdbCachedValue.SearchId(it) }
    imagePosterPath != null || imageBackdropPath != null || imageLogoPath != null ->
        TmdbCachedValue.ImagePaths(
            TmdbImagePaths(
                posterPath = imagePosterPath,
                backdropPath = imageBackdropPath,
                logoPath = imageLogoPath,
            ),
        )
    else -> null
}

@Serializable
internal data class TmdbCacheFile(
    val version: Int = TmdbCacheStore.VERSION,
    val entries: List<TmdbCacheEntry> = emptyList(),
)

@Serializable
internal data class TmdbCacheEntry(
    val key: String = "",
    val storedAtEpochMs: Long = 0L,
    val expiresAtEpochMs: Long = 0L,
    val configBaseUrl: String? = null,
    val metadata: TmdbMetadataSnapshot? = null,
    val season: TmdbSeasonSnapshot? = null,
    val searchTmdbId: Int? = null,
    val imagePosterPath: String? = null,
    val imageBackdropPath: String? = null,
    val imageLogoPath: String? = null,
)

@Serializable
internal data class TmdbMetadataSnapshot(
    val tmdbId: Int? = null,
    val mediaType: String = "",
    val title: String? = null,
    val originalTitle: String? = null,
    val overview: String? = null,
    val genres: List<String> = emptyList(),
    val runtimeMinutes: Int? = null,
    val firstAirDate: String? = null,
    val certification: String? = null,
    val countries: List<String> = emptyList(),
    val languages: List<String> = emptyList(),
    val tmdbRating: Double? = null,
    val imdbRating: Double? = null,
    val rottenTomatoes: Double? = null,
    val metacritic: Double? = null,
    val imdbId: String? = null,
    val backdropPath: String? = null,
    val posterPath: String? = null,
    val logoPath: String? = null,
    val cast: List<TmdbCastSnapshot> = emptyList(),
    val directors: List<String> = emptyList(),
    val writers: List<String> = emptyList(),
    val seasons: List<TmdbSeasonSnapshotItem> = emptyList(),
    val crew: List<TmdbCrewSnapshot> = emptyList(),
    val recommendations: List<TmdbRecommendationSnapshot> = emptyList(),
)

@Serializable
internal data class TmdbRecommendationSnapshot(
    val tmdbId: Int = 0,
    val mediaType: String = "",
    val title: String = "",
    val originalTitle: String? = null,
    val year: Int? = null,
    val overview: String? = null,
    val posterPath: String? = null,
    val backdropPath: String? = null,
    val rating: Double? = null,
)

@Serializable
internal data class TmdbCastSnapshot(
    val name: String = "",
    val character: String? = null,
    val profilePath: String? = null,
    val order: Int = 0,
    val id: Int? = null,
)

@Serializable
internal data class TmdbCrewSnapshot(
    val id: Int? = null,
    val name: String = "",
    val job: String? = null,
    val profilePath: String? = null,
)

@Serializable
internal data class TmdbSeasonSnapshotItem(
    val seasonNumber: Int = 0,
    val name: String = "",
    val airDate: String? = null,
    val episodeCount: Int = 0,
    val posterPath: String? = null,
)

@Serializable
internal data class TmdbEpisodeSnapshot(
    val episodeNumber: Int = 0,
    val name: String = "",
    val overview: String? = null,
    val runtimeMinutes: Int? = null,
    val stillPath: String? = null,
    val airDate: String? = null,
)

@Serializable
internal data class TmdbSeasonSnapshot(
    val episodes: List<TmdbEpisodeSnapshot> = emptyList(),
)

private fun TmdbMetadata.toSnapshot(): TmdbMetadataSnapshot = TmdbMetadataSnapshot(
    tmdbId = tmdbId,
    mediaType = mediaType,
    title = title,
    originalTitle = originalTitle,
    overview = overview,
    genres = genres,
    runtimeMinutes = runtimeMinutes,
    firstAirDate = firstAirDate,
    certification = certification,
    countries = countries,
    languages = languages,
    tmdbRating = tmdbRating,
    imdbRating = imdbRating,
    rottenTomatoes = rottenTomatoes,
    metacritic = metacritic,
    imdbId = imdbId,
    backdropPath = backdropPath,
    posterPath = posterPath,
    logoPath = logoPath,
    cast = cast.map { TmdbCastSnapshot(it.name, it.character, it.profilePath, it.order, it.id) },
    directors = directors,
    writers = writers,
    seasons = seasons.map {
        TmdbSeasonSnapshotItem(it.seasonNumber, it.name, it.airDate, it.episodeCount, it.posterPath)
    },
    crew = crew.map { TmdbCrewSnapshot(it.id, it.name, it.job, it.profilePath) },
    recommendations = recommendations.map {
        TmdbRecommendationSnapshot(
            tmdbId = it.tmdbId,
            mediaType = it.mediaType,
            title = it.title,
            originalTitle = it.originalTitle,
            year = it.year,
            overview = it.overview,
            posterPath = it.posterPath,
            backdropPath = it.backdropPath,
            rating = it.rating,
        )
    },
)

private fun TmdbMetadataSnapshot.toDomain(): TmdbMetadata = TmdbMetadata(
    tmdbId = tmdbId,
    mediaType = mediaType,
    title = title,
    originalTitle = originalTitle,
    overview = overview,
    genres = genres,
    runtimeMinutes = runtimeMinutes,
    firstAirDate = firstAirDate,
    certification = certification,
    countries = countries,
    languages = languages,
    tmdbRating = tmdbRating,
    imdbRating = imdbRating,
    rottenTomatoes = rottenTomatoes,
    metacritic = metacritic,
    imdbId = imdbId,
    backdropPath = backdropPath,
    posterPath = posterPath,
    logoPath = logoPath,
    cast = cast.map { TmdbCastMember(it.name, it.character, it.profilePath, it.order, it.id) },
    directors = directors,
    writers = writers,
    seasons = seasons.map {
        TmdbSeason(it.seasonNumber, it.name, it.airDate, it.episodeCount, it.posterPath)
    },
    crew = crew.map { TmdbCrewMember(it.id, it.name, it.job, it.profilePath) },
    recommendations = recommendations.map {
        TmdbRecommendation(
            tmdbId = it.tmdbId,
            mediaType = it.mediaType,
            title = it.title,
            originalTitle = it.originalTitle,
            year = it.year,
            overview = it.overview,
            posterPath = it.posterPath,
            backdropPath = it.backdropPath,
            rating = it.rating,
        )
    },
)

private fun TmdbEpisode.toSnapshot(): TmdbEpisodeSnapshot = TmdbEpisodeSnapshot(
    episodeNumber = episodeNumber,
    name = name,
    overview = overview,
    runtimeMinutes = runtimeMinutes,
    stillPath = stillPath,
    airDate = airDate,
)

private fun TmdbEpisodeSnapshot.toDomain(): TmdbEpisode = TmdbEpisode(
    episodeNumber = episodeNumber,
    name = name,
    overview = overview,
    runtimeMinutes = runtimeMinutes,
    stillPath = stillPath,
    airDate = airDate,
)

@Module
@InstallIn(SingletonComponent::class)
object TmdbCacheModule {
    @Provides
    @Singleton
    fun provideTmdbCacheStore(
        @ApplicationContext context: Context,
        wallClock: WallClock,
    ): TmdbCacheStore = TmdbCacheStore(
        AtomicJsonFile(File(context.filesDir, TmdbCacheStore.FILE_RELATIVE_PATH)),
        wallClock,
        Dispatchers.IO,
    )
}
