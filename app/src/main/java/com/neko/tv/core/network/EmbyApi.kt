package com.neko.tv.core.network

import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Url

/**
 * Emby HTTP API. Stage 2 only exposes the authentication/session endpoints.
 *
 * URL conventions:
 * - Calls made before or independently of a saved session (public server probe, login) take
 *   an absolute `@Url`, so the placeholder base URL is not used.
 * - Calls made after login use relative paths. [EmbyBaseUrlInterceptor] resolves them against
 *   the `serverUrl` persisted in `SessionStore`; [EmbyAuthInterceptor] adds credentials.
 */
interface EmbyApi {

    /** Public server information used by login step A; [url] must be the absolute endpoint URL. */
    @GET
    suspend fun getPublicSystemInfo(@Url url: String): PublicSystemInfoDto

    /**
     * Public user list shown by the pre-login user picker; [url] must be the absolute endpoint
     * URL (`ServerUrlNormalizer.endpoint(serverUrl, "Users/Public")`), never the placeholder base.
     */
    @GET
    suspend fun getPublicUsers(@Url url: String): List<PublicUserDto>

    /** Username/password login; [url] must be the absolute endpoint URL. Never retried. */
    @POST
    suspend fun authenticateByName(
        @Url url: String,
        @Body request: LoginRequestDto,
    ): LoginResponseDto

    /** Validates the persisted token once during cold start. */
    @GET("Users/{userId}")
    suspend fun getUserInfo(@Path("userId") userId: String): UserDto

    /** Invalidates the current Emby session. Relative to the persisted server URL. */
    @POST("Sessions/Logout")
    suspend fun logout(): Response<Unit>

    /** Authenticated server information, reserved for later stages. */
    @GET("System/Info")
    suspend fun getSystemInfo(): SystemInfoDto

    /** Top-level media libraries visible to the signed-in user. */
    @GET("Users/{userId}/Views")
    suspend fun getLibraryViews(@Path("userId") userId: String): ItemsResultDto

    /**
     * Continue-watching row. Query parameters are part of the home contract (cached per TTL):
     * `Recursive=true&Fields=<HOME_ITEM_FIELDS>&ImageTypeLimit=1&EnableImageTypes=<HOME_IMAGE_TYPES>&
     * MediaTypes=Video&Limit=20`.
     */
    @GET("Users/{userId}/Items/Resume")
    suspend fun getResumeItems(
        @Path("userId") userId: String,
        @Query("Recursive") recursive: Boolean = true,
        @Query("Fields") fields: String = HOME_ITEM_FIELDS,
        @Query("ImageTypeLimit") imageTypeLimit: Int = 1,
        @Query("EnableImageTypes") enableImageTypes: String = HOME_IMAGE_TYPES,
        @Query("MediaTypes") mediaTypes: String = "Video",
        @Query("Limit") limit: Int = 20,
    ): ItemsResultDto

    /** Next-up row; `userId` is a query parameter exactly as Emby expects here. */
    @GET("Shows/NextUp")
    suspend fun getNextUp(
        @Query("userId") userId: String,
        @Query("Limit") limit: Int = 20,
        @Query("Fields") fields: String = HOME_ITEM_FIELDS,
        @Query("ImageTypeLimit") imageTypeLimit: Int = 1,
        @Query("EnableImageTypes") enableImageTypes: String = HOME_IMAGE_TYPES,
    ): ItemsResultDto

    /** Latest additions for one library; [parentId] is the library's `Id`. */
    @GET("Users/{userId}/Items")
    suspend fun getLatestItems(
        @Path("userId") userId: String,
        @Query("ParentId") parentId: String,
        @Query("SortBy") sortBy: String = "DateCreated",
        @Query("SortOrder") sortOrder: String = "Descending",
        @Query("Recursive") recursive: Boolean = true,
        @Query("IncludeItemTypes") includeItemTypes: String = "Movie,Series",
        @Query("Limit") limit: Int = 16,
        @Query("Fields") fields: String = HOME_ITEM_FIELDS,
        @Query("ImageTypeLimit") imageTypeLimit: Int = 1,
        @Query("EnableImageTypes") enableImageTypes: String = HOME_IMAGE_TYPES,
    ): ItemsResultDto

    // Stage 4: detail, seasons/episodes, paged library grid, search and user-data writes.

    /** Seek-preview thumbnail metadata (Emby 4.9+). 404 means the server has no previews. */
    @GET("Items/{itemId}/ThumbnailSet")
    suspend fun getThumbnailSet(
        @Path("itemId") itemId: String,
        @Query("Width") width: Int = SEEK_PREVIEW_WIDTH,
        @Query("MediaSourceId") mediaSourceId: String? = null,
    ): ThumbnailSetDto

    /** Full item detail for movie, series or episode. */
    @GET("Users/{userId}/Items/{itemId}")
    suspend fun getItemDetail(
        @Path("userId") userId: String,
        @Path("itemId") itemId: String,
        @Query("Fields") fields: String = DETAIL_FIELDS,
    ): MediaItemDto

