package com.neko.tv.testutil

import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.ItemsResultDto
import com.neko.tv.core.network.LoginRequestDto
import com.neko.tv.core.network.LoginResponseDto
import com.neko.tv.core.network.MediaItemDto
import com.neko.tv.core.network.PlaybackInfoRequestDto
import com.neko.tv.core.network.PlaybackInfoResponseDto
import com.neko.tv.core.network.PlayingSessionRequestDto
import com.neko.tv.core.network.PlayingStoppedRequestDto
import com.neko.tv.core.network.PublicSystemInfoDto
import com.neko.tv.core.network.PublicUserDto
import com.neko.tv.core.network.QueryFiltersDto
import com.neko.tv.core.network.SystemInfoDto
import com.neko.tv.core.network.ThumbnailSetDto
import com.neko.tv.core.network.UserDto
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response
import java.util.Collections

data class SearchApiCall(
    val userId: String,
    val searchTerm: String,
    val recursive: Boolean,
    val includeItemTypes: String,
    val startIndex: Int,
    val limit: Int,
    val fields: String,
)

data class LibraryItemsApiCall(
    val userId: String,
    val parentId: String,
    val recursive: Boolean,
    val includeItemTypes: String,
    val sortBy: String,
    val sortOrder: String,
    val startIndex: Int,
    val limit: Int,
    val genres: String?,
    val fields: String,
    val imageTypeLimit: Int,
    val enableImageTypes: String,
)

data class HistoryItemsApiCall(
    val userId: String,
    val startIndex: Int,
    val limit: Int,
    val filters: String,
    val sortBy: String,
    val sortOrder: String,
    val includeItemTypes: String,
)

data class ProviderIdApiCall(
    val userId: String,
    val providerId: String,
    val recursive: Boolean,
    val includeItemTypes: String,
    val limit: Int,
    val fields: String,
)

/**
 * Configurable in-memory [EmbyApi] for fast deterministic ViewModel/repository tests.
 * Handlers are `suspend` so tests can gate calls with CompletableDeferred (no real sleeps).
 * Defaults mirror the happy-path data needed by session cold-start (`getUserInfo`).
 */
class FakeEmbyApi : EmbyApi {

    var onPublicInfo: suspend (String) -> PublicSystemInfoDto = { error("publicInfo not configured") }
    var onPublicUsers: suspend (String) -> List<PublicUserDto> = { error("publicUsers not configured") }
    var onLogin: suspend (String, LoginRequestDto) -> LoginResponseDto = { _, _ ->
        error("login not configured")
    }
    var onUserInfo: suspend (String) -> UserDto = { UserDto(id = it, name = "Alice") }
    var onLogout: suspend () -> Response<Unit> = { Response.success(Unit) }
    var onSystemInfo: suspend () -> SystemInfoDto = { SystemInfoDto() }
    var onLibraryViews: suspend (String) -> ItemsResultDto = { ItemsResultDto() }
    var onResumeItems: suspend (String) -> ItemsResultDto = { ItemsResultDto() }
    var onNextUp: suspend (String) -> ItemsResultDto = { ItemsResultDto() }
    var onLatestItems: suspend (String, String) -> ItemsResultDto = { _, _ -> ItemsResultDto() }
    var onItemDetail: suspend (String, String) -> MediaItemDto = { _, _ ->
        error("itemDetail not configured")
    }
    var onThumbnailSet: suspend (String, String?) -> ThumbnailSetDto = { _, _ -> ThumbnailSetDto() }
    var onSeasons: suspend (String, String) -> ItemsResultDto = { _, _ ->
        error("seasons not configured")
    }
    var onEpisodes: suspend (String, String, String) -> ItemsResultDto = { _, _, _ ->
        error("episodes not configured")
    }
    var onSeriesEpisodes: suspend (String, String) -> ItemsResultDto = { _, _ ->
        error("seriesEpisodes not configured")
    }
    var onLibraryItems: suspend (LibraryItemsApiCall) -> ItemsResultDto = {
        error("libraryItems not configured")
    }
    var onLibraryFilters: suspend (String, String) -> QueryFiltersDto = { _, _ ->
        QueryFiltersDto()
    }
    var onHistoryItems: suspend (HistoryItemsApiCall) -> ItemsResultDto = {
        error("historyItems not configured")
    }
    var onFavoriteItems: suspend (HistoryItemsApiCall) -> ItemsResultDto = {
        error("favoriteItems not configured")
    }
    var onSearchItems: suspend (SearchApiCall) -> ItemsResultDto = {
        error("searchItems not configured")
    }
    var onProviderIdItems: suspend (ProviderIdApiCall) -> ItemsResultDto = { ItemsResultDto() }
    var onMarkPlayed: suspend (String, String) -> Response<Unit> = { _, _ -> Response.success(Unit) }
    var onMarkUnplayed: suspend (String, String) -> Response<Unit> = { _, _ -> Response.success(Unit) }
    var onMarkFavorite: suspend (String, String) -> Response<Unit> = { _, _ -> Response.success(Unit) }
    var onUnmarkFavorite: suspend (String, String) -> Response<Unit> = { _, _ -> Response.success(Unit) }
    var onPing: suspend () -> Response<ResponseBody> = {
        Response.success(200, "PONG".toResponseBody("text/plain".toMediaType()))
    }
    var onPlayedItems: suspend (String, Int, Int) -> ItemsResultDto = { _, _, _ -> ItemsResultDto() }
    var onPlaybackInfo: suspend (String, String, PlaybackInfoRequestDto) -> PlaybackInfoResponseDto = {
            _, _, _ -> error("playbackInfo not configured")
    }
    var onReportPlaying: suspend (PlayingSessionRequestDto) -> Response<Unit> = {
        Response.success(Unit)
    }
    var onReportProgress: suspend (PlayingSessionRequestDto) -> Response<Unit> = {
        Response.success(Unit)
    }
    var onReportStopped: suspend (PlayingStoppedRequestDto) -> Response<Unit> = {
        Response.success(Unit)
    }

