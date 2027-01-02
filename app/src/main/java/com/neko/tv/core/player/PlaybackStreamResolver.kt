package com.neko.tv.core.player

import com.neko.tv.core.network.MediaSourceDto
import com.neko.tv.core.network.MediaStreamDto
import com.neko.tv.core.network.PlaybackInfoResponseDto
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Pure Kotlin resolver turning an Emby PlaybackInfo response into a kernel-independent plan.
 *
 * It resolves relative URLs against the server base path (e.g. `https://host/emby`), never puts
 * tokens into URLs, and selects the default audio/subtitle streams deterministically.
 */
object PlaybackStreamResolver {

    private val SENSITIVE_QUERY_NAMES = setOf(
        "token", "api_key", "api-key", "apikey", "access_token", "accesstoken",
        "refresh_token", "client_secret", "device_code", "password", "pw",
        "x-emby-token", "x-api-key", "x-api-token",
    )

    fun resolve(
        serverUrl: String,
        userId: String,
        itemId: String,
        itemTitle: String = "",
        response: PlaybackInfoResponseDto,
        preferredMediaSourceId: String? = null,
        requestedAudioStreamIndex: Int? = null,
        requestedSubtitleStreamIndex: Int? = null,
    ): PlaybackSessionPlan {
        val sources = response.mediaSources
        require(sources.isNotEmpty()) { "PlaybackInfo returned no media sources" }
        val source = selectSource(sources, preferredMediaSourceId) ?: sources.first()
        val fallbackSourceId = source.id.takeIf(String::isNotBlank) ?: itemId

        // Server-side transcode is never used: ignore PlayMethod=Transcode / TranscodingUrl and
        // always build a static direct stream URL locally (DirectStreamUrl or /Videos/{id}/stream).
        val streamUrl = stripSensitiveQuery(
            resolveDirectStreamUrl(serverUrl, itemId, source, response.playSessionId),
        )

        val audioStreams = source.mediaStreams
            .filter { it.type.equals("Audio", ignoreCase = true) }
            .map { it.toPlaybackStream(serverUrl) }
        val subtitleStreams = source.mediaStreams
            .filter { it.type.equals("Subtitle", ignoreCase = true) }
            .map { it.toPlaybackStream(serverUrl) }

        val selectedAudio = requestedAudioStreamIndex?.let { index ->
            audioStreams.firstOrNull { it.embyIndex == index }
        } ?: pickDefaultAudio(audioStreams, source)
        val selectedSubtitle = if (requestedSubtitleStreamIndex != null) {
            subtitleStreams.firstOrNull { it.embyIndex == requestedSubtitleStreamIndex }
        } else {
            pickDefaultSubtitle(subtitleStreams, source)
        }

        val videoStream = source.mediaStreams.firstOrNull { it.type.equals("Video", ignoreCase = true) }
        val audioStream = selectedAudio?.let { picked ->
            source.mediaStreams.firstOrNull { it.index == picked.embyIndex }
        }

        // Every server-provided source can be turned into a local direct stream URL; versions
        // never trigger a transcoding job.
        val availableVersions = sources.mapIndexedNotNull { index, candidate ->
            val candidateUrl = runCatching {
                stripSensitiveQuery(
                    resolveDirectStreamUrl(serverUrl, itemId, candidate, response.playSessionId),
                )
            }.getOrNull() ?: return@mapIndexedNotNull null
            val candidateAudio = candidate.mediaStreams
                .filter { it.type.equals("Audio", ignoreCase = true) }
                .map { it.toPlaybackStream(serverUrl) }
            val candidateSubtitles = candidate.mediaStreams
                .filter { it.type.equals("Subtitle", ignoreCase = true) }
                .map { it.toPlaybackStream(serverUrl) }
            val candidateDefaultAudio = pickDefaultAudio(candidateAudio, candidate)
            val candidateVideo = candidate.mediaStreams
                .firstOrNull { it.type.equals("Video", ignoreCase = true) }
            val candidateAudioStream = candidateDefaultAudio?.let { picked ->
                candidate.mediaStreams.firstOrNull { it.index == picked.embyIndex }
            }
            PlaybackMediaVersion(
                mediaSourceId = candidate.id.takeIf(String::isNotBlank) ?: itemId,
                name = candidate.name?.trim()?.takeIf { it.isNotEmpty() }
                    ?: sourceVersionFallbackName(candidate, index),
                container = candidate.container,
                streamUrl = candidateUrl,
                audioStreams = candidateAudio,
                subtitleStreams = candidateSubtitles,
                defaultAudioStream = candidateDefaultAudio,
                defaultSubtitleStream = pickDefaultSubtitle(candidateSubtitles, candidate),
                videoRangeType = candidateVideo?.videoRangeType,
                videoRange = candidateVideo?.videoRange,
                colorTransfer = candidateVideo?.colorTransfer,
                videoProfile = candidateVideo?.profile,
                videoBitDepth = candidateVideo?.bitDepth,
                audioProfile = candidateAudioStream?.profile,
                audioChannels = candidateAudioStream?.channels,
                audioChannelLayout = candidateAudioStream?.channelLayout,
            )
        }

        return PlaybackSessionPlan(
            itemId = itemId,
            userId = userId,
            serverUrl = serverUrl.trim().trimEnd('/'),
            itemTitle = itemTitle,
            streamUrl = streamUrl,
            isDirectPlay = true,
            playSessionId = response.playSessionId,
            mediaSourceId = fallbackSourceId,
            container = source.container.orEmpty(),
            audioStreams = audioStreams,
            subtitleStreams = subtitleStreams,
            defaultAudioStream = selectedAudio,
            defaultSubtitleStream = selectedSubtitle,
            availableSources = availableVersions,
            videoRangeType = videoStream?.videoRangeType,
            videoRange = videoStream?.videoRange,
            colorTransfer = videoStream?.colorTransfer,
            videoProfile = videoStream?.profile,
            videoBitDepth = videoStream?.bitDepth,
            audioProfile = audioStream?.profile,
            audioChannels = audioStream?.channels,
            audioChannelLayout = audioStream?.channelLayout,
        )
    }

