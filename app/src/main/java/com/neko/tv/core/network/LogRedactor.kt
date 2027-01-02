package com.neko.tv.core.network

import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Redaction helpers for logs. Passwords and tokens must never be logged verbatim.
 */
internal object LogRedactor {

    private val SENSITIVE_QUERY_NAMES = setOf(
        "api_key",
        "api-key",
        "apikey",
        "token",
        "access_token",
        "accesstoken",
        "refresh_token",
        "refreshtoken",
        "client_secret",
        "clientsecret",
        "device_code",
        "devicecode",
        "password",
        "pw",
        "x-emby-token",
        "x-api-key",
        "x-api-token",
    )

    private val AUTH_HEADER_REGEX = Regex(
        pattern = "(?i)\\b(X-Emby-Token|Authorization|X-Emby-Authorization|Proxy-Authorization|Api-Key|X-Api-Key|X-API-Token|X-API-Key)\\s*:\\s*[^\\r\\n]+",
    )
    private val JSON_SECRET_REGEX = Regex(
        pattern = "(?i)(\"(?:pw|password|token|access_token|accesstoken|refresh_token|refreshtoken|client_secret|clientsecret|device_code|devicecode|api_key|apikey)\"\\s*:\\s*\")[^\"]*(\")",
    )
    private val KEY_VALUE_SECRET_REGEX = Regex(
        pattern = "(?i)(\\b(?:token|access_token|accesstoken|refresh_token|refreshtoken|client_secret|clientsecret|device_code|devicecode|api_key|api-key|apikey|password|pw|x-emby-token|x-api-key|x-api-token)\\s*=\\s*)([\"']?)([^&\\s\"'<>]+)\\2",
    )
    private val URL_USER_INFO_REGEX = Regex(
        pattern = "(?i)([a-z][a-z0-9+.-]*://)[^/\\s@]+@",
    )

    /** Masks a secret while keeping a short, non-reversible prefix for correlation. */
    fun maskSecret(secret: String?): String = when {
        secret.isNullOrEmpty() -> "<empty>"
        secret.length <= 8 -> "****"
        else -> "${secret.take(4)}****"
    }

    /** Masks a device id for public export files while retaining a short correlation prefix/suffix. */
    fun maskDeviceId(deviceId: String): String {
        val trimmed = deviceId.trim()
        return when {
            trimmed.isEmpty() -> ""
            trimmed.length <= 8 -> "****"
            else -> "${trimmed.take(4)}…${trimmed.takeLast(4)}"
        }
    }

    /** Keeps only scheme and (non-default) port of a server URL; host/path stay private. */
    fun maskServerUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val parsed = trimmed.toHttpUrlOrNull() ?: return "<redacted>"
        val defaultPort = if (parsed.scheme == "https") 443 else 80
        val portSuffix = if (parsed.port != defaultPort) ":${parsed.port}" else ""
        return "${parsed.scheme}://<redacted-host>$portSuffix"
    }

    /**
     * Host-only form for third-party requests (for example TMDB / CDN images loaded through the
     * shared OkHttp client). Never exposes paths or query strings of external services.
     */
    fun externalUrl(url: HttpUrl): String {
        val defaultPort = if (url.scheme == "https") 443 else 80
        val portSuffix = if (url.port != defaultPort) ":${url.port}" else ""
        return "${url.scheme}://${url.host}$portSuffix"
    }

    /** Redacts credential-like query parameters from a URL before logging it. */
    fun redactUrl(url: HttpUrl): String {
        val sensitiveNames = url.queryParameterNames.filter { name ->
            name.lowercase(Locale.ROOT) in SENSITIVE_QUERY_NAMES
        }
        if (sensitiveNames.isEmpty()) return url.toString()

        val builder = url.newBuilder()
        sensitiveNames.forEach { name ->
            // setQueryParameter removes every existing value for the name before adding one.
            builder.setQueryParameter(name, "REDACTED")
        }
        return builder.build().toString()
    }

    /**
     * Defense-in-depth redaction for log lines before they enter the diagnostic buffer and again
     * before they are written to an exported file. Covers auth headers, Emby Authorization token
     * fields, query/form credentials, JSON password/token fields and URL user-info.
     */
    fun sanitizeText(text: String): String {
        var sanitized = AUTH_HEADER_REGEX.replace(text) { match ->
            "${match.groupValues[1]}: REDACTED"
        }
        sanitized = JSON_SECRET_REGEX.replace(sanitized) { match ->
            "${match.groupValues[1]}REDACTED${match.groupValues[2]}"
        }
        sanitized = KEY_VALUE_SECRET_REGEX.replace(sanitized) { match ->
            val quote = match.groupValues[2]
            "${match.groupValues[1]}$quote" + "REDACTED" + quote
        }
        sanitized = URL_USER_INFO_REGEX.replace(sanitized) { match ->
            "${match.groupValues[1]}REDACTED@"
        }
        return sanitized
    }
}
