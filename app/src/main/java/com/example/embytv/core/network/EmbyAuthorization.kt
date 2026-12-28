package com.example.embytv.core.network

/**
 * Builds the Emby `Authorization` header value.
 *
 * Logged out:
 * `MediaBrowser Client="EmbyTV", Device="AndroidTV", DeviceId="<uuid>", Version="0.1.0"`
 *
 * Logged in: the same value with `, Token="<accessToken>"` appended.
 */
internal object EmbyAuthorization {

    fun header(deviceId: String, accessToken: String?): String = buildString {
        append("MediaBrowser Client=\"").append(EmbyDefaults.CLIENT.escapeQuoted())
        append("\", Device=\"").append(EmbyDefaults.DEVICE.escapeQuoted())
        append("\", DeviceId=\"").append(deviceId.escapeQuoted())
        append("\", Version=\"").append(EmbyDefaults.VERSION.escapeQuoted()).append('"')
        if (!accessToken.isNullOrBlank()) {
            append(", Token=\"").append(accessToken.escapeQuoted()).append('"')
        }
    }

    private fun String.escapeQuoted(): String = replace("\\", "\\\\").replace("\"", "\\\"")
}
