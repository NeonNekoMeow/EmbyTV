package com.neko.tv.core.trakt

/**
 * Pure per-session state machine that turns playback signals into deduplicated Trakt
 * start/pause/stop events.
 *
 * - A fresh item begins with [begin]; the Trakt target may arrive later via [updateMedia]
 *   (item metadata is loaded asynchronously during playback).
 * - [onPlaying] emits START on first play and again only after an explicit pause.
 * - [onPaused] emits PAUSE only from the playing state (engine switches / reloads never pause).
 * - [onStopped] emits STOP at most once per session and only after a START was sent.
 * - A duration of 0 (unknown) yields no event so a bogus 0%/100% progress is never posted.
 */
class TraktScrobbleSession {
    private enum class Phase {
        IDLE,
        PLAYING,
        PAUSED,
        STOPPED,
    }

    private var media: TraktMedia? = null
    private var phase: Phase = Phase.IDLE
    private var started: Boolean = false
    private var finished: Boolean = false

    val hasMedia: Boolean get() = media != null
    val isFinished: Boolean get() = finished

    fun begin(media: TraktMedia?) {
        this.media = media
        phase = Phase.IDLE
        started = false
        finished = false
    }

    fun updateMedia(media: TraktMedia?) {
        this.media = media
    }

    fun onPlaying(positionMs: Long, durationMs: Long): TraktScrobbleEvent? {
        if (finished || phase == Phase.PLAYING) return null
        val target = media ?: return null
        val progress = traktScrobbleProgress(positionMs, durationMs) ?: return null
        phase = Phase.PLAYING
        started = true
        return TraktScrobbleEvent(
            action = TraktScrobbleAction.START,
            media = target,
            progress = progress,
        )
    }

    fun onPaused(positionMs: Long, durationMs: Long): TraktScrobbleEvent? {
        if (phase != Phase.PLAYING) return null
        val target = media ?: return null
        val progress = traktScrobbleProgress(positionMs, durationMs) ?: return null
        phase = Phase.PAUSED
        return TraktScrobbleEvent(
            action = TraktScrobbleAction.PAUSE,
            media = target,
            progress = progress,
        )
    }

    fun onStopped(positionMs: Long, durationMs: Long, ended: Boolean = false): TraktScrobbleEvent? {
        if (finished || !started) return null
        val target = media ?: return null
        val progress = if (ended) {
            100.0
        } else {
            traktScrobbleProgress(positionMs, durationMs) ?: return null
        }
        finished = true
        phase = Phase.STOPPED
        return TraktScrobbleEvent(
            action = TraktScrobbleAction.STOP,
            media = target,
            progress = progress,
        )
    }

    fun reset() {
        begin(null)
    }
}
