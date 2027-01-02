package com.neko.tv.core.network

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
    @SerialName("Policy") val policy: UserPolicyDto? = null,
)

/** Minimal Emby user policy subset; only flags the settings page displays are parsed. */
@Serializable
data class UserPolicyDto(
    @SerialName("IsAdministrator") val isAdministrator: Boolean = false,
)

/**
 * One entry of the pre-login `GET /Users/Public` response. `HasPassword` defaults to true so a
 * sparse answer always falls back to the safe password flow; unknown fields are ignored.
 */
@Serializable
data class PublicUserDto(
    @SerialName("Id") val id: String = "",
    @SerialName("Name") val name: String = "",
    @SerialName("PrimaryImageTag") val primaryImageTag: String? = null,
    @SerialName("HasPassword") val hasPassword: Boolean = true,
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

/** `Users/{userId}/Items/Filters` response subset; only the genre aggregation is parsed. */
@Serializable
data class QueryFiltersDto(
    @SerialName("Genres") val genres: List<String> = emptyList(),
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
    @SerialName("Chapters") val chapters: List<ChapterDto> = emptyList(),
    @SerialName("PrimaryImageAspectRatio") val primaryImageAspectRatio: Double? = null,
    @SerialName("ImageTags") val imageTags: ImageTagsDto? = null,
    @SerialName("BackdropImageTags") val backdropImageTags: List<String> = emptyList(),
    @SerialName("UserData") val userData: UserItemDataDto? = null,
    // Appended metadata fields; parsed even when not explicitly requested in Fields.
    @SerialName("ProviderIds") val providerIds: Map<String, String> = emptyMap(),
    @SerialName("OriginalTitle") val originalTitle: String? = null,
    @SerialName("PremiereDate") val premiereDate: String? = null,
    @SerialName("CriticRating") val criticRating: Double? = null,
    // Parent (series) artwork tags included on Episode responses; parsed even when not requested.
    @SerialName("SeriesPrimaryImageTag") val seriesPrimaryImageTag: String? = null,
    @SerialName("ParentBackdropImageTags") val parentBackdropImageTags: List<String> = emptyList(),
    @SerialName("ParentLogoImageTag") val parentLogoImageTag: String? = null,
)

/** Emby 4.9 preview thumbnail set metadata (`Items/{id}/ThumbnailSet`). */
@Serializable
data class ThumbnailSetDto(
    @SerialName("AspectRatio") val aspectRatio: Double = 0.0,
    @SerialName("Thumbnails") val thumbnails: List<ThumbnailInfoDto> = emptyList(),
)

@Serializable
data class ThumbnailInfoDto(
    @SerialName("PositionTicks") val positionTicks: Long = 0L,
    @SerialName("ImageTag") val imageTag: String = "",
)

@Serializable
data class ChapterDto(
    @SerialName("StartPositionTicks") val startPositionTicks: Long = 0L,
    @SerialName("Name") val name: String = "",
)

@Serializable
data class ImageTagsDto(
    @SerialName("Primary") val primary: String = "",
    @SerialName("Thumb") val thumb: String = "",
    @SerialName("Logo") val logo: String = "",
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
    @SerialName("PrimaryImageTag") val primaryImageTag: String? = null,
)

@Serializable
data class StudioDto(
    @SerialName("Name") val name: String = "",
)

@Serializable
data class MediaSourceDto(
    @SerialName("Id") val id: String = "",
    @SerialName("Name") val name: String? = null,
    @SerialName("Container") val container: String = "",
    @SerialName("Size") val size: Long? = null,
    @SerialName("BitRate") val bitRate: Long? = null,
    @SerialName("RunTimeTicks") val runTimeTicks: Long? = null,
    @SerialName("DirectStreamUrl") val directStreamUrl: String? = null,
    @SerialName("TranscodingUrl") val transcodingUrl: String? = null,
    @SerialName("SupportsDirectPlay") val supportsDirectPlay: Boolean = false,
    @SerialName("SupportsTranscoding") val supportsTranscoding: Boolean = false,
    @SerialName("DefaultAudioStreamIndex") val defaultAudioStreamIndex: Int? = null,
    @SerialName("DefaultSubtitleStreamIndex") val defaultSubtitleStreamIndex: Int? = null,
    @SerialName("MediaStreams") val mediaStreams: List<MediaStreamDto> = emptyList(),
    @SerialName("Path") val path: String? = null,
    @SerialName("Protocol") val protocol: String? = null,
    @SerialName("PlayMethod") val playMethod: String? = null,
)

@Serializable
data class MediaStreamDto(
    @SerialName("Index") val index: Int = -1,
    @SerialName("Type") val type: String = "",
    @SerialName("Codec") val codec: String = "",
    @SerialName("DisplayTitle") val displayTitle: String? = null,
    @SerialName("Language") val language: String? = null,
    @SerialName("IsDefault") val isDefault: Boolean = false,
    @SerialName("IsExternal") val isExternal: Boolean = false,
    @SerialName("DeliveryUrl") val deliveryUrl: String? = null,
    @SerialName("Format") val format: String? = null,
    @SerialName("Channels") val channels: Int? = null,
    @SerialName("BitRate") val bitRate: Int? = null,
    @SerialName("IsForced") val isForced: Boolean = false,
    // Appended spec fields used by the detail page media info panel.
    @SerialName("Width") val width: Int? = null,
    @SerialName("Height") val height: Int? = null,
    @SerialName("RealFrameRate") val realFrameRate: Double? = null,
    @SerialName("AverageFrameRate") val averageFrameRate: Double? = null,
    @SerialName("FrameRate") val frameRate: Double? = null,
    @SerialName("Profile") val profile: String? = null,
    @SerialName("VideoRange") val videoRange: String? = null,
    @SerialName("VideoRangeType") val videoRangeType: String? = null,
    @SerialName("ColorSpace") val colorSpace: String? = null,
    @SerialName("ColorTransfer") val colorTransfer: String? = null,
    @SerialName("ColorPrimaries") val colorPrimaries: String? = null,
    @SerialName("ColorRange") val colorRange: String? = null,
    @SerialName("BitDepth") val bitDepth: Int? = null,
    @SerialName("SampleRate") val sampleRate: Int? = null,
    @SerialName("ChannelLayout") val channelLayout: String? = null,
)

// Stage 5: playback info, device profiles and session reporting.

@Serializable
data class DirectPlayProfileDto(
    @SerialName("Container") val container: String,
    @SerialName("VideoCodec") val videoCodec: String? = null,
    @SerialName("AudioCodec") val audioCodec: String? = null,
    @SerialName("Type") val type: String = "Video",
)

@Serializable
data class TranscodingProfileDto(
    @SerialName("Type") val type: String = "Video",
    @SerialName("Container") val container: String = "ts",
    @SerialName("Protocol") val protocol: String = "hls",
    @SerialName("VideoCodec") val videoCodec: String = "h264",
    @SerialName("AudioCodec") val audioCodec: String = "aac,ac3",
    @SerialName("MaxAudioChannels") val maxAudioChannels: Int = 2,
)

@Serializable
data class SubtitleProfileDto(
    @SerialName("Format") val format: String,
    @SerialName("Method") val method: String = "External",
)

@Serializable
data class DeviceProfileDto(
    @SerialName("Name") val name: String = "EmbyTV",
    @SerialName("MaxStreamingBitrate") val maxStreamingBitrate: Long = 120_000_000L,
    @SerialName("DirectPlayProfiles") val directPlayProfiles: List<DirectPlayProfileDto> = emptyList(),
    @SerialName("TranscodingProfiles") val transcodingProfiles: List<TranscodingProfileDto> = emptyList(),
    @SerialName("SubtitleProfiles") val subtitleProfiles: List<SubtitleProfileDto> = emptyList(),
)

@Serializable
data class PlaybackInfoRequestDto(
    @SerialName("UserId") val userId: String,
    @SerialName("MaxStreamingBitrate") val maxStreamingBitrate: Long = 1_000_000_000L,
    @SerialName("DeviceProfile") val deviceProfile: DeviceProfileDto,
    @SerialName("EnableDirectPlay") val enableDirectPlay: Boolean? = null,
    @SerialName("EnableDirectStream") val enableDirectStream: Boolean? = null,
    @SerialName("EnableTranscoding") val enableTranscoding: Boolean? = null,
    @SerialName("AudioStreamIndex") val audioStreamIndex: Int? = null,
    @SerialName("SubtitleStreamIndex") val subtitleStreamIndex: Int? = null,
)

@Serializable
data class PlaybackInfoResponseDto(
    @SerialName("PlaySessionId") val playSessionId: String = "",
    @SerialName("MediaSources") val mediaSources: List<MediaSourceDto> = emptyList(),
    @SerialName("PlayMethod") val playMethod: String? = null,
    @SerialName("ErrorCode") val errorCode: String? = null,
)

@Serializable
data class PlayingSessionRequestDto(
    @SerialName("ItemId") val itemId: String,
    @SerialName("MediaSourceId") val mediaSourceId: String? = null,
    @SerialName("PositionTicks") val positionTicks: Long = 0L,
    @SerialName("AudioStreamIndex") val audioStreamIndex: Int? = null,
    @SerialName("SubtitleStreamIndex") val subtitleStreamIndex: Int? = null,
    @SerialName("PlayMethod") val playMethod: String = "DirectPlay",
    @SerialName("PlaySessionId") val playSessionId: String = "",
    @SerialName("EventName") val eventName: String? = null,
)

@Serializable
data class PlayingStoppedRequestDto(
    @SerialName("ItemId") val itemId: String,
    @SerialName("MediaSourceId") val mediaSourceId: String? = null,
    @SerialName("PositionTicks") val positionTicks: Long = 0L,
    @SerialName("PlaySessionId") val playSessionId: String = "",
)
