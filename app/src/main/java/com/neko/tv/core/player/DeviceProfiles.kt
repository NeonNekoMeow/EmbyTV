package com.neko.tv.core.player

import com.neko.tv.core.network.DeviceProfileDto
import com.neko.tv.core.network.DirectPlayProfileDto
import com.neko.tv.core.network.SubtitleProfileDto

/**
 * Builds the Emby DeviceProfile for playback.
 *
 * The app never requests server-side transcoding: every engine advertises the same maximal
 * DirectPlay set and no transcoding profiles. Unsupported codecs/containers are handled locally
 * (mpv local decoders / GPU tone mapping / audio downmix, or an explicit local error) rather
 * than by asking Emby to transcode.
 */
object DeviceProfiles {

    /** Effectively uncapped bitrate so the server never chooses transcode because of a cap. */
    const val DEFAULT_MAX_STREAMING_BITRATE: Long = 1_000_000_000L

    private const val DIRECT_CONTAINERS =
        "mp4,mkv,mov,ts,m2ts,webm,avi,wmv,flv,mpg,mpeg,m4v,3gp,ogm,asf"
    private const val DIRECT_VIDEO_CODECS =
        "h264,hevc,vp8,vp9,av1,mpeg4,mpeg2video,vc1,wmv3,msmpeg4v3,flv1"
    private const val DIRECT_AUDIO_CODECS =
        "aac,mp3,ac3,eac3,flac,opus,vorbis,dts,truehd,pcm,pcm_s16le,pcm_s24le,alac,wma,wmapro"

    private val SUBTITLE_FORMATS = listOf("srt", "vtt", "sub", "ass", "ssa", "txt")

    /**
     * [enableDirectPlay] is kept for source compatibility with older callers and tests, but is
     * intentionally ignored: requests always advertise DirectPlay and never transcode.
     */
    @Suppress("UNUSED_PARAMETER")
    fun forEngine(
        type: PlayerEngineType,
        enableDirectPlay: Boolean = true,
        maxStreamingBitrate: Long = DEFAULT_MAX_STREAMING_BITRATE,
    ): DeviceProfileDto = DeviceProfileDto(
        name = "EmbyTV-${type.displayName}",
        maxStreamingBitrate = maxStreamingBitrate,
        directPlayProfiles = listOf(
            DirectPlayProfileDto(
                container = DIRECT_CONTAINERS,
                videoCodec = DIRECT_VIDEO_CODECS,
                audioCodec = DIRECT_AUDIO_CODECS,
            ),
        ),
        transcodingProfiles = emptyList(),
        subtitleProfiles = SUBTITLE_FORMATS.map { SubtitleProfileDto(format = it, method = "External") },
    )
}
