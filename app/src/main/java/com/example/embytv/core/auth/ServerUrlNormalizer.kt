package com.example.embytv.core.auth

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Single entry point for normalizing user-entered Emby server addresses.
 *
 * - Trims whitespace and prepends `http://` when no scheme was typed.
 * - Allows only http/https, rejects credentials/query/fragment, and uses OkHttp's HttpUrl
 *   parser to lowercase scheme/host and drop default ports.
 * - Removes trailing slashes while preserving a server base path (`/emby`).
 */
object ServerUrlNormalizer {

    private val HAS_SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")

    fun normalize(rawInput: String): String {
        val trimmed = rawInput.trim()
        require(trimmed.isNotEmpty()) { "Server URL must not be blank" }

        val withScheme = if (HAS_SCHEME.containsMatchIn(trimmed)) trimmed else "http://$trimmed"
        val parsed = withScheme.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid server URL: $rawInput")

        require(parsed.scheme == "http" || parsed.scheme == "https") {
            "Only http and https server URLs are supported"
        }
        require(parsed.username.isEmpty() && parsed.password.isEmpty()) {
            "Server URL must not contain credentials"
        }
        require(parsed.encodedQuery == null && parsed.fragment == null) {
            "Server URL must not contain a query or fragment"
        }

        return parsed.toString().trimEnd('/')
    }

    fun normalizeOrNull(rawInput: String): String? = try {
        normalize(rawInput)
    } catch (_: IllegalArgumentException) {
        null
    }

    fun withDefaultPort(rawInput: String): String {
        val trimmed = rawInput.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        val schemeEnd = trimmed.indexOf("://")
        val prefix = if (schemeEnd >= 0) trimmed.substring(0, schemeEnd + 3) else ""
        val rest = if (schemeEnd >= 0) trimmed.substring(schemeEnd + 3) else trimmed
        val slashIndex = rest.indexOf('/')
        val authority = if (slashIndex >= 0) rest.substring(0, slashIndex) else rest
        val path = if (slashIndex >= 0) rest.substring(slashIndex) else ""

        val hostAndPort = if (authority.endsWith(":8096")) {
            authority
        } else {
            val portColon = authority.lastIndexOf(':')
            if (portColon > 0 && portColon > authority.lastIndexOf(']')) {
                authority.substring(0, portColon) + ":8096"
            } else {
                "$authority:8096"
            }
        }
        return prefix + hostAndPort + path
    }

    /** Builds an absolute endpoint URL under a normalized server URL, preserving base paths. */
    fun endpoint(serverUrl: String, relativePath: String): String {
        val base: HttpUrl = normalize(serverUrl).toHttpUrl()
        val builder = base.newBuilder()
        val cleanPath = relativePath.trim('/')
        if (cleanPath.isNotEmpty()) {
            builder.addPathSegments(cleanPath)
        }
        return builder.build().toString()
    }
}
