package com.neko.tv.core.network

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Builds sized Emby image URLs. Every URL carries an explicit `maxWidth`, so screens can never
 * accidentally request the original, full-resolution artwork.
 *
 * - Primary (poster): `/Items/{id}/Images/Primary?tag={imageTag}&maxWidth={w}` (default 350)
 * - Backdrop: `/Items/{id}/Images/Backdrop/0?tag={imageTag}&maxWidth={w}` (default 1280)
 *
 * `tag` is omitted when [imageTag] is null or blank, or when no tag is available.
 * Values are appended to the server URL (including any base path such as `/emby`) and encoded
 * with OkHttp's HttpUrl builder, so IDs/tags are safe URL components.
 */
object EmbyImageUrlBuilder {

    const val DEFAULT_PRIMARY_MAX_WIDTH: Int = 350
    const val DEFAULT_BACKDROP_MAX_WIDTH: Int = 1280

    /**
     * Poster URL: `/Items/{id}/Images/Primary?tag={tag}&maxWidth={maxWidth}`.
     *
     * [imageTag] comes from `imageTags.Primary`; when absent only `maxWidth` is sent.
     */
    fun primary(
        serverUrl: String,
        itemId: String,
        imageTag: String? = null,
        maxWidth: Int = DEFAULT_PRIMARY_MAX_WIDTH,
    ): String = build(
        serverUrl = serverUrl,
        itemId = itemId,
        imagePath = listOf("Primary"),
        imageTag = imageTag,
        maxWidth = maxWidth,
    )

    /**
     * Backdrop URL: `/Items/{id}/Images/Backdrop/0?tag={tag}&maxWidth={maxWidth}`.
     *
     * [imageTag] comes from `BackdropTags[0]` (or the first available backdrop tag); when absent
     * only `maxWidth` is sent. Default width is 1280.
     */
    fun backdrop(
        serverUrl: String,
        itemId: String,
        imageTag: String? = null,
        maxWidth: Int = DEFAULT_BACKDROP_MAX_WIDTH,
    ): String = build(
        serverUrl = serverUrl,
        itemId = itemId,
        imagePath = listOf("Backdrop", "0"),
        imageTag = imageTag,
        maxWidth = maxWidth,
    )

    const val DEFAULT_THUMB_MAX_WIDTH: Int = 480

    /**
     * 16:9 thumbnail URL: `/Items/{id}/Images/Thumb?tag={tag}&maxWidth={maxWidth}`.
     *
     * [imageTag] comes from `imageTags.Thumb`; when absent only `maxWidth` is sent.
     */
    fun thumb(
        serverUrl: String,
        itemId: String,
        imageTag: String? = null,
        maxWidth: Int = DEFAULT_THUMB_MAX_WIDTH,
    ): String = build(
        serverUrl = serverUrl,
        itemId = itemId,
        imagePath = listOf("Thumb"),
        imageTag = imageTag,
        maxWidth = maxWidth,
    )

    const val DEFAULT_LOGO_MAX_WIDTH: Int = 800

    /**
     * Transparent title-logo URL: `/Items/{id}/Images/Logo?tag={tag}&maxWidth={maxWidth}`.
     *
     * [imageTag] comes from `imageTags.Logo`; when absent only `maxWidth` is sent.
     */
    fun logo(
        serverUrl: String,
        itemId: String,
        imageTag: String? = null,
        maxWidth: Int = DEFAULT_LOGO_MAX_WIDTH,
    ): String = build(
        serverUrl = serverUrl,
        itemId = itemId,
        imagePath = listOf("Logo"),
        imageTag = imageTag,
        maxWidth = maxWidth,
    )

    const val DEFAULT_SEEK_PREVIEW_MAX_WIDTH: Int = 320

