package com.neko.tv.core.tmdb

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Lookup inputs resolved from an Emby item (ProviderIds first, title+year fallback). */
data class TmdbLookupRequest(
    val mediaType: String,
    val tmdbId: Int? = null,
    val imdbId: String? = null,
    val title: String = "",
    val originalTitle: String? = null,
    val year: Int? = null,
)

/** UI-facing TMDB metadata; every field is nullable/empty when TMDB has no real value. */
data class TmdbMetadata(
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
    val cast: List<TmdbCastMember> = emptyList(),
    val directors: List<String> = emptyList(),
    val writers: List<String> = emptyList(),
    val seasons: List<TmdbSeason> = emptyList(),
    // Raw crew entries with TMDB person ids/profile paths for cast-card avatars.
    val crew: List<TmdbCrewMember> = emptyList(),
    // TMDB recommendations (fallback to /similar when the detail append returns none).
    val recommendations: List<TmdbRecommendation> = emptyList(),
)

/** Lightweight TMDB artwork paths used for TMDB-first card/hero images (24h cached). */
data class TmdbImagePaths(
    val posterPath: String? = null,
    val backdropPath: String? = null,
    val logoPath: String? = null,
) {
    val hasAny: Boolean
        get() = !posterPath.isNullOrBlank() || !backdropPath.isNullOrBlank() || !logoPath.isNullOrBlank()
}

private data class TmdbLogoCandidate(val path: String, val language: String, val votes: Double)

private fun tmdbLogoLanguageRank(language: String): Int = when {
    language.startsWith("zh") -> 0
    language.startsWith("en") -> 1
    language.isEmpty() || language == "xx" -> 2
    else -> 3
}

/**
 * Picks the hero logo from TMDB `images.logos`: PNG only (Coil has no SVG decoder), preferring
 * Chinese, then English, then language-neutral art, then other languages, highest vote first.
 */
fun selectTmdbLogoPath(logos: List<TmdbLogoDto>): String? {
    val candidates = logos.mapNotNull { logo ->
        val path = logo.filePath?.trim()?.takeIf {
            it.startsWith("/") && it.endsWith(".png", ignoreCase = true)
        } ?: return@mapNotNull null
        val language = logo.iso6391?.trim()?.lowercase().orEmpty()
        TmdbLogoCandidate(path, language, logo.voteAverage ?: 0.0)
    }
    if (candidates.isEmpty()) return null
    return candidates.minWith(
        compareBy<TmdbLogoCandidate> { tmdbLogoLanguageRank(it.language) }
            .thenByDescending { it.votes }
            .thenBy { it.path },
    ).path
}

/** Builds a TMDB image URL from the configured base URL; null when any input is missing. */
fun tmdbArtworkUrl(baseUrl: String?, size: String, path: String?): String? {
    val base = baseUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val cleanPath = path?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (!cleanPath.startsWith("/")) return null
    val normalizedBase = if (base.endsWith("/")) base else "$base/"
    return "$normalizedBase$size$cleanPath"
}

/** Case-insensitive Emby `ProviderIds` TMDB id extraction. */
fun tmdbIdFromProviderIds(providerIds: Map<String, String>): Int? {
    if (providerIds.isEmpty()) return null
    val raw = providerIds.entries
        .firstOrNull { (key, _) ->
            key.equals("Tmdb", ignoreCase = true) || key.equals("TheMovieDb", ignoreCase = true)
        }
        ?.value
        ?.trim()
        .orEmpty()
    return raw.toIntOrNull()?.takeIf { it > 0 }
}

/** Card artwork target (mediaType, tmdbId) for movies/series only; episodes keep Emby artwork. */
fun tmdbArtworkTarget(itemType: String, providerIds: Map<String, String>): Pair<String, Int>? {
    val normalized = itemType.trim().lowercase()
    val mediaType = when (normalized) {
        "movie" -> "movie"
        "series" -> "tv"
        else -> return null
    }
    val id = tmdbIdFromProviderIds(providerIds) ?: return null
    return mediaType to id
}

