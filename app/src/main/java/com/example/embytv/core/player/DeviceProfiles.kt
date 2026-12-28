package com.example.embytv.core.player

import com.example.embytv.core.network.DeviceProfileDto
import com.example.embytv.core.network.DirectPlayProfileDto
import com.example.embytv.core.network.SubtitleProfileDto
import com.example.embytv.core.network.TranscodingProfileDto

/**
 * Builds the Emby DeviceProfile for each playback engine.
 *
 * Media3 exposes a conservative Android codec set; DTS / TrueHD / PCM are intentionally omitted
 * from Media3 DirectPlay so the server transcodes them to a codec the platform decoder supports.
 * mpv ships its own decoders, so those lossless/surround codecs can be DirectPlayed there.
 * Transcoding is identical for both engines: HLS / TS / H.264 with AAC or AC3 stereo.
 */
object DeviceProfiles {

    const val DEFAULT_MAX_STREAMING_BITRATE: Long = 120_000_000L

    private const val COMMON_CONTAINERS = "mp4,mkv,mov,ts,m2ts,webm"
    private const val COMMON_VIDEO_CODECS = "h264,hevc,vp9"
    private const val COMMON_AUDIO_CODECS = "aac,mp3,ac3,eac3,flac,opus,vorbis"

    private const val MPV_EXTRA_CONTAINERS = ",avi"
    private const val MPV_EXTRA_VIDEO_CODECS = ",av1,mpeg4,mpeg2video"
    // mpv decodes DTS / TrueHD / PCM locally; Media3 relies on platform decoders and transcodes them.
    private const val MPV_EXTRA_AUDIO_CODECS = ",dts,truehd,pcm"

    private val transcodingProfiles = listOf(
        TranscodingProfileDto(
            type = "Video",
            container = "ts",
            protocol = "hls",
            videoCodec = "h264",
            audioCodec = "aac,ac3",
            maxAudioChannels = 2,
        ),
    )

    fun forEngine(
        type: PlayerEngineType,
        enableDirectPlay: Boolean = true,
        maxStreamingBitrate: Long = DEFAULT_MAX_STREAMING_BITRATE,
    ): DeviceProfileDto = DeviceProfileDto(
        name = "EmbyTV-${type.displayName}",
        maxStreamingBitrate = maxStreamingBitrate,
        directPlayProfiles = if (enableDirectPlay) {
            listOf(
                DirectPlayProfileDto(
                    container = when (type) {
                        PlayerEngineType.MEDIA3 -> COMMON_CONTAINERS
                        PlayerEngineType.MPV -> COMMON_CONTAINERS + MPV_EXTRA_CONTAINERS
                    },
                    videoCodec = when (type) {
                        PlayerEngineType.MEDIA3 -> COMMON_VIDEO_CODECS
                        PlayerEngineType.MPV -> COMMON_VIDEO_CODECS + MPV_EXTRA_VIDEO_CODECS
                    },
                    audioCodec = when (type) {
                        PlayerEngineType.MEDIA3 -> COMMON_AUDIO_CODECS
                        PlayerEngineType.MPV -> COMMON_AUDIO_CODECS + MPV_EXTRA_AUDIO_CODECS
                    },
                ),
            )
        } else {
            emptyList()
        },
        transcodingProfiles = transcodingProfiles,
        subtitleProfiles = when (type) {
            PlayerEngineType.MEDIA3 -> listOf("srt", "vtt")
            // ass/ssa are rendered by mpv/libass; Media3 does not support them in this stage.
            PlayerEngineType.MPV -> listOf("srt", "vtt", "ass", "ssa")
        }.map { SubtitleProfileDto(format = it, method = "External") },
    )
}
