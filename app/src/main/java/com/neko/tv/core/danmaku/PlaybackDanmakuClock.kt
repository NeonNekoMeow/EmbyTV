package com.neko.tv.core.danmaku

import com.neko.tv.core.common.MonotonicClock
import com.neko.tv.core.danmaku.engine.utils.DanmakuClock
import kotlin.math.abs

/**
 * Smooth video-position clock for the external-clock AkDanmaku fork.
 *
 * The player reports an anchor position roughly every 500ms. Between reports this clock
 * interpolates with [elapsedClock] and the current playback speed, freezing while paused,
 * buffering, preparing or switching, and following the seek preview while scrubbing. Large
 * deviations from the engine-reported position re-anchor the timeline to eliminate drift.
 */
class PlaybackDanmakuClock(
    private val elapsedClock: MonotonicClock,
) : DanmakuClock {

    private var anchorPositionMs: Long = 0L
    private var anchorElapsedMs: Long = 0L
    private var lastReportedPositionMs: Long = 0L
    private var previewMs: Long? = null
    private var advancing: Boolean = false
    private var speed: Float = 1f
    private var initialized: Boolean = false
    private var timelineKey: String = ""

    /**
     * Called for every high-frequency progress update. When [seekPreviewMs] is non-null the
     * clock tracks the preview target; otherwise it re-anchors on large jumps and keeps
     * interpolating between minor 500ms polling deltas.
     */
    @Synchronized
    fun updatePosition(positionMs: Long, seekPreviewMs: Long? = null) {
        val now = elapsedClock.nowMillis()
        val reported = positionMs.coerceAtLeast(0L)
        lastReportedPositionMs = reported
        if (seekPreviewMs != null) {
            previewMs = seekPreviewMs.coerceAtLeast(0L)
            return
        }
        val wasPreviewing = previewMs != null
        previewMs = null
        if (!initialized) {
            anchorPositionMs = reported
            anchorElapsedMs = now
            initialized = true
            return
        }
        if (wasPreviewing) {
            anchorPositionMs = reported
            anchorElapsedMs = now
            return
        }
        if (!advancing) {
            anchorPositionMs = reported
            anchorElapsedMs = now
            return
        }
        val predicted = currentTimeLocked(now)
        if (abs(reported - predicted) > RESYNC_THRESHOLD_MS) {
            anchorPositionMs = reported
            anchorElapsedMs = now
        }
    }

    /**
     * Called when playback chrome state changes. [timelineKey] identifies the current
     * episode/media version/engine; changing it re-anchors without a jump.
     */
    @Synchronized
    fun updatePlaybackState(
        isPlaying: Boolean,
        isReady: Boolean,
        isBuffering: Boolean,
        isPreparing: Boolean,
        isReloadingStream: Boolean,
        isTrackSwitching: Boolean,
        isEpisodeSwitching: Boolean,
        isSwitchingEngine: Boolean,
        hasError: Boolean,
        playbackSpeed: Float,
        timelineKey: String,
    ) {
        val now = elapsedClock.nowMillis()
        val safeSpeed = playbackSpeed
            .takeIf { it.isFinite() && it > 0f }
            ?.coerceIn(MIN_SPEED, MAX_SPEED)
            ?: 1f
        val nextAdvancing = isPlaying &&
            isReady &&
            !isBuffering &&
            !isPreparing &&
            !isReloadingStream &&
            !isTrackSwitching &&
            !isEpisodeSwitching &&
            !isSwitchingEngine &&
            !hasError

        if (!initialized) {
            anchorPositionMs = lastReportedPositionMs
            anchorElapsedMs = now
            initialized = true
        }

        if (timelineKey != this.timelineKey) {
            val captured = currentTimeLocked(now)
            this.timelineKey = timelineKey
            anchorPositionMs = captured
            anchorElapsedMs = now
            speed = safeSpeed
            advancing = nextAdvancing
            return
        }

        if (nextAdvancing != advancing || safeSpeed != speed) {
            anchorPositionMs = currentTimeLocked(now)
            anchorElapsedMs = now
        }
        advancing = nextAdvancing
        speed = safeSpeed
    }

    /** Forces a new anchor at [positionMs] (used on explicit timeline resets). */
    @Synchronized
    fun reset(positionMs: Long) {
        val now = elapsedClock.nowMillis()
        anchorPositionMs = positionMs.coerceAtLeast(0L)
        lastReportedPositionMs = anchorPositionMs
        anchorElapsedMs = now
        previewMs = null
        initialized = true
    }

    @Synchronized
    override fun currentTimeMs(): Long =
        currentTimeLocked(elapsedClock.nowMillis())

    private fun currentTimeLocked(now: Long): Long {
        previewMs?.let { return it }
        if (!initialized) return lastReportedPositionMs
        if (!advancing) return anchorPositionMs.coerceAtLeast(0L)
        val elapsed = (now - anchorElapsedMs).coerceAtLeast(0L)
        val advanced = (elapsed.toDouble() * speed.toDouble()).toLong()
        return (anchorPositionMs + advanced).coerceAtLeast(0L)
    }

    companion object {
        /** Position mismatch beyond which the interpolated timeline re-anchors. */
        const val RESYNC_THRESHOLD_MS: Long = 200L
        const val MIN_SPEED: Float = 0.25f
        const val MAX_SPEED: Float = 4f
    }
}
