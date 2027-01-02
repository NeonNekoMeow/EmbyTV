package com.neko.tv.core.tmdb

import android.content.Context
import com.neko.tv.core.common.WallClock
import com.neko.tv.core.network.cache.AtomicJsonFile
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val file: AtomicJsonFile,
    private val wallClock: WallClock,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    internal constructor(
        file: File,
        wallClock: WallClock,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(AtomicJsonFile(file), wallClock, ioDispatcher)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }
    private val mutex = Mutex()
    private val entries = LinkedHashMap<String, StoredTmdb>(16, 0.75f, true)
    private var loaded = false

    suspend fun getConfig(key: String): String? =
        (getValue(key) as? TmdbCachedValue.Config)?.baseUrl

    suspend fun putConfig(key: String, baseUrl: String) {
        putValue(key, TmdbCachedValue.Config(baseUrl))
    }

    suspend fun getMetadata(key: String): TmdbMetadata? =
        (getValue(key) as? TmdbCachedValue.Metadata)?.metadata

    suspend fun putMetadata(key: String, metadata: TmdbMetadata) {
        putValue(key, TmdbCachedValue.Metadata(metadata))
    }

    suspend fun getImagePaths(key: String): TmdbImagePaths? =
        (getValue(key) as? TmdbCachedValue.ImagePaths)?.paths

    suspend fun putImagePaths(key: String, paths: TmdbImagePaths) {
        putValue(key, TmdbCachedValue.ImagePaths(paths))
    }

    suspend fun getSeason(key: String): Map<Int, TmdbEpisode>? =
        (getValue(key) as? TmdbCachedValue.Season)?.episodes

    suspend fun putSeason(key: String, episodes: Map<Int, TmdbEpisode>) {
        putValue(key, TmdbCachedValue.Season(episodes))
    }

    suspend fun getSearchId(key: String): Int? =
        (getValue(key) as? TmdbCachedValue.SearchId)?.id

    suspend fun putSearchId(key: String, id: Int) {
        putValue(key, TmdbCachedValue.SearchId(id))
    }

    suspend fun clear() {
        mutex.withLock {
            ensureLoadedLocked()
            entries.clear()
            withContext(ioDispatcher) {
                if (!file.delete()) {
                    val empty = json.encodeToString(
                        TmdbCacheFile.serializer(),
                        TmdbCacheFile(version = VERSION, entries = emptyList()),
                    )
                    file.writeText(empty)
                }
            }
        }
    }

    private suspend fun getValue(key: String): TmdbCachedValue? = mutex.withLock {
        ensureLoadedLocked()
        val stored = entries[key] ?: return@withLock null
        if (!isEntryFresh(stored.storedAtEpochMs, stored.expiresAtEpochMs, wallClock.nowMillis())) {
            entries.remove(key)
            null
        } else {
            stored.value
        }
    }

    private suspend fun putValue(key: String, value: TmdbCachedValue) {
        mutex.withLock {
            ensureLoadedLocked()
            val now = wallClock.nowMillis()
            val expiresAt = if (now > Long.MAX_VALUE - TTL_MILLIS) Long.MAX_VALUE else now + TTL_MILLIS
            entries[key] = StoredTmdb(value, now, expiresAt)
            trimToCapacityLocked()
            persistLocked()
        }
    }

    private suspend fun ensureLoadedLocked() {
        if (loaded) return
        val text = withContext(ioDispatcher) { file.readTextOrNull() }
        if (!text.isNullOrBlank()) {
            val parsed = runCatching {
                json.decodeFromString(TmdbCacheFile.serializer(), text)
            }.getOrNull()
            if (parsed != null && parsed.version == VERSION) {
                val now = wallClock.nowMillis()
                parsed.entries.forEach { entry ->
                    if (entry.key.isBlank()) return@forEach
                    if (!isEntryFresh(entry.storedAtEpochMs, entry.expiresAtEpochMs, now)) return@forEach
                    val value = entry.toValue() ?: return@forEach
                    entries[entry.key] = StoredTmdb(value, entry.storedAtEpochMs, entry.expiresAtEpochMs)
                }
                trimToCapacityLocked()
            }
        }
        loaded = true
    }

    private suspend fun persistLocked() {
        val record = TmdbCacheFile(
            version = VERSION,
            entries = entries.map { (key, stored) -> stored.toEntry(key) },
        )
        val payload = json.encodeToString(TmdbCacheFile.serializer(), record)
        withContext(ioDispatcher) { file.writeText(payload) }
    }

    private fun trimToCapacityLocked() {
        while (entries.size > MAX_ENTRIES) {
            val iterator = entries.entries.iterator()
            if (!iterator.hasNext()) break
            iterator.next()
            iterator.remove()
        }
    }

    private fun isEntryFresh(storedAt: Long, expiresAt: Long, now: Long): Boolean {
        if (storedAt < 0L || storedAt > now) return false
        if (expiresAt <= storedAt) return false
        if (expiresAt - storedAt > TTL_MILLIS) return false
        if (now - storedAt >= TTL_MILLIS) return false
        return now < expiresAt
    }

    private sealed interface TmdbCachedValue {
        data class Config(val baseUrl: String) : TmdbCachedValue
        data class Metadata(val metadata: TmdbMetadata) : TmdbCachedValue
        data class Season(val episodes: Map<Int, TmdbEpisode>) : TmdbCachedValue
        data class SearchId(val id: Int) : TmdbCachedValue
        data class ImagePaths(val paths: TmdbImagePaths) : TmdbCachedValue
    }

    private data class StoredTmdb(
        val value: TmdbCachedValue,
        val storedAtEpochMs: Long,
        val expiresAtEpochMs: Long,
    ) {
        fun toEntry(key: String): TmdbCacheEntry = when (value) {
            is TmdbCachedValue.Config -> TmdbCacheEntry(
                key = key,
                storedAtEpochMs = storedAtEpochMs,
                expiresAtEpochMs = expiresAtEpochMs,
                configBaseUrl = value.baseUrl,
            )
            is TmdbCachedValue.Metadata -> TmdbCacheEntry(
                key = key,
                storedAtEpochMs = storedAtEpochMs,
                expiresAtEpochMs = expiresAtEpochMs,
                metadata = value.metadata.toSnapshot(),
            )
            is TmdbCachedValue.Season -> TmdbCacheEntry(
                key = key,
                storedAtEpochMs = storedAtEpochMs,
                expiresAtEpochMs = expiresAtEpochMs,
                season = TmdbSeasonSnapshot(value.episodes.values.map { it.toSnapshot() }),
            )
            is TmdbCachedValue.SearchId -> TmdbCacheEntry(
                key = key,
                storedAtEpochMs = storedAtEpochMs,
                expiresAtEpochMs = expiresAtEpochMs,
                searchTmdbId = value.id,
            )
            is TmdbCachedValue.ImagePaths -> TmdbCacheEntry(
                key = key,
                storedAtEpochMs = storedAtEpochMs,
                expiresAtEpochMs = expiresAtEpochMs,
                imagePosterPath = value.paths.posterPath,
                imageBackdropPath = value.paths.backdropPath,
                imageLogoPath = value.paths.logoPath,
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

    companion object {
        const val FILE_RELATIVE_PATH = "external_cache/tmdb_v1.json"
        const val VERSION = 2
        const val TTL_MILLIS: Long = 24L * 60L * 60L * 1000L
        const val MAX_ENTRIES = 500
    }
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
    cast = cast.map { TmdbCastSnapshot(it.name, it.character, it.profilePath, it.order, it.id) },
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
