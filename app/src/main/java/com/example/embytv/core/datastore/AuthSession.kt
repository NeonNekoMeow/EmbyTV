package com.example.embytv.core.datastore

/**
 * Authenticated Emby session persisted on the device.
 *
 * Passwords are intentionally absent from this model and must never be persisted or logged.
 */
data class AuthSession(
    val serverUrl: String,
    val serverName: String,
    val serverId: String,
    val sessionId: String,
    val userId: String,
    val userName: String,
    val accessToken: String,
    val deviceId: String,
)
