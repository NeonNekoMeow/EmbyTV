package com.example.embytv.core.player

import com.example.embytv.core.network.MediaSourceDto
import com.example.embytv.core.network.MediaStreamDto
import com.example.embytv.core.network.PlaybackInfoResponseDto
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Pure Kotlin resolver turning an Emby PlaybackInfo response into a kernel-independent plan.
 *
 * It resolves relative URLs against the server base path (e.g. `https://host/emby`), never puts
 * tokens into URLs, and selects the default audio/subtitle streams deterministically.
 */
object PlaybackStreamResolver {

    private val SENSITIVE_QUERY_NAMES = setOf(
        "token", "api_key", "apikey", "access_token", "password", "x-emby-token",
    )

    fun resolve(
        serverUrl: String,
        userId: String,
        itemId: String,
        itemTitle: String = "",
        response: PlaybackInfoResponseDto,
        preferredMediaSourceId: String? = null,
        allowDirectPlay: Boolean = true,
        requestedAudioStreamIndex: Int? = null,
        requestedSubtitleStreamIndex: Int? = null,
    ): PlaybackSessionPlan {
        val sources = response.mediaSources
        require(sources.isNotEmpty()) { "PlaybackInfo returned no media sources" }

        val source = selectSource(sources, preferredMediaSourceId)
        val serverRequestsTranscode = response.playMethod.equals("Transcode", ignoreCase = true)
        val isDirectPlay = allowDirectPlay &&
            !serverRequestsTranscode &&
            (source.supportsDirectPlay || !source.directStreamUrl.isNullOrBlank())

        val streamUrl = if (isDirectPlay) {
            resolveDirectStreamUrl(serverUrl, itemId, source, response.playSessionId)
        } else {
            resolveTranscodeUrl(serverUrl, itemId, source, response.playSessionId)
        }
        require(!hasSensitiveQuery(streamUrl)) { "Stream URL must not contain credentials" }

        val audioStreams = source.mediaStreams
            .filter { it.type.equals("Audio", ignoreCase = true) }
            .map { it.toPlaybackStream(serverUrl) }
        val subtitleStreams = source.mediaStreams
            .filter { it.type.equals("Subtitle", ignoreCase = true) }
            .map { it.toPlaybackStream(serverUrl) }

        return PlaybackSessionPlan(
            itemId = itemId,
            userId = userId,
            serverUrl = serverUrl.trim().trimEnd('/'),
            itemTitle = itemTitle,
            streamUrl = streamUrl,
            isDirectPlay = isDirectPlay,
            playSessionId = response.playSessionId,
            mediaSourceId = source.id,
            container = source.container,
            transcodingUrl = source.transcodingUrl?.takeIf(String::isNotBlank)
                ?.let { resolveUrl(serverUrl, it) },
            audioStreams = audioStreams,
            subtitleStreams = subtitleStreams,
            defaultAudioStream = requestedAudioStreamIndex?.let { index ->
                audioStreams.firstOrNull { it.embyIndex == index }
            } ?: pickDefaultAudio(audioStreams, source),
            defaultSubtitleStream = if (requestedSubtitleStreamIndex != null) {
                subtitleStreams.firstOrNull { it.embyIndex == requestedSubtitleStreamIndex }
            } else {
                pickDefaultSubtitle(subtitleStreams, source)
            },
        )
    }

    fun hasSensitiveQuery(url: String): Boolean =
        url.toHttpUrlOrNull()?.queryParameterNames?.any {
            it.lowercase() in SENSITIVE_QUERY_NAMES
        } ?: false

    /** Resolves an absolute URL or a server-relative path (preserving any `/emby` base path). */
    fun resolveUrl(serverUrl: String, pathOrUrl: String): String {
        val raw = pathOrUrl.trim()
        require(raw.isNotEmpty()) { "Stream path must not be blank" }

        val absolute = raw.toHttpUrlOrNull()
        if (absolute != null && (absolute.scheme == "http" || absolute.scheme == "https")) {
            require(!hasSensitiveQuery(absolute.toString())) { "URL must not contain credentials" }
            return absolute.toString()
        }

        val base = serverUrl.trim().trimEnd('/').toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid Emby server URL: $serverUrl")
        val relative = ("http://emby.invalid/" + raw.trimStart('/')).toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid relative stream URL: $raw")

        val builder = base.newBuilder()
        relative.pathSegments.forEach(builder::addPathSegment)
        val queryNames = relative.queryParameterNames
        for (name in queryNames) {
            relative.queryParameterValues(name).forEach { value ->
                builder.addQueryParameter(name, value)
            }
        }
        val resolved = builder.build().toString()
        require(!hasSensitiveQuery(resolved)) { "URL must not contain credentials" }
        return resolved
    }

