package com.example.embytv.core.network

/**
 * Protocol-level constants for the Emby API.
 *
 * [PLACEHOLDER_BASE_URL] only satisfies Retrofit's compile-time requirement for a base URL.
 * Requests sent to [PLACEHOLDER_HOST] are rewritten at runtime by [EmbyBaseUrlInterceptor]
 * using the server URL saved in `SessionStore`.
 */
object EmbyDefaults {
    const val PLACEHOLDER_BASE_URL = "http://emby.invalid/"
    const val PLACEHOLDER_HOST = "emby.invalid"

    const val CLIENT = "EmbyTV"
    const val DEVICE = "AndroidTV"
    const val VERSION = "0.1.0"

    const val AUTHORIZATION_HEADER = "Authorization"
    const val TOKEN_HEADER = "X-Emby-Token"
    const val LEGACY_AUTHORIZATION_HEADER = "X-Emby-Authorization"
}