/** TMDB media type for an Emby item type; episodes resolve against their parent series (tv). */
fun tmdbMediaTypeForItem(itemType: String, hasSeriesId: Boolean = false): String {
    val normalized = itemType.trim().lowercase()
    return if (normalized == "series" || normalized == "season" || normalized == "episode" || hasSeriesId) {
        "tv"
    } else {
        "movie"
    }
}

/** One TMDB recommendation shown on the detail page (all display fields nullable/missing-safe). */
data class TmdbRecommendation(
    val tmdbId: Int,
    val mediaType: String,
    val title: String,
    val originalTitle: String? = null,
    val year: Int? = null,
    val overview: String? = null,
    val posterPath: String? = null,
    val backdropPath: String? = null,
    val rating: Double? = null,
) {
    val key: String get() = "$mediaType:$tmdbId"
}

data class TmdbCastMember(
    val name: String,
    val character: String? = null,
    val profilePath: String? = null,
    val order: Int = 0,
    val id: Int? = null,
)

data class TmdbCrewMember(
    val id: Int? = null,
    val name: String,
    val job: String? = null,
    val profilePath: String? = null,
)

data class TmdbSeason(
    val seasonNumber: Int,
    val name: String,
    val airDate: String? = null,
    val episodeCount: Int = 0,
    val posterPath: String? = null,
)

data class TmdbEpisode(
    val episodeNumber: Int,
    val name: String = "",
    val overview: String? = null,
    val runtimeMinutes: Int? = null,
    val stillPath: String? = null,
    val airDate: String? = null,
)

/** Abstraction used by DetailViewModel; default no-op keeps existing JVM tests network-free. */
interface TmdbDataSource {
    suspend fun isConfigured(): Boolean = false

    suspend fun imageBaseUrl(): String? = null

    suspend fun lookupMetadata(request: TmdbLookupRequest): TmdbMetadata? = null

    suspend fun lookupImagePaths(mediaType: String, tmdbId: Int): TmdbImagePaths? = null

    suspend fun getSeasonEpisodes(tmdbId: Int, seasonNumber: Int): Map<Int, TmdbEpisode> = emptyMap()

    suspend fun invalidateCache() {}
}

object NoOpTmdbDataSource : TmdbDataSource {
    override suspend fun isConfigured(): Boolean = false
}

// --- Raw TMDB API DTOs (v3, language=zh-CN) ---

@Serializable
data class TmdbConfigurationDto(
    val images: TmdbImagesConfigDto? = null,
)

@Serializable
data class TmdbImagesConfigDto(
    @SerialName("secure_base_url") val secureBaseUrl: String? = null,
    @SerialName("base_url") val baseUrl: String? = null,
)

@Serializable
data class TmdbGenreDto(
    val id: Int = 0,
    val name: String = "",
)

@Serializable
data class TmdbExternalIdsDto(
    @SerialName("imdb_id") val imdbId: String? = null,
)

@Serializable
data class TmdbCastDto(
    val name: String = "",
    val character: String? = null,
    @SerialName("profile_path") val profilePath: String? = null,
    val order: Int = 0,
    val id: Int = 0,
)

@Serializable
data class TmdbCrewDto(
    val name: String = "",
    val job: String? = null,
    val department: String? = null,
    @SerialName("profile_path") val profilePath: String? = null,
    val id: Int = 0,
)

@Serializable
data class TmdbCreditsDto(
    val cast: List<TmdbCastDto> = emptyList(),
    val crew: List<TmdbCrewDto> = emptyList(),
)

@Serializable
data class TmdbContentRatingDto(
    @SerialName("iso_3166_1") val iso31661: String = "",
    val rating: String = "",
)

@Serializable
data class TmdbContentRatingsDto(
    val results: List<TmdbContentRatingDto> = emptyList(),
)

@Serializable
data class TmdbReleaseDateDto(
    val certification: String = "",
    val type: Int = 0,
)

@Serializable
data class TmdbReleaseDateCountryDto(
    @SerialName("iso_3166_1") val country: String = "",
    @SerialName("release_dates") val releaseDates: List<TmdbReleaseDateDto> = emptyList(),
)

@Serializable
data class TmdbReleaseDatesDto(
    val results: List<TmdbReleaseDateCountryDto> = emptyList(),
)

