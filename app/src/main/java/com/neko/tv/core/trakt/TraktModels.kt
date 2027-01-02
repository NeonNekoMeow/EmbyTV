package com.neko.tv.core.trakt

import kotlin.math.round
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ---------------------------------------------------------------------------------------------
// OAuth device-code DTOs (POST https://auth.trakt.tv/oauth/...)
// ---------------------------------------------------------------------------------------------

@Serializable
data class TraktDeviceCodeRequest(
    @SerialName("client_id") val clientId: String,
)

@Serializable
data class TraktDeviceCodeResponseDto(
    @SerialName("device_code") val deviceCode: String = "",
    @SerialName("user_code") val userCode: String = "",
    @SerialName("verification_url") val verificationUrl: String = "",
    @SerialName("expires_in") val expiresIn: Int = 0,
    val interval: Int = 5,
)

@Serializable
data class TraktDeviceTokenRequest(
    val code: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("client_secret") val clientSecret: String? = null,
)

@Serializable
data class TraktRefreshTokenRequest(
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("client_secret") val clientSecret: String? = null,
    @SerialName("redirect_uri") val redirectUri: String,
    @SerialName("grant_type") val grantType: String,
)

@Serializable
data class TraktRevokeRequest(
    val token: String,
    @SerialName("client_id") val clientId: String,
    @SerialName("client_secret") val clientSecret: String? = null,
)

@Serializable
data class TraktTokenResponseDto(
    @SerialName("access_token") val accessToken: String = "",
    @SerialName("token_type") val tokenType: String = "bearer",
    @SerialName("expires_in") val expiresIn: Long = 0L,
    @SerialName("refresh_token") val refreshToken: String = "",
    val scope: String = "",
    @SerialName("created_at") val createdAt: Long = 0L,
)

// ---------------------------------------------------------------------------------------------
// Scrobble DTOs (POST https://api.trakt.tv/scrobble/start|pause|stop)
// ---------------------------------------------------------------------------------------------

@Serializable
data class TraktIdsDto(
    val trakt: Long? = null,
    val imdb: String? = null,
    val tmdb: Int? = null,
    val tvdb: Int? = null,
)

@Serializable
data class TraktMovieBodyDto(val ids: TraktIdsDto)

@Serializable
data class TraktEpisodeBodyDto(val ids: TraktIdsDto)

@Serializable
data class TraktScrobbleRequestDto(
    val progress: Double,
    val movie: TraktMovieBodyDto? = null,
    val episode: TraktEpisodeBodyDto? = null,
)

// ---------------------------------------------------------------------------------------------
// Domain models
// ---------------------------------------------------------------------------------------------

/** Trakt-compatible external ids gathered from Emby ProviderIds. */
data class TraktIds(
    val trakt: Long? = null,
    val imdb: String? = null,
    val tmdb: Int? = null,
    val tvdb: Int? = null,
) {
    val isEmpty: Boolean
        get() = trakt == null && imdb == null && tmdb == null && tvdb == null
}

/** Playable Trakt item referenced by a scrobble event. */
sealed interface TraktMedia {
    val ids: TraktIds

    data class Movie(override val ids: TraktIds) : TraktMedia
    data class Episode(override val ids: TraktIds) : TraktMedia
}

enum class TraktScrobbleAction {
    START,
    PAUSE,
    STOP,
}

/** One deduplicated start/pause/stop notification handed to the [TraktScrobbleSink]. */
data class TraktScrobbleEvent(
    val action: TraktScrobbleAction,
    val media: TraktMedia,
    val progress: Double,
)

/**
 * Runtime client credentials injected through BuildConfig (blank client id = not configured).
 * Trakt's developer portal now issues PKCE public apps with only a Client ID; the optional
 * client secret is still sent for legacy confidential apps when present.
 */
data class TraktClientCredentials(
    val clientId: String,
    val clientSecret: String,
) {
    val isConfigured: Boolean
        get() = clientId.isNotBlank()
}

/** Persisted OAuth token pair; treats the refresh token as single-use. */
data class TraktStoredSession(
    val accessToken: String,
    val refreshToken: String,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long,
)

