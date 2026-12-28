package com.example.embytv.core.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * JSON models for the Stage 2 authentication flow. All models ignore unknown fields because
 * the shared Json instance sets `ignoreUnknownKeys = true`.
 */
@Serializable
data class PublicSystemInfoDto(
    @SerialName("Id") val id: String = "",
    @SerialName("ServerName") val serverName: String = "",
    @SerialName("Version") val version: String = "",
)

@Serializable
data class LoginRequestDto(
    @SerialName("Username") val username: String,
    @SerialName("Pw") val password: String,
)

@Serializable
data class LoginResponseDto(
    @SerialName("AccessToken") val accessToken: String = "",
    @SerialName("ServerId") val serverId: String = "",
    @SerialName("SessionId") val sessionId: String = "",
    @SerialName("User") val user: UserDto = UserDto(),
)

@Serializable
data class UserDto(
    @SerialName("Id") val id: String = "",
    @SerialName("Name") val name: String = "",
)

@Serializable
data class SystemInfoDto(
    @SerialName("Id") val id: String = "",
    @SerialName("ServerName") val serverName: String = "",
    @SerialName("Version") val version: String = "",
    @SerialName("OperatingSystem") val operatingSystem: String = "",
)

/** Generic Emby `ItemsResult` wrapper used by library views, resume, next-up and latest rows. */
@Serializable
data class ItemsResultDto(
    @SerialName("Items") val items: List<MediaItemDto> = emptyList(),
    @SerialName("TotalRecordCount") val totalRecordCount: Int = 0,
)

/**
 * Subset of an Emby item needed by home rows, detail, library paging and search. Unknown fields
 * are ignored by the shared Json configuration; nullable/default fields tolerate sparse responses.
 */
@Serializable
data class MediaItemDto(
    @SerialName("Id") val id: String = "",
    @SerialName("Name") val name: String = "",
    @SerialName("Type") val type: String = "",
    @SerialName("CollectionType") val collectionType: String? = null,
    @SerialName("SeriesId") val seriesId: String? = null,
    @SerialName("SeasonId") val seasonId: String? = null,
    @SerialName("SeriesName") val seriesName: String? = null,
    @SerialName("SeasonName") val seasonName: String? = null,
    @SerialName("IndexNumber") val indexNumber: Int? = null,
    @SerialName("ParentIndexNumber") val parentIndexNumber: Int? = null,
    @SerialName("RunTimeTicks") val runTimeTicks: Long? = null,
    @SerialName("Overview") val overview: String? = null,
    @SerialName("Genres") val genres: List<String> = emptyList(),
    @SerialName("People") val people: List<PersonDto> = emptyList(),
    @SerialName("CommunityRating") val communityRating: Double? = null,
    @SerialName("OfficialRating") val officialRating: String? = null,
    @SerialName("ChildCount") val childCount: Int = 0,
    @SerialName("ProductionYear") val productionYear: Int? = null,
    @SerialName("Studios") val studios: List<StudioDto> = emptyList(),
    @SerialName("MediaSources") val mediaSources: List<MediaSourceDto> = emptyList(),
    @SerialName("PrimaryImageAspectRatio") val primaryImageAspectRatio: Double? = null,
    @SerialName("ImageTags") val imageTags: ImageTagsDto? = null,
    @SerialName("BackdropImageTags") val backdropImageTags: List<String> = emptyList(),
    @SerialName("UserData") val userData: UserItemDataDto? = null,
)

@Serializable
data class ImageTagsDto(
    @SerialName("Primary") val primary: String = "",
)

@Serializable
data class UserItemDataDto(
    @SerialName("Played") val played: Boolean = false,
    @SerialName("PlaybackPositionTicks") val playbackPositionTicks: Long = 0L,
    @SerialName("PlayedPercentage") val playedPercentage: Double? = null,
    @SerialName("PlayCount") val playCount: Int = 0,
    @SerialName("IsFavorite") val isFavorite: Boolean = false,
)

@Serializable
data class PersonDto(
    @SerialName("Id") val id: String = "",
    @SerialName("Name") val name: String = "",
    @SerialName("Role") val role: String? = null,
    @SerialName("Type") val type: String? = null,
)

@Serializable
data class StudioDto(
    @SerialName("Name") val name: String = "",
)

@Serializable
data class MediaSourceDto(
    @SerialName("Id") val id: String = "",
)