@Serializable
data class TmdbSeasonDto(
    @SerialName("season_number") val seasonNumber: Int = 0,
    val name: String = "",
    @SerialName("air_date") val airDate: String? = null,
    @SerialName("episode_count") val episodeCount: Int = 0,
    @SerialName("poster_path") val posterPath: String? = null,
)

@Serializable
data class TmdbEpisodeDto(
    @SerialName("episode_number") val episodeNumber: Int = 0,
    val name: String = "",
    val overview: String? = null,
    val runtime: Int? = null,
    @SerialName("still_path") val stillPath: String? = null,
    @SerialName("air_date") val airDate: String? = null,
)

@Serializable
data class TmdbSeasonDetailsDto(
    val episodes: List<TmdbEpisodeDto> = emptyList(),
)

@Serializable
data class TmdbSearchItemDto(
    val id: Int = 0,
    val name: String? = null,
    val title: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
) {
    fun displayTitle(): String = name?.takeIf { it.isNotBlank() } ?: title.orEmpty()
}

@Serializable
data class TmdbSearchResponseDto(
    val results: List<TmdbSearchItemDto> = emptyList(),
)

@Serializable
data class TmdbRecommendationsDto(
    val results: List<TmdbRecommendationDto> = emptyList(),
)

@Serializable
data class TmdbRecommendationDto(
    val id: Int = 0,
    @SerialName("media_type") val mediaType: String? = null,
    val name: String? = null,
    val title: String? = null,
    @SerialName("original_name") val originalName: String? = null,
    @SerialName("original_title") val originalTitle: String? = null,
    val overview: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    val adult: Boolean? = null,
)

@Serializable
data class TmdbDetailsDto(
    val id: Int = 0,
    val name: String? = null,
    val title: String? = null,
    @SerialName("original_name") val originalName: String? = null,
    @SerialName("original_title") val originalTitle: String? = null,
    val overview: String? = null,
    val genres: List<TmdbGenreDto> = emptyList(),
    val runtime: Int? = null,
    @SerialName("episode_run_time") val episodeRunTime: List<Int> = emptyList(),
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("external_ids") val externalIds: TmdbExternalIdsDto? = null,
    val credits: TmdbCreditsDto? = null,
    @SerialName("content_ratings") val contentRatings: TmdbContentRatingsDto? = null,
    @SerialName("release_dates") val releaseDates: TmdbReleaseDatesDto? = null,
    val seasons: List<TmdbSeasonDto> = emptyList(),
    // Optional aggregate rating fields (present only when a proxy adds them).
    @SerialName("imdb_rating") val imdbRating: Double? = null,
    @SerialName("rotten_tomatoes") val rottenTomatoes: Double? = null,
    val metacritic: Double? = null,
    @SerialName("production_countries") val productionCountries: List<TmdbCountryDto> = emptyList(),
    @SerialName("spoken_languages") val spokenLanguages: List<TmdbLanguageDto> = emptyList(),
    // Present when `append_to_response` includes `recommendations`.
    val recommendations: TmdbRecommendationsDto? = null,
    // Present when `append_to_response` includes `images`.
    val images: TmdbMediaImagesDto? = null,
)

@Serializable
data class TmdbMediaImagesDto(
    val logos: List<TmdbLogoDto> = emptyList(),
)

@Serializable
data class TmdbLogoDto(
    @SerialName("file_path") val filePath: String? = null,
    @SerialName("iso_639_1") val iso6391: String? = null,
    @SerialName("vote_average") val voteAverage: Double? = null,
)

@Serializable
data class TmdbCountryDto(
    @SerialName("iso_3166_1") val iso31661: String = "",
    val name: String = "",
)

@Serializable
data class TmdbLanguageDto(
    @SerialName("iso_639_1") val iso6391: String = "",
    val name: String = "",
    @SerialName("english_name") val englishName: String? = null,
)

/** Pure DTO -> UI model mapping; no network/Android dependencies. */
object TmdbMappers {