    val searchCalls: MutableList<SearchApiCall> =
        Collections.synchronizedList(mutableListOf<SearchApiCall>())
    val libraryItemCalls: MutableList<LibraryItemsApiCall> =
        Collections.synchronizedList(mutableListOf<LibraryItemsApiCall>())
    val historyCalls: MutableList<HistoryItemsApiCall> =
        Collections.synchronizedList(mutableListOf<HistoryItemsApiCall>())
    val favoriteCalls: MutableList<HistoryItemsApiCall> =
        Collections.synchronizedList(mutableListOf<HistoryItemsApiCall>())
    val providerIdCalls: MutableList<ProviderIdApiCall> =
        Collections.synchronizedList(mutableListOf<ProviderIdApiCall>())

    override suspend fun getPublicSystemInfo(url: String): PublicSystemInfoDto = onPublicInfo(url)

    override suspend fun getPublicUsers(url: String): List<PublicUserDto> = onPublicUsers(url)

    override suspend fun authenticateByName(
        url: String,
        request: LoginRequestDto,
    ): LoginResponseDto = onLogin(url, request)

    override suspend fun getUserInfo(userId: String): UserDto = onUserInfo(userId)

    override suspend fun logout(): Response<Unit> = onLogout()

    override suspend fun getSystemInfo(): SystemInfoDto = onSystemInfo()

    override suspend fun getLibraryViews(userId: String): ItemsResultDto = onLibraryViews(userId)

    override suspend fun getResumeItems(
        userId: String,
        recursive: Boolean,
        fields: String,
        imageTypeLimit: Int,
        enableImageTypes: String,
        mediaTypes: String,
        limit: Int,
    ): ItemsResultDto = onResumeItems(userId)

    override suspend fun getNextUp(
        userId: String,
        limit: Int,
        fields: String,
        imageTypeLimit: Int,
        enableImageTypes: String,
    ): ItemsResultDto = onNextUp(userId)

    override suspend fun getLatestItems(
        userId: String,
        parentId: String,
        sortBy: String,
        sortOrder: String,
        recursive: Boolean,
        includeItemTypes: String,
        limit: Int,
        fields: String,
        imageTypeLimit: Int,
        enableImageTypes: String,
    ): ItemsResultDto = onLatestItems(userId, parentId)

    override suspend fun getItemDetail(
        userId: String,
        itemId: String,
        fields: String,
    ): MediaItemDto = onItemDetail(userId, itemId)

    override suspend fun getThumbnailSet(
        itemId: String,
        width: Int,
        mediaSourceId: String?,
    ): ThumbnailSetDto = onThumbnailSet(itemId, mediaSourceId)

    override suspend fun getSeasons(seriesId: String, userId: String): ItemsResultDto =
        onSeasons(seriesId, userId)

    override suspend fun getEpisodes(
        seriesId: String,
        userId: String,
        seasonId: String,
        fields: String,
    ): ItemsResultDto = onEpisodes(seriesId, userId, seasonId)

