package com.example.embytv.core.network

import java.util.Locale
import okhttp3.HttpUrl

/**
 * Redaction helpers for logs. Passwords and tokens must never be logged verbatim.
 */
internal object LogRedactor {

    private val SENSITIVE_QUERY_NAMES = setOf(
        "api_key",
        "apikey",
        "token",
        "access_token",
        "password",
        "pw",
    )

    /** Masks a secret while keeping a short, non-reversible prefix for correlation. */
    fun maskSecret(secret: String?): String = when {
        secret.isNullOrEmpty() -> "<empty>"
        secret.length <= 8 -> "****"
        else -> "${secret.take(4)}****"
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
}
