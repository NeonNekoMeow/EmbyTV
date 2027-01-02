package com.neko.tv.core.player

/**
 * Minimal [PlaybackRepository] for a direct trailer stream URL: returns one synthetic direct-play
 * plan and never performs Emby PlaybackInfo/Playing/Progress/Stopped requests.
 */
class TrailerPlaybackRepository(
    private val streamUrl: String,
    private val title: String,
    private val itemId: String = "trailer",
) : PlaybackRepository {

    override suspend fun fetchPlan(
        itemId: String,
        mediaSourceId: String?,
        engineType: PlayerEngineType,
        enableDirectPlay: Boolean,
        itemTitle: String,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
    ): PlaybackSessionPlan = PlaybackSessionPlan(
        itemId = this.itemId,
        userId = "",
        serverUrl = "",
        itemTitle = title.ifBlank { itemTitle },
        streamUrl = streamUrl,
        isDirectPlay = true,
        playSessionId = "",
        mediaSourceId = "trailer",
    )

    override suspend fun reportPlaying(
        plan: PlaybackSessionPlan,
        positionMs: Long,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
    ): Result<Unit> = Result.success(Unit)

    override suspend fun reportProgress(
        plan: PlaybackSessionPlan,
        positionMs: Long,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
        eventName: String,
    ): Result<Unit> = Result.success(Unit)

    override suspend fun reportStopped(
        plan: PlaybackSessionPlan,
        positionMs: Long,
    ): Result<Unit> = Result.success(Unit)
}