    override suspend fun getSeriesEpisodes(
        seriesId: String,
        userId: String,
        fields: String,
    ): ItemsResultDto = onSeriesEpisodes(seriesId, userId)

    override suspend fun getLibraryItems(
        userId: String,
        parentId: String,
        recursive: Boolean,
        includeItemTypes: String,
        sortBy: String,
        sortOrder: String,
        startIndex: Int,
        limit: Int,
        genres: String?,
        fields: String,
        imageTypeLimit: Int,
        enableImageTypes: String,
    ): ItemsResultDto {
        val call = LibraryItemsApiCall(
            userId, parentId, recursive, includeItemTypes, sortBy, sortOrder,
            startIndex, limit, genres, fields, imageTypeLimit, enableImageTypes,
        )
        libraryItemCalls += call
        return onLibraryItems(call)
    }

    override suspend fun getLibraryFilters(
        userId: String,
        parentId: String,
        includeItemTypes: String,
    ): QueryFiltersDto = onLibraryFilters(userId, parentId)

    override suspend fun getHistoryItems(
        userId: String,
        recursive: Boolean,
        includeItemTypes: String,
        filters: String,
        sortBy: String,
        sortOrder: String,
        startIndex: Int,
        limit: Int,
        fields: String,
        imageTypeLimit: Int,
        enableImageTypes: String,
        enableUserData: Boolean,
    ): ItemsResultDto {
        val call = HistoryItemsApiCall(
            userId, startIndex, limit, filters, sortBy, sortOrder, includeItemTypes,
        )
        historyCalls += call
        return onHistoryItems(call)
    }

    override suspend fun getFavoriteItems(
        userId: String,
        recursive: Boolean,
        includeItemTypes: String,
        filters: String,
        sortBy: String,
        sortOrder: String,
        startIndex: Int,
        limit: Int,
        fields: String,
        imageTypeLimit: Int,
        enableImageTypes: String,
        enableUserData: Boolean,
    ): ItemsResultDto {
        val call = HistoryItemsApiCall(
            userId, startIndex, limit, filters, sortBy, sortOrder, includeItemTypes,
        )
        favoriteCalls += call
        return onFavoriteItems(call)
    }

    override suspend fun searchItems(
        userId: String,
        searchTerm: String,
        recursive: Boolean,
        includeItemTypes: String,
        startIndex: Int,
        limit: Int,
        fields: String,
    ): ItemsResultDto {
        val call = SearchApiCall(
            userId, searchTerm, recursive, includeItemTypes, startIndex, limit, fields,
        )
        searchCalls += call
        return onSearchItems(call)
    }

    override suspend fun getItemsByProviderId(
        userId: String,
        providerId: String,
        recursive: Boolean,
        includeItemTypes: String,
        limit: Int,
        fields: String,
    ): ItemsResultDto {
        val call = ProviderIdApiCall(userId, providerId, recursive, includeItemTypes, limit, fields)
        providerIdCalls += call
        return onProviderIdItems(call)
    }

    override suspend fun markPlayed(userId: String, itemId: String): Response<Unit> =
        onMarkPlayed(userId, itemId)

    override suspend fun markUnplayed(userId: String, itemId: String): Response<Unit> =
        onMarkUnplayed(userId, itemId)

    override suspend fun markFavorite(userId: String, itemId: String): Response<Unit> =
        onMarkFavorite(userId, itemId)

    override suspend fun unmarkFavorite(userId: String, itemId: String): Response<Unit> =
        onUnmarkFavorite(userId, itemId)

    override suspend fun pingServer(): Response<ResponseBody> = onPing()

    override suspend fun getPlayedItems(
        userId: String,
        filters: String,
        includeItemTypes: String,
        recursive: Boolean,
        sortBy: String,
        sortOrder: String,
        startIndex: Int,
        limit: Int,
        fields: String,
    ): ItemsResultDto = onPlayedItems(userId, startIndex, limit)

    override suspend fun getPlaybackInfo(
        itemId: String,
        userId: String,
        request: PlaybackInfoRequestDto,
    ): PlaybackInfoResponseDto = onPlaybackInfo(itemId, userId, request)

    override suspend fun reportPlaying(request: PlayingSessionRequestDto): Response<Unit> =
        onReportPlaying(request)

    override suspend fun reportProgress(request: PlayingSessionRequestDto): Response<Unit> =
        onReportProgress(request)

    override suspend fun reportStopped(request: PlayingStoppedRequestDto): Response<Unit> =
        onReportStopped(request)
}
