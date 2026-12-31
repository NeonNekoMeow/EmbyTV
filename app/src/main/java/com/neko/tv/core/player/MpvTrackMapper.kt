package com.neko.tv.core.player

/**
 * Normalized track entry read from mpv's `track-list` property.
 *
 * Emby's `MediaStream.Index` is NOT mpv's `aid`/`sid`; the two numbering spaces are unrelated.
 */
data class MpvTrackInfo(
    val id: Int,
    val type: String,
    val codec: String? = null,
    val language: String? = null,
    val title: String? = null,
    val external: Boolean = false,
    val externalFilename: String? = null,
)

data class MpvTrackMapping(
    val audioTracks: List<PlayerTrack> = emptyList(),
    val subtitleTracks: List<PlayerTrack> = emptyList(),
    val audioIndexToMpvId: Map<Int, Int> = emptyMap(),
    val subtitleIndexToMpvId: Map<Int, Int> = emptyMap(),
)

/**
 * Pure Kotlin mapper from Emby MediaStreams + mpv `track-list` to selectable [PlayerTrack]s.
 *
 * Matching prefers exact language, then title, then codec, then original stream order; each mpv
 * track is consumed at most once. This avoids hardcoding `aid = embyIndex + 1` assumptions.
 */
object MpvTrackMapper {

    fun map(
        audioStreams: List<PlaybackStream>,
        subtitleStreams: List<PlaybackStream>,
        mpvTracks: List<MpvTrackInfo>,
    ): MpvTrackMapping {
        val mpvAudio = mpvTracks.filter { it.type.equals("audio", ignoreCase = true) }
        val mpvSub = mpvTracks.filter { it.type.equals("sub", ignoreCase = true) }

        val audioPairs = match(audioStreams, mpvAudio)
        val subtitlePairs = match(subtitleStreams, mpvSub)

        return MpvTrackMapping(
            audioTracks = audioPairs.map { (stream, track) -> stream.toPlayerTrack(track) },
            subtitleTracks = subtitlePairs.map { (stream, track) -> stream.toPlayerTrack(track) },
            audioIndexToMpvId = audioPairs.associate { (stream, track) -> stream.embyIndex to track.id },
            subtitleIndexToMpvId = subtitlePairs.associate { (stream, track) -> stream.embyIndex to track.id },
        )
    }

    private fun match(
        streams: List<PlaybackStream>,
        candidates: List<MpvTrackInfo>,
    ): List<Pair<PlaybackStream, MpvTrackInfo>> {
        val remaining = candidates.toMutableList()
        val result = mutableListOf<Pair<PlaybackStream, MpvTrackInfo>>()
        streams.forEachIndexed { ordinal, stream ->
            if (remaining.isEmpty()) return@forEachIndexed
            val bestIndex = remaining.indices.maxByOrNull { index ->
                score(stream, remaining[index], ordinal, index)
            } ?: return@forEachIndexed
            val best = remaining.removeAt(bestIndex)
            result += stream to best
        }
        return result
    }

    private fun score(
        stream: PlaybackStream,
        track: MpvTrackInfo,
        streamOrdinal: Int,
        trackOrdinal: Int,
    ): Int {
        var score = 0
        val lang = stream.language?.trim()?.lowercase().orEmpty()
        val mpvLang = track.language?.trim()?.lowercase().orEmpty()
        if (lang.isNotEmpty() && lang == mpvLang) score += 4

        val title = stream.displayTitle.trim().lowercase()
        val mpvTitle = track.title.orEmpty().trim().lowercase()
        if (title.isNotEmpty() && mpvTitle.isNotEmpty() &&
            (title == mpvTitle || title.contains(mpvTitle) || mpvTitle.contains(title))
        ) {
            score += 3
        }

        val streamUrlName = urlBasename(stream.deliveryUrl)
        val mpvFileName = fileBasename(track.externalFilename)
        if (streamUrlName.isNotEmpty() && streamUrlName == mpvFileName) score += 5

        if (stream.codec.isNotBlank() && stream.codec.equals(track.codec, ignoreCase = true)) score += 2
        if (streamOrdinal == trackOrdinal) score += 1
        return score
    }

    private fun PlaybackStream.toPlayerTrack(track: MpvTrackInfo): PlayerTrack = PlayerTrack(
        embyIndex = embyIndex,
        engineId = track.id,
        title = displayTitle.ifBlank { track.title.orEmpty() },
        language = language,
        isExternal = isExternal || track.external,
    )

    fun defaultMpvIds(
        plan: PlaybackSessionPlan,
        mapping: MpvTrackMapping,
    ): Pair<Int?, Int?> {
        val audioId = plan.defaultAudioStream?.embyIndex?.let { index ->
            mapping.audioTracks.firstOrNull { it.embyIndex == index }?.engineId
        }
        val subtitleId = plan.defaultSubtitleStream?.embyIndex?.let { index ->
            mapping.subtitleTracks.firstOrNull { it.embyIndex == index }?.engineId
        }
        return audioId to subtitleId
    }

    /** Basename of an HTTP delivery URL after removing query/fragment and decoding percent escapes. */
    internal fun urlBasename(url: String?): String {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val path = raw.substringBefore('?').substringBefore('#')
        val decoded = runCatching {
            java.net.URLDecoder.decode(path, "UTF-8")
        }.getOrDefault(path)
        return basename(decoded)
    }

    private fun fileBasename(name: String?): String {
        val raw = name?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val path = raw.substringBefore('?').substringBefore('#')
        return basename(path)
    }

    private fun basename(path: String): String {
        val trimmed = path.trimEnd('/', '\\')
        val slash = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
        return trimmed.substring(slash + 1).lowercase()
    }
}
