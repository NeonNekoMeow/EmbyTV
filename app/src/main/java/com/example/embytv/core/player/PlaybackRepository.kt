package com.example.embytv.core.player

import com.example.embytv.core.datastore.SessionSnapshotProvider
import com.example.embytv.core.network.EmbyApi
import com.example.embytv.core.network.NetworkRequestLimiter
import com.example.embytv.core.network.NetworkTypeProvider
import com.example.embytv.core.network.PlaybackInfoRequestDto
import com.example.embytv.core.network.PlayingSessionRequestDto
import com.example.embytv.core.network.PlayingStoppedRequestDto
import com.example.embytv.core.settings.SettingsStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import retrofit2.Response

/** All playback-related Emby HTTP calls; injectable so tests can use an in-memory double. */
interface PlaybackRepository {
    suspend fun fetchPlan(
        itemId: String,
        mediaSourceId: String?,
        engineType: PlayerEngineType,
        enableDirectPlay: Boolean = true,
        itemTitle: String = "",
        audioStreamIndex: Int? = null,
        subtitleStreamIndex: Int? = null,
    ): PlaybackSessionPlan

    suspend fun reportPlaying(
        plan: PlaybackSessionPlan,
        positionMs: Long,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
    ): Result<Unit>

    suspend fun reportProgress(
        plan: PlaybackSessionPlan,
        positionMs: Long,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
        eventName: String,
    ): Result<Unit>

    suspend fun reportStopped(
        plan: PlaybackSessionPlan,
        positionMs: Long,
    ): Result<Unit>
}

/**
 * Production implementation.
 *
 * Every call is gated by the global Semaphore(4) and uses relative paths, so the shared OkHttp
 * interceptors inject the current session's auth headers. POSTs are never cached or auto-retried.
 */
@Singleton
class DefaultPlaybackRepository @Inject constructor(
    private val api: EmbyApi,
    private val limiter: NetworkRequestLimiter,
    private val sessionProvider: SessionSnapshotProvider,
    private val settingsStore: SettingsStore,
    private val networkTypeProvider: NetworkTypeProvider,
) : PlaybackRepository {

    override suspend fun fetchPlan(
        itemId: String,
        mediaSourceId: String?,
        engineType: PlayerEngineType,
        enableDirectPlay: Boolean,
        itemTitle: String,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
    ): PlaybackSessionPlan {
        val session = checkNotNull(sessionProvider.currentSnapshot().session) {
            "No authenticated Emby session available for playback"
        }
        // Settings are read as one snapshot at each real playback start / explicit reload;
        // playback never observes the Flow mid-session.
        val settings = settingsStore.snapshot()
        val effectiveDirectPlay = enableDirectPlay && settings.preferDirectPlay
        val maxBitrate = effectiveBitrate(settings) { networkTypeProvider.isCellular() }
        val request = PlaybackInfoRequestDto(
            userId = session.userId,
            maxStreamingBitrate = maxBitrate,
            deviceProfile = DeviceProfiles.forEngine(
                type = engineType,
                enableDirectPlay = effectiveDirectPlay,
                maxStreamingBitrate = maxBitrate,
            ),
            enableDirectPlay = if (effectiveDirectPlay) null else false,
            audioStreamIndex = audioStreamIndex,
            subtitleStreamIndex = subtitleStreamIndex,
        )
        val response = limiter.withPermit {
            api.getPlaybackInfo(itemId = itemId, userId = session.userId, request = request)
        }
        return PlaybackStreamResolver.resolve(
            serverUrl = session.serverUrl,
            userId = session.userId,
            itemId = itemId,
            itemTitle = itemTitle,
            response = response,
            preferredMediaSourceId = mediaSourceId,
            allowDirectPlay = effectiveDirectPlay,
            requestedAudioStreamIndex = audioStreamIndex,
            requestedSubtitleStreamIndex = subtitleStreamIndex,
        )
    }

    override suspend fun reportPlaying(
        plan: PlaybackSessionPlan,
        positionMs: Long,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
    ): Result<Unit> = safePost {
        api.reportPlaying(
            PlayingSessionRequestDto(
                itemId = plan.itemId,
                mediaSourceId = plan.mediaSourceId,
                positionTicks = PlaybackTicks.fromMs(positionMs),
                audioStreamIndex = audioStreamIndex,
                subtitleStreamIndex = subtitleStreamIndex,
                playMethod = plan.playMethod,
                playSessionId = plan.playSessionId,
            ),
        )
    }

    override suspend fun reportProgress(
        plan: PlaybackSessionPlan,
        positionMs: Long,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
        eventName: String,
    ): Result<Unit> = safePost {
        api.reportProgress(
            PlayingSessionRequestDto(
                itemId = plan.itemId,
                mediaSourceId = plan.mediaSourceId,
                positionTicks = PlaybackTicks.fromMs(positionMs),
                audioStreamIndex = audioStreamIndex,
                subtitleStreamIndex = subtitleStreamIndex,
                playMethod = plan.playMethod,
                playSessionId = plan.playSessionId,
                eventName = eventName,
            ),
        )
    }

    override suspend fun reportStopped(
        plan: PlaybackSessionPlan,
        positionMs: Long,
    ): Result<Unit> = safePost {
        api.reportStopped(
            PlayingStoppedRequestDto(
                itemId = plan.itemId,
                mediaSourceId = plan.mediaSourceId,
                positionTicks = PlaybackTicks.fromMs(positionMs),
                playSessionId = plan.playSessionId,
            ),
        )
    }

    private suspend fun safePost(block: suspend () -> Response<Unit>): Result<Unit> =
        runCatching {
            val response = limiter.withPermit { block() }
            if (!response.isSuccessful) {
                error("Playback report HTTP ${response.code()}")
            }
        }

    companion object {
        /** Cellular high-def ceiling applied when `wifiOnlyHighDef` is enabled. */
        const val CELLULAR_BITRATE_CEILING: Long = 8_000_000L

        /**
         * Pure bitrate resolution shared with tests: the quality preset capped by the resolution
         * ceiling, and additionally by 8 Mbps on cellular when wifiOnlyHighDef is set. Network
         * detection is injected via [networkIsCellularSupplier] so JVM tests stay deterministic.
         */
        fun effectiveBitrate(
            settings: com.example.embytv.core.settings.AppSettings,
            networkIsCellularSupplier: () -> Boolean = { false },
        ): Long {
            val base = minOf(
                settings.playbackQuality.bitrate,
                settings.resolution.bitrateCeiling,
            )
            return if (settings.wifiOnlyHighDef && networkIsCellularSupplier()) {
                minOf(base, CELLULAR_BITRATE_CEILING)
            } else {
                base
            }
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlaybackRepositoryModule {
    @Binds
    @Singleton
    abstract fun bindPlaybackRepository(impl: DefaultPlaybackRepository): PlaybackRepository
}
