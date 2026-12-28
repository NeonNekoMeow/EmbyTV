package com.example.embytv.core.network

/**
 * OkHttp timeout configuration. Defaults follow the project rule: connect 10s, read 20s.
 *
 * Kept as a Hilt-provided value object so a future settings screen can supply different values
 * in the DI graph without touching interceptor or client construction code.
 */
data class NetworkTimeouts(
    val connectSeconds: Long = DEFAULT_CONNECT_SECONDS,
    val readSeconds: Long = DEFAULT_READ_SECONDS,
    val writeSeconds: Long = DEFAULT_WRITE_SECONDS,
) {
    init {
        require(connectSeconds > 0L) { "connectSeconds must be > 0" }
        require(readSeconds > 0L) { "readSeconds must be > 0" }
        require(writeSeconds > 0L) { "writeSeconds must be > 0" }
    }

    companion object {
        const val DEFAULT_CONNECT_SECONDS: Long = 10L
        const val DEFAULT_READ_SECONDS: Long = 20L
        const val DEFAULT_WRITE_SECONDS: Long = 20L
    }
}