    private fun selectSource(
        sources: List<MediaSourceDto>,
        preferredMediaSourceId: String?,
    ): MediaSourceDto {
        if (!preferredMediaSourceId.isNullOrBlank()) {
            sources.firstOrNull { it.id == preferredMediaSourceId }?.let { return it }
        }
        return sources.firstOrNull { source ->
            val hasVideo = source.mediaStreams.isEmpty() ||
                source.mediaStreams.any { it.type.equals("Video", ignoreCase = true) }
            hasVideo && (source.supportsDirectPlay || source.supportsTranscoding ||
                !source.directStreamUrl.isNullOrBlank() || !source.transcodingUrl.isNullOrBlank())
        } ?: sources.first()
    }

    private fun resolveDirectStreamUrl(
        serverUrl: String,
        itemId: String,
        source: MediaSourceDto,
        playSessionId: String,
    ): String {
        if (!source.directStreamUrl.isNullOrBlank()) {
            return resolveUrl(serverUrl, source.directStreamUrl)
        }
        require(source.container.isNotBlank()) { "DirectPlay media source has no container" }
        val base = serverUrl.trim().trimEnd('/').toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid Emby server URL: $serverUrl")
        return base.newBuilder()
            .addPathSegment("Videos")
            .addPathSegment(itemId)
            .addPathSegment("stream.${source.container}")
            .addQueryParameter("Static", "true")
            .addQueryParameter("MediaSourceId", source.id)
            .addQueryParameter("PlaySessionId", playSessionId)
            .build()
            .toString()
    }

    private fun resolveTranscodeUrl(
        serverUrl: String,
        itemId: String,
        source: MediaSourceDto,
        playSessionId: String,
    ): String {
        if (!source.transcodingUrl.isNullOrBlank()) {
            return resolveUrl(serverUrl, source.transcodingUrl)
        }
        val base = serverUrl.trim().trimEnd('/').toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid Emby server URL: $serverUrl")
        return base.newBuilder()
            .addPathSegment("Videos")
            .addPathSegment(itemId)
            .addPathSegment("master.m3u8")
            .addQueryParameter("MediaSourceId", source.id)
            .addQueryParameter("PlaySessionId", playSessionId)
            .build()
            .toString()
    }

    private fun MediaStreamDto.toPlaybackStream(serverUrl: String): PlaybackStream = PlaybackStream(
        embyIndex = index,
        type = type,
        codec = codec,
        displayTitle = displayTitle.orEmpty(),
        language = language,
        isDefault = isDefault,
        isExternal = isExternal,
        deliveryUrl = deliveryUrl?.takeIf(String::isNotBlank)?.let { resolveUrl(serverUrl, it) },
        format = format,
    )

    private fun pickDefaultAudio(
        streams: List<PlaybackStream>,
        source: MediaSourceDto,
    ): PlaybackStream? {
        val preferred = source.defaultAudioStreamIndex
        return streams.firstOrNull { it.embyIndex == preferred }
            ?: streams.firstOrNull { it.isDefault }
            ?: streams.firstOrNull()
    }

    private fun pickDefaultSubtitle(
        streams: List<PlaybackStream>,
        source: MediaSourceDto,
    ): PlaybackStream? {
        val preferred = source.defaultSubtitleStreamIndex
        // Emby uses -1 to mean "subtitles off".
        if (preferred == -1) return null
        if (preferred != null) {
            return streams.firstOrNull { it.embyIndex == preferred }
        }
        return streams.firstOrNull { it.isDefault }
            ?: streams.firstOrNull { stream ->
                stream.language?.lowercase()?.let { lang ->
                    lang.startsWith("zh") || lang.startsWith("chi") || lang.startsWith("chs") ||
                        lang.startsWith("cht")
                } ?: false
            }
    }
}