    /** Seasons of a series. */
    @GET("Shows/{seriesId}/Seasons")
    suspend fun getSeasons(
        @Path("seriesId") seriesId: String,
        @Query("userId") userId: String,
    ): ItemsResultDto

    /** Episodes of a season. */
    @GET("Shows/{seriesId}/Episodes")
    suspend fun getEpisodes(
        @Path("seriesId") seriesId: String,
        @Query("userId") userId: String,
        @Query("SeasonId") seasonId: String,
        @Query("Fields") fields: String = "Overview,RunTimeTicks,MediaSources",
    ): ItemsResultDto

    /** All episodes of a series across every season (player episode picker + auto next). */
    @GET("Shows/{seriesId}/Episodes")
    suspend fun getSeriesEpisodes(
        @Path("seriesId") seriesId: String,
        @Query("userId") userId: String,
        @Query("Fields") fields: String = "Overview,RunTimeTicks",
    ): ItemsResultDto

    /** Hand-written StartIndex paging for the library grid. */
    @GET("Users/{userId}/Items")
    suspend fun getLibraryItems(
        @Path("userId") userId: String,
        @Query("ParentId") parentId: String,
        @Query("Recursive") recursive: Boolean = true,
        @Query("IncludeItemTypes") includeItemTypes: String = "Movie,Series",
        @Query("SortBy") sortBy: String = "SortName",
        @Query("SortOrder") sortOrder: String = "Ascending",
        @Query("StartIndex") startIndex: Int,
        @Query("Limit") limit: Int = 50,
        @Query("Genres") genres: String? = null,
        @Query("Fields") fields: String = LIBRARY_ITEM_FIELDS,
        @Query("ImageTypeLimit") imageTypeLimit: Int = 1,
        @Query("EnableImageTypes") enableImageTypes: String = LIBRARY_IMAGE_TYPES,
    ): ItemsResultDto

    /** Genres/tags/years aggregation for one library; only `Genres` is consumed. */
    @GET("Users/{userId}/Items/Filters")
    suspend fun getLibraryFilters(
        @Path("userId") userId: String,
        @Query("ParentId") parentId: String,
        @Query("IncludeItemTypes") includeItemTypes: String = "Movie,Series",
    ): QueryFiltersDto

    /**
     * Recently played / watch history: played movies and episodes, newest `DatePlayed` first
     * (same library fields so the shared poster card can render 4K/HDR/rating/watch state).
     */
    @GET("Users/{userId}/Items")
    suspend fun getHistoryItems(
        @Path("userId") userId: String,
        @Query("Recursive") recursive: Boolean = true,
        @Query("IncludeItemTypes") includeItemTypes: String = "Movie,Episode",
        @Query("Filters") filters: String = "IsPlayed",
        @Query("SortBy") sortBy: String = "DatePlayed",
        @Query("SortOrder") sortOrder: String = "Descending",
        @Query("StartIndex") startIndex: Int,
        @Query("Limit") limit: Int = 50,
        @Query("Fields") fields: String = LIBRARY_ITEM_FIELDS,
        @Query("ImageTypeLimit") imageTypeLimit: Int = 1,
        @Query("EnableImageTypes") enableImageTypes: String = LIBRARY_IMAGE_TYPES,
        @Query("EnableUserData") enableUserData: Boolean = true,
    ): ItemsResultDto

    /**
     * Favorites collection (Emby favorites, synced with Trakt collection by the detail page):
     * favorited movies and series sorted by name.
     */
    @GET("Users/{userId}/Items")
    suspend fun getFavoriteItems(
        @Path("userId") userId: String,
        @Query("Recursive") recursive: Boolean = true,
        @Query("IncludeItemTypes") includeItemTypes: String = "Movie,Series",
        @Query("Filters") filters: String = "IsFavorite",
        @Query("SortBy") sortBy: String = "SortName",
        @Query("SortOrder") sortOrder: String = "Ascending",
        @Query("StartIndex") startIndex: Int,
        @Query("Limit") limit: Int = 50,
        @Query("Fields") fields: String = LIBRARY_ITEM_FIELDS,
        @Query("ImageTypeLimit") imageTypeLimit: Int = 1,
        @Query("EnableImageTypes") enableImageTypes: String = LIBRARY_IMAGE_TYPES,
        @Query("EnableUserData") enableUserData: Boolean = true,
    ): ItemsResultDto

    /** Search with a mandatory non-blank [searchTerm]. */
    @GET("Users/{userId}/Items")
    suspend fun searchItems(
        @Path("userId") userId: String,
        @Query("SearchTerm") searchTerm: String,
        @Query("Recursive") recursive: Boolean = true,
        @Query("IncludeItemTypes") includeItemTypes: String = "Movie,Series",
        @Query("StartIndex") startIndex: Int = 0,
        @Query("Limit") limit: Int = 40,
        @Query("Fields") fields: String = SEARCH_FIELDS,
    ): ItemsResultDto

