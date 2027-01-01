package com.neko.tv.feature.detail

import androidx.annotation.StringRes
import com.neko.tv.R
import com.neko.tv.core.detail.DetailItem
import com.neko.tv.core.detail.DetailLoadError
import com.neko.tv.core.detail.EpisodeInfo
import com.neko.tv.core.detail.SeasonInfo
import com.neko.tv.core.mdblist.MdblistRatings
import com.neko.tv.core.tmdb.TmdbEpisode
import com.neko.tv.core.tmdb.TmdbMetadata

data class DetailUiState(
    val itemId: String = "",
    val userId: String = "",
    val serverUrl: String = "",
    val item: DetailItem? = null,
    val isLoading: Boolean = false,
    val error: DetailLoadError? = null,
    val seasons: List<SeasonInfo> = emptyList(),
    val selectedSeasonId: String? = null,
    val episodes: List<EpisodeInfo> = emptyList(),
    val isEpisodesLoading: Boolean = false,
    val playedInFlight: Boolean = false,
    @param:StringRes val actionErrorRes: Int? = null,
    val dataVersionForFocus: Int = 0,
    // TMDB enrichment (null/empty when no key or lookup failed; never blocks Emby loading).
    val tmdb: TmdbMetadata? = null,
    val tmdbImageBase: String? = null,
    val tmdbSeasonEpisodes: Map<Int, TmdbEpisode> = emptyMap(),
    val mdblist: MdblistRatings? = null,
    // Recommendation library-resolution flow (on-demand only, never prefetched).
    val recommendationResolving: Boolean = false,
    @param:StringRes val recommendationMessageRes: Int? = null,
    val recommendationMessageSeq: Int = 0,
    val recommendationOpenItemId: String? = null,
)

@StringRes
internal fun detailErrorTextRes(error: DetailLoadError): Int = when (error) {
    DetailLoadError.Timeout -> R.string.detail_error_timeout
    DetailLoadError.Unreachable -> R.string.detail_error_unreachable
    DetailLoadError.TlsCertificate -> R.string.detail_error_tls_certificate
    DetailLoadError.Unauthorized -> R.string.detail_error_unauthorized
    DetailLoadError.ServerError -> R.string.detail_error_server
    DetailLoadError.InvalidResponse -> R.string.detail_error_invalid_response
    DetailLoadError.Unknown -> R.string.detail_error_unknown
}
