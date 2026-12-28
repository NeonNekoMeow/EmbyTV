package com.example.embytv.feature.detail

import androidx.annotation.StringRes
import com.example.embytv.R
import com.example.embytv.core.detail.DetailItem
import com.example.embytv.core.detail.DetailLoadError
import com.example.embytv.core.detail.EpisodeInfo
import com.example.embytv.core.detail.SeasonInfo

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
    val favoriteInFlight: Boolean = false,
    @param:StringRes val actionErrorRes: Int? = null,
    val dataVersionForFocus: Int = 0,
)

@StringRes
internal fun detailErrorTextRes(error: DetailLoadError): Int = when (error) {
    DetailLoadError.Timeout -> R.string.detail_error_timeout
    DetailLoadError.Unreachable -> R.string.detail_error_unreachable
    DetailLoadError.Unauthorized -> R.string.detail_error_unauthorized
    DetailLoadError.ServerError -> R.string.detail_error_server
    DetailLoadError.InvalidResponse -> R.string.detail_error_invalid_response
    DetailLoadError.Unknown -> R.string.detail_error_unknown
}