    /**
     * Looks up library items by provider id in the form `{provider}.{id}` (e.g. `tmdb.603`).
     * Used on demand when resolving a TMDB recommendation to a library item.
     */
    @GET("Users/{userId}/Items")
    suspend fun getItemsByProviderId(
        @Path("userId") userId: String,
        @Query("AnyProviderIdEquals") providerId: String,
        @Query("Recursive") recursive: Boolean = true,
        @Query("IncludeItemTypes") includeItemTypes: String,
        @Query("Limit") limit: Int = 5,
        @Query("Fields") fields: String = "ProductionYear",
    ): ItemsResultDto

    /** Marks an item played. Never retried. */
    @POST("Users/{userId}/PlayedItems/{itemId}")
    suspend fun markPlayed(
        @Path("userId") userId: String,
        @Path("itemId") itemId: String,
    ): Response<Unit>

    /** Marks an item unplayed. Never retried. */
    @DELETE("Users/{userId}/PlayedItems/{itemId}")
    suspend fun markUnplayed(
        @Path("userId") userId: String,
        @Path("itemId") itemId: String,
    ): Response<Unit>

    /** Marks an item as a favorite (synced with Trakt collection). Never retried. */
    @POST("Users/{userId}/FavoriteItems/{itemId}")
    suspend fun markFavorite(
        @Path("userId") userId: String,
        @Path("itemId") itemId: String,
    ): Response<Unit>

    /** Removes an item from favorites. Never retried. */
    @DELETE("Users/{userId}/FavoriteItems/{itemId}")
    suspend fun unmarkFavorite(
        @Path("userId") userId: String,
        @Path("itemId") itemId: String,
    ): Response<Unit>

    /**
     * Server liveness probe for the settings network section; latency measured by the caller.
     * Callers must close the response body.
     */
    @GET("System/Ping")
    suspend fun pingServer(): Response<ResponseBody>

    /** Paged listing of played items used by the account "clear watch history" action. */
    @GET("Users/{userId}/Items")
    suspend fun getPlayedItems(
        @Path("userId") userId: String,
        @Query("Filters") filters: String = "IsPlayed",
        @Query("IncludeItemTypes") includeItemTypes: String = "Movie,Episode",
        @Query("Recursive") recursive: Boolean = true,
        @Query("SortBy") sortBy: String = "SortName",
        @Query("SortOrder") sortOrder: String = "Ascending",
        @Query("StartIndex") startIndex: Int,
        @Query("Limit") limit: Int = 200,
        @Query("Fields") fields: String = "PrimaryImageAspectRatio",
    ): ItemsResultDto

    // Stage 5: playback info and session reporting. All POSTs are never retried.

    /** Resolves DirectPlay / Transcode stream information for one item. */
    @POST("Items/{itemId}/PlaybackInfo")
    suspend fun getPlaybackInfo(
        @Path("itemId") itemId: String,
        @Query("userId") userId: String,
        @Body request: PlaybackInfoRequestDto,
    ): PlaybackInfoResponseDto

    /** First playback notification for one play session. */
    @POST("Sessions/Playing")
    suspend fun reportPlaying(@Body request: PlayingSessionRequestDto): Response<Unit>

    /** Periodic or event-driven progress notification. */
    @POST("Sessions/Playing/Progress")
    suspend fun reportProgress(@Body request: PlayingSessionRequestDto): Response<Unit>

    /** Single terminal notification for one play session. */
    @POST("Sessions/Playing/Stopped")
    suspend fun reportStopped(@Body request: PlayingStoppedRequestDto): Response<Unit>

    companion object {
        // Exact Stage 4 contract: keep the Fields list/order stable for cached detail requests.
        // Chapters are parsed when a server includes them even though not requested explicitly.
        const val DETAIL_FIELDS: String =
            "Overview,Genres,People,CommunityRating,OfficialRating,RunTimeTicks,MediaSources," +
                "ChildCount,SeriesName,SeasonName,ProductionYear,Studios"

        /** Search rows need 16:9 art fallback ratios plus the result subtitle fields. */
        const val SEARCH_FIELDS: String = "PrimaryImageAspectRatio,Genres,ProductionYear"

        /** Home rows: hero metadata (rating/year/genres/runtime/original title) + 16:9 art. */
        const val HOME_ITEM_FIELDS: String =
            "PrimaryImageAspectRatio,Overview,RunTimeTicks,Genres,ProductionYear,CommunityRating,OriginalTitle"
        const val HOME_IMAGE_TYPES: String = "Primary,Thumb,Backdrop,Logo"

        /** Emby seek-preview thumbnail width (matches the server's generated 320px BIF set). */
        const val SEEK_PREVIEW_WIDTH: Int = 320

        /** Library grid: poster cards + list thumbnails need both image tags. */
        const val LIBRARY_IMAGE_TYPES: String = "Primary,Thumb"

        /** Library grid: watch state, rating, year/genres, runtime and 4K/HDR from MediaSources. */
        const val LIBRARY_ITEM_FIELDS: String =
            "PrimaryImageAspectRatio,Overview,RunTimeTicks,Genres,ProductionYear," +
                "CommunityRating,MediaSources"
    }
}