    /**
     * Seek-preview frame URL for Emby 4.9 generated video preview thumbnails:
     * `/Items/{id}/Images/Thumbnail?maxWidth=320&tag={tag}&PositionTicks={ticks}[&MediaSourceId=...]&quality=90`.
     *
     * Credentials are injected by OkHttp interceptors; this URL never carries an API key.
     */
    fun seekPreview(
        serverUrl: String,
        itemId: String,
        imageTag: String,
        positionTicks: Long,
        maxWidth: Int = DEFAULT_SEEK_PREVIEW_MAX_WIDTH,
        mediaSourceId: String? = null,
        quality: Int = 90,
    ): String {
        require(maxWidth > 0) { "maxWidth must be > 0; original-size artwork is forbidden" }
        require(itemId.isNotBlank()) { "itemId must not be blank" }
        require(imageTag.isNotBlank()) { "imageTag must not be blank" }
        require(positionTicks >= 0L) { "positionTicks must be >= 0" }
        val normalizedServerUrl = serverUrl.trim().trimEnd('/')
        val builder = normalizedServerUrl.toHttpUrlOrNull()?.newBuilder()
            ?: throw IllegalArgumentException("Invalid Emby server URL: $serverUrl")
        builder.addPathSegment("Items")
        builder.addPathSegment(itemId)
        builder.addPathSegment("Images")
        builder.addPathSegment("Thumbnail")
        builder.addQueryParameter("maxWidth", maxWidth.toString())
        builder.addQueryParameter("tag", imageTag)
        builder.addQueryParameter("PositionTicks", positionTicks.toString())
        mediaSourceId?.takeIf { it.isNotBlank() }?.let { sourceId ->
            builder.addQueryParameter("MediaSourceId", sourceId)
        }
        builder.addQueryParameter("quality", quality.coerceIn(1, 100).toString())
        return builder.build().toString()
    }

    const val DEFAULT_AVATAR_MAX_WIDTH: Int = 300

    /**
     * User avatar URL: `/Users/{userId}/Images/Primary?tag={tag}&maxWidth={maxWidth}`.
     * Pre-login public user avatars use this endpoint; a missing/blank tag omits `tag`.
     */
    fun userAvatar(
        serverUrl: String,
        userId: String,
        imageTag: String? = null,
        maxWidth: Int = DEFAULT_AVATAR_MAX_WIDTH,
    ): String {
        require(maxWidth > 0) { "maxWidth must be > 0; original-size artwork is forbidden" }
        require(userId.isNotBlank()) { "userId must not be blank" }

        val normalizedServerUrl = serverUrl.trim().trimEnd('/')
        val builder = normalizedServerUrl.toHttpUrlOrNull()?.newBuilder()
            ?: throw IllegalArgumentException("Invalid Emby server URL: $serverUrl")

        builder.addPathSegment("Users")
        builder.addPathSegment(userId)
        builder.addPathSegment("Images")
        builder.addPathSegment("Primary")

        imageTag?.takeIf(String::isNotBlank)?.let { tag ->
            builder.addQueryParameter("tag", tag)
        }
        builder.addQueryParameter("maxWidth", maxWidth.toString())

        return builder.build().toString()
    }

    private fun build(
        serverUrl: String,
        itemId: String,
        imagePath: List<String>,
        imageTag: String?,
        maxWidth: Int,
    ): String {
        require(maxWidth > 0) { "maxWidth must be > 0; original-size artwork is forbidden" }
        require(itemId.isNotBlank()) { "itemId must not be blank" }

        val normalizedServerUrl = serverUrl.trim().trimEnd('/')
        val builder = normalizedServerUrl.toHttpUrlOrNull()?.newBuilder()
            ?: throw IllegalArgumentException("Invalid Emby server URL: $serverUrl")

        builder.addPathSegment("Items")
        builder.addPathSegment(itemId)
        builder.addPathSegment("Images")
        imagePath.forEach(builder::addPathSegment)

        imageTag?.takeIf(String::isNotBlank)?.let { tag ->
            builder.addQueryParameter("tag", tag)
        }
        builder.addQueryParameter("maxWidth", maxWidth.toString())

        return builder.build().toString()
    }
}