    fun toMetadata(dto: TmdbDetailsDto, mediaType: String): TmdbMetadata {
        val isTv = mediaType.equals("tv", ignoreCase = true)
        val title = (if (isTv) dto.name else dto.title)?.trim()?.takeIf { it.isNotEmpty() }
        val original = (if (isTv) dto.originalName else dto.originalTitle)?.trim()?.takeIf { it.isNotEmpty() }
        val runtime = if (isTv) {
            dto.episodeRunTime.firstOrNull { it > 0 }
        } else {
            dto.runtime?.takeIf { it > 0 }
        }
        val date = (if (isTv) dto.firstAirDate else dto.releaseDate)?.trim()?.takeIf { it.isNotEmpty() }
        val cast = dto.credits?.cast.orEmpty()
            .filter { it.name.isNotBlank() }
            .sortedBy { it.order }
            .map { member ->
                TmdbCastMember(
                    name = member.name.trim(),
                    character = member.character?.trim()?.takeIf { it.isNotEmpty() },
                    profilePath = member.profilePath?.takeIf { it.isNotBlank() },
                    order = member.order,
                    id = member.id.takeIf { it > 0 },
                )
            }
        val crewDto = dto.credits?.crew.orEmpty().filter { it.name.isNotBlank() }
        val crew = crewDto.map { member ->
            TmdbCrewMember(
                id = member.id.takeIf { it > 0 },
                name = member.name.trim(),
                job = member.job?.trim()?.takeIf { it.isNotEmpty() },
                profilePath = member.profilePath?.takeIf { it.isNotBlank() },
            )
        }
        val directors = crewDto
            .filter { it.job.equals("Director", ignoreCase = true) }
            .map { it.name.trim() }
            .distinct()
        val writers = crewDto
            .filter { job ->
                job.job.equals("Writer", ignoreCase = true) ||
                    job.job.equals("Screenplay", ignoreCase = true) ||
                    job.job.equals("Teleplay", ignoreCase = true)
            }
            .map { it.name.trim() }
            .distinct()
        val countries = dto.productionCountries.map { it.name.trim() }.filter { it.isNotEmpty() }.distinct()
        val languages = dto.spokenLanguages
            .map { language -> language.name.trim().ifEmpty { language.englishName?.trim().orEmpty() } }
            .filter { it.isNotEmpty() }
            .distinct()
        val certification = if (isTv) {
            certificationFromContentRatings(dto.contentRatings)
        } else {
            certificationFromReleaseDates(dto.releaseDates)
        }
        val seasons = dto.seasons
            .map { season ->
                TmdbSeason(
                    seasonNumber = season.seasonNumber,
                    name = season.name.trim(),
                    airDate = season.airDate?.trim()?.takeIf { it.isNotEmpty() },
                    episodeCount = season.episodeCount.coerceAtLeast(0),
                    posterPath = season.posterPath?.takeIf { it.isNotBlank() },
                )
            }
            .sortedBy { it.seasonNumber }
        return TmdbMetadata(
            tmdbId = dto.id.takeIf { it > 0 },
            mediaType = if (isTv) "tv" else "movie",
            title = title,
            originalTitle = original,
            overview = dto.overview?.trim()?.takeIf { it.isNotEmpty() },
            genres = dto.genres.map { it.name.trim() }.filter { it.isNotEmpty() },
            runtimeMinutes = runtime,
            firstAirDate = date,
            certification = certification,
            countries = countries,
            languages = languages,
            tmdbRating = dto.voteAverage?.takeIf { it > 0.0 },
            imdbRating = dto.imdbRating?.takeIf { it > 0.0 },
            rottenTomatoes = dto.rottenTomatoes?.takeIf { it > 0.0 },
            metacritic = dto.metacritic?.takeIf { it > 0.0 },
            imdbId = dto.externalIds?.imdbId?.trim()?.takeIf { it.isNotEmpty() },
            backdropPath = dto.backdropPath?.takeIf { it.isNotBlank() },
            posterPath = dto.posterPath?.takeIf { it.isNotBlank() },
            logoPath = selectTmdbLogoPath(dto.images?.logos.orEmpty()),
            cast = cast,
            directors = directors,
            writers = writers,
            seasons = seasons,
            crew = crew,
            recommendations = toRecommendations(
                dto = dto.recommendations,
                parentMediaType = if (isTv) "tv" else "movie",
                excludeTmdbId = dto.id.takeIf { it > 0 },
            ),
        )
    }

