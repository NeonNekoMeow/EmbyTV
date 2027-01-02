package com.neko.tv.core.player

import com.neko.tv.core.datastore.SessionSnapshotProvider
import com.neko.tv.core.network.EmbyApi
import com.neko.tv.core.network.NetworkRequestLimiter
import com.neko.tv.core.network.NetworkTypeProvider
import com.neko.tv.core.network.PlaybackInfoRequestDto
import com.neko.tv.core.network.PlayingSessionRequestDto
import com.neko.tv.core.network.PlayingStoppedRequestDto
import com.neko.tv.core.settings.SettingsStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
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
 * PlaybackInfo/Playing/Progress are gated by the global Semaphore(4); the terminal Stopped report
 * uses its own single-request gate and 3s budget so it never waits behind ordinary requests. All
 * calls use relative paths, so the shared OkHttp interceptors inject the current session's auth
 * headers. POSTs are never cached or auto-retried.
 */
@Singleton
class DefaultPlaybackRepository @Inject constructor(
    private val api: EmbyApi,
    private val limiter: NetworkRequestLimiter,
    private val sessionProvider: SessionSnapshotProvider,
    private val settingsStore: SettingsStore,
    private val networkTypeProvider: NetworkTypeProvider,
) : PlaybackRepository {

    /** Dedicated single-request gate for terminal Stopped (never shares Semaphore(4)). */
    private val stoppedLimiter = Semaphore(permits = 1)

    override suspend fun fetchPlan(
        itemId: String,
        mediaSourceId: String?,
        engineType: PlayerEngineType,
        enableDirectPlay: Boolean,
        itemTitle: String,
        audioStreamIndex: Int?,
        subtitleStreamIndex: Int?,
    ): PlaybackSessionPlan {
        val session = checkNotNull(sessionProvider.loadSnapshot().session) {
            "No authenticated Emby session available for playback"
        }
        // Playback never requests server transcoding: the request always advertises DirectPlay /
        // DirectStream, disables transcoding, and uses a fixed effectively-uncapped bitrate
        // (settings like preferDirectPlay/playbackQuality/wifiOnlyHighDef no longer cap it).
        val maxBitrate = DeviceProfiles.DEFAULT_MAX_STREAMING_BITRATE
        val request = PlaybackInfoRequestDto(
            userId = session.userId,
            maxStreamingBitrate = maxBitrate,
            deviceProfile = DeviceProfiles.forEngine(
                type = engineType,
                maxStreamingBitrate = maxBitrate,
            ),
            enableDirectPlay = true,
            enableDirectStream = true,
            enableTranscoding = false,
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

    /**
     * Terminal Stopped never waits for the shared Semaphore(4): ordinary Emby requests can hold
     * those permits for up to 30s, which would drop the final progress update. It uses its own
     * single-request gate and a 3s end-to-end budget, never retries, and keeps the same
     * origin-scoped auth/sanitized logging through the shared Retrofit/OkHttp stack.
     */
    override suspend fun reportStopped(
        plan: PlaybackSessionPlan,
        positionMs: Long,
    ): Result<Unit> = try {
        val completed = withTimeoutOrNull(STOPPED_TIMEOUT_MILLIS) {
            stoppedLimiter.withPermit {
                val response = api.reportStopped(
                    PlayingStoppedRequestDto(
                        itemId = plan.itemId,
                        mediaSourceId = plan.mediaSourceId,
                        positionTicks = PlaybackTicks.fromMs(positionMs),
                        playSessionId = plan.playSessionId,
                    ),
                )
                if (!response.isSuccessful) {
                    error("Playback report HTTP ${response.code()}")
                }
            }
        }
        if (completed == null) {
            Result.failure(IllegalStateException("Playback Stopped report timed out"))
        } else {
            Result.success(Unit)
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (throwable: Throwable) {
        Result.failure(throwable)
    }

    private suspend fun safePost(block: suspend () -> Response<Unit>): Result<Unit> = try {
        val response = limiter.withPermit { block() }
        if (!response.isSuccessful) {
            error("Playback report HTTP ${response.code()}")
        }
        Result.success(Unit)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (throwable: Throwable) {
        Result.failure(throwable)
    }

    companion object {
        /** Cellular high-def ceiling applied when `wifiOnlyHighDef` is enabled. */
        const val CELLULAR_BITRATE_CEILING: Long = 8_000_000L

        /** Terminal Stopped end-to-end budget; Progress/Playing remain 8s. */
        const val STOPPED_TIMEOUT_MILLIS: Long = 3_000L

        /**
         * Pure bitrate resolution shared with tests: the quality preset capped by the resolution
         * ceiling, and additionally by 8 Mbps on cellular when wifiOnlyHighDef is set. Network
         * detection is injected via [networkIsCellularSupplier] so JVM tests stay deterministic.
         */
        fun effectiveBitrate(
            settings: com.neko.tv.core.settings.AppSettings,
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
