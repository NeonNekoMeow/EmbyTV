package com.neko.tv.core.trakt

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Shared JVM fake for Trakt scrobbler/settings tests; records calls without any network. */
class FakeTraktDataSource(
    var credentials: TraktClientCredentials = TraktClientCredentials("cid", "secret"),
    var connected: Boolean = true,
    var deviceCodeResult: TraktDeviceCodeResult = TraktDeviceCodeResult.NotConfigured,
    initialScrobbleEnabled: Boolean = true,
) : TraktDataSource {
    val pollResults = ArrayDeque<TraktTokenPollResult>()
    val deviceCodeRequests = mutableListOf<Unit>()
    val pollRequests = mutableListOf<String>()
    val scrobbles = mutableListOf<Triple<TraktScrobbleAction, TraktMedia, Double>>()
    var scrobbleResult: TraktScrobbleResult = TraktScrobbleResult.SUCCESS
    var scrobbleDelayMs: Long = 0L
    var scrobbleError: Throwable? = null
    var disconnectCalls = 0
    var lastDisconnectRevoke: Boolean? = null
    val enabledState = MutableStateFlow(initialScrobbleEnabled)

    override fun credentials(): TraktClientCredentials = credentials

    override suspend fun storedSession(): TraktStoredSession? = null

    override suspend fun isConnected(): Boolean = connected

    override suspend fun requestDeviceCode(): TraktDeviceCodeResult {
        deviceCodeRequests += Unit
        return deviceCodeResult
    }

    override suspend fun pollDeviceToken(deviceCode: String): TraktTokenPollResult {
        pollRequests += deviceCode
        return pollResults.removeFirstOrNull() ?: TraktTokenPollResult.Pending
    }

    override suspend fun refreshAccessToken(force: Boolean): TraktTokenResult =
        if (connected) TraktTokenResult.Success("token") else TraktTokenResult.NotConnected

    override suspend fun disconnect(revoke: Boolean) {
        disconnectCalls += 1
        lastDisconnectRevoke = revoke
        connected = false
    }

    override suspend fun scrobble(
        action: TraktScrobbleAction,
        media: TraktMedia,
        progress: Double,
    ): TraktScrobbleResult {
        if (scrobbleDelayMs > 0L) delay(scrobbleDelayMs)
        scrobbleError?.let { throw it }
        scrobbles += Triple(action, media, progress)
        return scrobbleResult
    }

    override val scrobbleEnabled: Flow<Boolean> = enabledState

    override suspend fun setScrobbleEnabled(enabled: Boolean) {
        enabledState.value = enabled
    }
}