    const val RECOMMENDATION_LIMIT = 12

    /**
     * Maps TMDB `/recommendations` (or `/similar`) results into UI cards.
     * Filters adult/invalid/untitled/self entries, fills the media type from the parent when a
     * recommendation omits `media_type`, deduplicates by `mediaType:id` and caps at 12 items.
     */
    fun toRecommendations(
        dto: TmdbRecommendationsDto?,
        parentMediaType: String,
        excludeTmdbId: Int? = null,
        limit: Int = RECOMMENDATION_LIMIT,
    ): List<TmdbRecommendation> {
        if (limit <= 0) return emptyList()
        val parentType = if (parentMediaType.equals("tv", ignoreCase = true)) "tv" else "movie"
        val seen = HashSet<String>()
        val result = ArrayList<TmdbRecommendation>()
        for (item in dto?.results.orEmpty()) {
            if (result.size >= limit) break
            if (item.adult == true) continue
            val id = item.id
            if (id <= 0) continue
            val rawType = item.mediaType?.trim()?.lowercase()
            val mediaType = if (rawType == "movie" || rawType == "tv") rawType else parentType
            if (mediaType == parentType && excludeTmdbId != null && id == excludeTmdbId) continue
            val isTv = mediaType == "tv"
            val title = (if (isTv) item.name else item.title)?.trim()?.takeIf { it.isNotEmpty() }
                ?: item.title?.trim()?.takeIf { it.isNotEmpty() }
                ?: item.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: continue
            val candidateOriginal = ((if (isTv) item.originalName else item.originalTitle)
                ?: item.originalTitle
                ?: item.originalName)
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it != title }
            val candidateDate = ((if (isTv) item.firstAirDate else item.releaseDate)
                ?: item.releaseDate
                ?: item.firstAirDate)
                ?.trim()
            val year = candidateDate?.take(4)?.toIntOrNull()?.takeIf { it > 1800 }
            val key = "$mediaType:$id"
            if (!seen.add(key)) continue
            result += TmdbRecommendation(
                tmdbId = id,
                mediaType = mediaType,
                title = title,
                originalTitle = candidateOriginal,
                year = year,
                overview = item.overview?.trim()?.takeIf { it.isNotEmpty() },
                posterPath = item.posterPath?.takeIf { it.isNotBlank() },
                backdropPath = item.backdropPath?.takeIf { it.isNotBlank() },
                rating = item.voteAverage?.takeIf { it.isFinite() && it > 0.0 },
            )
        }
        return result
    }

    fun toEpisode(dto: TmdbEpisodeDto): TmdbEpisode? {
        if (dto.episodeNumber <= 0) return null
        return TmdbEpisode(
            episodeNumber = dto.episodeNumber,
            name = dto.name.trim(),
            overview = dto.overview?.trim()?.takeIf { it.isNotEmpty() },
            runtimeMinutes = dto.runtime?.takeIf { it > 0 },
            stillPath = dto.stillPath?.takeIf { it.isNotBlank() },
            airDate = dto.airDate?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    private fun certificationFromContentRatings(dto: TmdbContentRatingsDto?): String? {
        val results = dto?.results.orEmpty().filter { it.rating.isNotBlank() }
        if (results.isEmpty()) return null
        return results.firstOrNull { it.iso31661.equals("CN", ignoreCase = true) }?.rating
            ?: results.firstOrNull { it.iso31661.equals("US", ignoreCase = true) }?.rating
            ?: results.first()?.rating
    }

    private fun certificationFromReleaseDates(dto: TmdbReleaseDatesDto?): String? {
        val countries = dto?.results.orEmpty()
        if (countries.isEmpty()) return null
        val preferred = listOf("CN", "US").mapNotNull { code ->
            countries.firstOrNull { it.country.equals(code, ignoreCase = true) }
        } + countries
        for (country in preferred) {
            val cert = country.releaseDates
                .sortedBy { if (it.type == 3) 0 else 1 }
                .firstOrNull { it.certification.isNotBlank() }
                ?.certification
            if (!cert.isNullOrBlank()) return cert
        }
        return null
    }
}
