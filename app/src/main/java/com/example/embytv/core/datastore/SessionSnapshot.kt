package com.example.embytv.core.datastore

/**
 * Consistent in-memory view of the persisted session for synchronous readers such as
 * OkHttp interceptors. [deviceId] exists even while logged out; [session] is non-null only
 * after a complete login has been persisted.
 */
data class SessionSnapshot(
    val session: AuthSession? = null,
    val deviceId: String? = null,
) {
    val serverUrl: String? get() = session?.serverUrl
    val userId: String? get() = session?.userId
    val accessToken: String? get() = session?.accessToken
}