/** Device-code response surfaced to the settings dialog (never persisted). */
data class TraktDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int,
)

sealed interface TraktDeviceCodeResult {
    data class Success(val code: TraktDeviceCode) : TraktDeviceCodeResult
    data object NotConfigured : TraktDeviceCodeResult
    data object NetworkError : TraktDeviceCodeResult
}

sealed interface TraktTokenPollResult {
    data class Success(val session: TraktStoredSession) : TraktTokenPollResult
    data object Pending : TraktTokenPollResult
    data object SlowDown : TraktTokenPollResult
    data object Expired : TraktTokenPollResult
    data object Denied : TraktTokenPollResult
    data object Invalid : TraktTokenPollResult
    data object NotConfigured : TraktTokenPollResult
    data object NetworkError : TraktTokenPollResult
}

sealed interface TraktTokenResult {
    data class Success(val accessToken: String) : TraktTokenResult
    data object NotConnected : TraktTokenResult
    data object NotConfigured : TraktTokenResult
    data object NetworkError : TraktTokenResult
}

enum class TraktScrobbleResult {
    SUCCESS,
    SKIPPED,
    FAILED,
}

object TraktKeyResolver {
    fun resolve(stored: String?, buildValue: String?): String =
        stored?.trim()?.takeIf { it.isNotEmpty() }
            ?: buildValue?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
}

fun resolveTraktCredentials(clientId: String?, clientSecret: String?): TraktClientCredentials =
    TraktClientCredentials(
        clientId = clientId?.trim().orEmpty(),
        clientSecret = clientSecret?.trim().orEmpty(),
    )

/**
 * Maps Emby ProviderIds to Trakt ids. Keys are matched case-insensitively; malformed or
 * non-positive numeric ids are ignored. Returns null when no usable id remains.
 */
fun traktIdsFromProviderIds(providerIds: Map<String, String>): TraktIds? {
    fun lookup(vararg names: String): String? {
        for ((key, rawValue) in providerIds) {
            val normalizedKey = key.trim().lowercase()
            if (normalizedKey in names) {
                val value = rawValue.trim()
                if (value.isNotEmpty()) return value
            }
        }
        return null
    }
    val tmdb = lookup("tmdb", "themoviedb")?.toIntOrNull()?.takeIf { it > 0 }
    val tvdb = lookup("tvdb", "thetvdb")?.toIntOrNull()?.takeIf { it > 0 }
    val imdb = lookup("imdb")?.takeIf { it.isNotEmpty() }
    val trakt = lookup("trakt")?.toLongOrNull()?.takeIf { it > 0L }
    val ids = TraktIds(trakt = trakt, imdb = imdb, tmdb = tmdb, tvdb = tvdb)
    return ids.takeUnless { it.isEmpty }
}

/**
 * Builds the Trakt scrobble target for an Emby item. Only movies and episodes are scrobbled;
 * anything else (or an item without usable ids) returns null and is skipped.
 */
fun traktMediaFromItem(type: String, providerIds: Map<String, String>): TraktMedia? {
    val ids = traktIdsFromProviderIds(providerIds) ?: return null
    return when {
        type.equals("Movie", ignoreCase = true) -> TraktMedia.Movie(ids)
        type.equals("Episode", ignoreCase = true) -> TraktMedia.Episode(ids)
        else -> null
    }
}

/** Percentage 0..100 with one decimal place; null when the duration is unknown. */
fun traktScrobbleProgress(positionMs: Long, durationMs: Long): Double? {
    if (durationMs <= 0L) return null
    val raw = (positionMs.coerceAtLeast(0L).toDouble() / durationMs.toDouble()) * 100.0
    val clamped = raw.coerceIn(0.0, 100.0)
    return round(clamped * 10.0) / 10.0
}

internal fun TraktIds.toDto(): TraktIdsDto = TraktIdsDto(
    trakt = trakt,
    imdb = imdb,
    tmdb = tmdb,
    tvdb = tvdb,
)
