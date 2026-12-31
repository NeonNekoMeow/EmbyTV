package com.neko.tv.core.player

import com.neko.tv.core.network.MediaSourceDto
import com.neko.tv.core.network.MediaStreamDto
import com.neko.tv.core.network.PlaybackInfoResponseDto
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
        val errorResponse = !response.errorCode.isNullOrBlank()
        require(sources.isNotEmpty() || errorResponse) { "PlaybackInfo returned no media sources" }
        val source = if (errorResponse && sources.isEmpty()) {
            null
        } else {
            selectSource(sources, preferredMediaSourceId) ?: sources.first()
        }
        val fallbackSourceId = source?.id ?: itemId

        val serverRequestsTranscode = response.playMethod.equals("Transcode", ignoreCase = true)
        val isDirectPlay = source != null &&
            allowDirectPlay &&
            !serverRequestsTranscode &&
            (source.supportsDirectPlay || !source.directStreamUrl.isNullOrBlank()) &&
            !errorResponse

        val rawStreamUrl = if (isDirectPlay) {
            resolveDirectStreamUrl(serverUrl, itemId, source!!, response.playSessionId)
        } else {
            resolveTranscodeUrl(serverUrl, itemId, source, response, response.playSessionId)
        }
        // Defense in depth: credentials never survive into the plan (never played, never logged).
        val streamUrl = stripSensitiveQuery(rawStreamUrl)

        val audioStreams = source?.mediaStreams
            .orEmpty()
            .filter { it.type.equals("Audio", ignoreCase = true) }
            .map { it.toPlaybackStream(serverUrl) }
        val subtitleStreams = source?.mediaStreams
            .orEmpty()
            .filter { it.type.equals("Subtitle", ignoreCase = true) }
            .map { it.toPlaybackStream(serverUrl) }

        // Other server-provided versions from the same PlaybackInfo response whose direct stream
        // can be constructed locally. Transcode-only entries are intentionally excluded so
        // switching versions never asks the server to start a transcoding job.
        val availableVersions = if (errorResponse) {
            emptyList()
        } else {
            sources.mapIndexedNotNull { index, candidate ->
                val directCandidate = !candidate.directStreamUrl.isNullOrBlank() || candidate.supportsDirectPlay
                if (!directCandidate) return@mapIndexedNotNull null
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
                PlaybackMediaVersion(
                    mediaSourceId = candidate.id.takeIf(String::isNotBlank) ?: itemId,
                    name = candidate.name?.trim()?.takeIf { it.isNotEmpty() }
                        ?: sourceVersionFallbackName(candidate, index),
                    container = candidate.container,
                    streamUrl = candidateUrl,
                    audioStreams = candidateAudio,
                    subtitleStreams = candidateSubtitles,
                    defaultAudioStream = pickDefaultAudio(candidateAudio, candidate),
                    defaultSubtitleStream = pickDefaultSubtitle(candidateSubtitles, candidate),
                )
            }
        }

        return PlaybackSessionPlan(
            itemId = itemId,
            userId = userId,
            serverUrl = serverUrl.trim().trimEnd('/'),
            itemTitle = itemTitle,
            streamUrl = streamUrl,
            isDirectPlay = isDirectPlay,
            playSessionId = response.playSessionId,
            mediaSourceId = fallbackSourceId,
            container = source?.container.orEmpty(),
            transcodingUrl = source?.transcodingUrl
                ?.takeIf(String::isNotBlank)
                ?.let { resolveUrl(serverUrl, it) }
                ?: if (isDirectPlay) null else streamUrl,
            audioStreams = audioStreams,
            subtitleStreams = subtitleStreams,
            defaultAudioStream = requestedAudioStreamIndex?.let { index ->
                audioStreams.firstOrNull { it.embyIndex == index }
            } ?: source?.let { pickDefaultAudio(audioStreams, it) },
            defaultSubtitleStream = if (requestedSubtitleStreamIndex != null) {
                subtitleStreams.firstOrNull { it.embyIndex == requestedSubtitleStreamIndex }
            } else {
                source?.let { pickDefaultSubtitle(subtitleStreams, it) }
            },
            availableSources = availableVersions,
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
            it.lowercase() in SENSITIVE_QUERY_NAMES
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
            if (name.lowercase() in SENSITIVE_QUERY_NAMES) {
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
            if (name.lowercase() in SENSITIVE_QUERY_NAMES) continue
            relative.queryParameterValues(name).forEach { value ->
                builder.addQueryParameter(name, value)
            }
        }
        return builder.build().toString()
    }

    /**
     * Emby for Android is allowed to play without a resolved source: some servers (Jellyfin-based
     * proxies, broken plugins, transient auth failures) answer PlaybackInfo with 200 OK but an
     * `ErrorCode` and no `MediaSources`. For those cases we fall back to the server's generic
     * `/Videos/{itemId}/{segment}` endpoint (HLS master.m3u8 with MediaSourceId/PlaySessionId,
     * or static `stream` when no session exists), which the players load with their normal
     * request headers. A plain empty-source response without an error code still throws, so the
     * UI can show "no playable media sources" instead of a misleading network error.
     */
    private fun resolveUrlWithStaticFallback(
        serverUrl: String,
        itemId: String,
        sourceId: String,
        playSessionId: String,
        pathSegment: String,
    ): String {
        val base = serverUrl.trim().trimEnd('/').toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid Emby server URL: $serverUrl")
        return base.newBuilder()
            .addPathSegment("Videos")
            .addPathSegment(itemId)
            .addPathSegment(pathSegment)
            .addQueryParameter("MediaSourceId", sourceId)
            .addQueryParameter("PlaySessionId", playSessionId)
            .build()
            .toString()
    }

    private fun selectSource(
        sources: List<MediaSourceDto>,
        preferredMediaSourceId: String?,
    ): MediaSourceDto? {
        if (!preferredMediaSourceId.isNullOrBlank()) {
            sources.firstOrNull { it.id == preferredMediaSourceId }?.let { return it }
        }
        return sources.firstOrNull { source -> hasPlayableStream(source) }
    }

    private fun hasPlayableStream(source: MediaSourceDto): Boolean {
        val hasVideo = source.mediaStreams.isEmpty() ||
            source.mediaStreams.any { it.type.equals("Video", ignoreCase = true) }
        return hasVideo && (source.supportsDirectPlay || source.supportsTranscoding ||
            !source.directStreamUrl.isNullOrBlank() || !source.transcodingUrl.isNullOrBlank())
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

    private fun resolveTranscodeUrl(
        serverUrl: String,
        itemId: String,
        source: MediaSourceDto?,
        response: PlaybackInfoResponseDto,
        playSessionId: String,
    ): String {
        val transcodingUrl = source?.transcodingUrl
        if (!transcodingUrl.isNullOrBlank()) {
            return resolveUrl(serverUrl, transcodingUrl)
        }
        // A plain empty-source response without an error code never reaches this path (the caller
        // throws earlier). Normal transcodes and ErrorCode-only responses both use the generic
        // HLS endpoint under /Videos/{itemId}/master.m3u8 with MediaSourceId/PlaySessionId; only
        // an unexpected empty-source/no-error response falls back to the static stream endpoint.
        val segment = if (source != null || !response.errorCode.isNullOrBlank()) {
            "master.m3u8"
        } else {
            "stream"
        }
        return resolveUrlWithStaticFallback(
            serverUrl = serverUrl,
            itemId = itemId,
            sourceId = source?.id ?: itemId,
            playSessionId = playSessionId,
            pathSegment = segment,
        )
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
                stream.language?.lowercase()?.let { lang ->
                    lang.startsWith("zh") || lang.startsWith("chi") || lang.startsWith("chs") ||
                        lang.startsWith("cht")
                } ?: false
            }
    }
}