    private fun sourceVersionFallbackName(source: MediaSourceDto, index: Int): String {
        val video = source.mediaStreams.firstOrNull { it.type.equals("Video", ignoreCase = true) }
        val width = video?.width ?: 0
        val height = video?.height ?: 0
        val resolution = when {
            width >= 3840 -> "4K"
            height >= 1080 -> "1080p"
            height >= 720 -> "720p"
            else -> source.container.uppercase().takeIf { it.isNotBlank() }
        }
        return listOfNotNull(resolution, "#${index + 1}").joinToString(" ")
    }

    fun hasSensitiveQuery(url: String): Boolean =
        url.toHttpUrlOrNull()?.queryParameterNames?.any {
            it.lowercase(Locale.ROOT) in SENSITIVE_QUERY_NAMES
        } ?: false

    /**
     * Removes credential query parameters (`api_key`, `token`, …) from a URL. Emby's own
     * `TranscodingUrl` / `DeliveryUrl` responses commonly embed `api_key`; because playback and
     * subtitle requests already authenticate via headers (OkHttp interceptor / mpv
     * `http-header-fields`), stripping keeps the URL playable without ever persisting a token.
     */
    fun stripSensitiveQuery(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        val builder = parsed.newBuilder()
        for (name in parsed.queryParameterNames) {
            if (name.lowercase(Locale.ROOT) in SENSITIVE_QUERY_NAMES) {
                builder.removeAllQueryParameters(name)
            }
        }
        return builder.build().toString()
    }

    /** Resolves an absolute URL or a server-relative path (preserving any `/emby` base path). */
    fun resolveUrl(serverUrl: String, pathOrUrl: String): String {
        val raw = pathOrUrl.trim()
        require(raw.isNotEmpty()) { "Stream path must not be blank" }

        val absolute = raw.toHttpUrlOrNull()
        if (absolute != null && (absolute.scheme == "http" || absolute.scheme == "https")) {
            return stripSensitiveQuery(absolute.toString())
        }

        val base = serverUrl.trim().trimEnd('/').toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid Emby server URL: $serverUrl")
        val relative = ("http://emby.invalid/" + raw.trimStart('/')).toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid relative stream URL: $raw")

        val builder = base.newBuilder()
        relative.pathSegments.forEach(builder::addPathSegment)
        val queryNames = relative.queryParameterNames
        for (name in queryNames) {
            if (name.lowercase(Locale.ROOT) in SENSITIVE_QUERY_NAMES) continue
            relative.queryParameterValues(name).forEach { value ->
                builder.addQueryParameter(name, value)
            }
        }
        return builder.build().toString()
    }

    private fun selectSource(
        sources: List<MediaSourceDto>,
        preferredMediaSourceId: String?,
    ): MediaSourceDto? {
        if (!preferredMediaSourceId.isNullOrBlank()) {
            sources.firstOrNull { it.id == preferredMediaSourceId }?.let { return it }
        }
        return sources.firstOrNull { source -> hasVideoStream(source) } ?: sources.firstOrNull()
    }

    private fun hasVideoStream(source: MediaSourceDto): Boolean =
        source.mediaStreams.isEmpty() ||
            source.mediaStreams.any { it.type.equals("Video", ignoreCase = true) }

    private fun resolveDirectStreamUrl(
        serverUrl: String,
        itemId: String,
        source: MediaSourceDto,
        playSessionId: String,
    ): String {
        if (!source.directStreamUrl.isNullOrBlank()) {
            return resolveUrl(serverUrl, source.directStreamUrl)
        }
        val base = serverUrl.trim().trimEnd('/').toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid Emby server URL: $serverUrl")
        // Some proxies omit Container; the extension-less stream endpoint still serves the file.
        val segment = source.container.trim().takeIf(String::isNotBlank)?.let { "stream.$it" }
            ?: "stream"
        return base.newBuilder()
            .addPathSegment("Videos")
            .addPathSegment(itemId)
            .addPathSegment(segment)
            .addQueryParameter("Static", "true")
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
        // Only same-origin subtitle URLs are exposed to players: mpv's credential headers are
        // global and must never be sent to a third-party host.
        deliveryUrl = deliveryUrl?.takeIf(String::isNotBlank)
            ?.let { resolveUrl(serverUrl, it) }
            ?.takeIf { MpvAuthPolicy.streamMatchesServer(it, serverUrl) },
        format = format,
        isForced = isForced,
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
                stream.language?.lowercase(Locale.ROOT)?.let { lang ->
                    lang.startsWith("zh") || lang.startsWith("chi") || lang.startsWith("chs") ||
                        lang.startsWith("cht")
                } ?: false
            }
    }
}
