package com.example.embytv.core.auth

/**
 * Pure Kotlin parser for the login "address + separate port" two-field form.
 *
 * Rules (mirroring the design spec):
 * - The address field may carry a scheme (`http://` / `https://`), a host and an optional port.
 * - On paste/blur events the caller asks [splitPortFromAddress]; typing character-by-character
 *   must not be interrupted, so this only matches a complete `host:port` tail.
 * - The port field accepts digits only, max 5 characters, value 1..65535 after normalization.
 * - IPv6 is supported in bracket form only (`[::1]:8096`); a raw `host:port` never misparses a
 *   bare IPv6 literal because that requires brackets.
 * - Final URL composition is delegated to [ServerUrlNormalizer.normalize], which lowercases the
 *   host, drops default ports and trims trailing slashes.
 */
object ServerAddressPortParser {

    const val DEFAULT_PORT: String = "8096"
    const val MIN_PORT: Int = 1
    const val MAX_PORT: Int = 65_535
    const val MAX_PORT_LENGTH: Int = 5

    private val SCHEME_PREFIX = Regex("^(https?)://", RegexOption.IGNORE_CASE)
    private val HOST_WITH_PORT = Regex("^([^/\\s:]+):(\\d{1,5})$")
    private val IPV6_WITH_PORT = Regex("^\\[([0-9a-fA-F:]+)]:(\\d{1,5})$")
    private val BASE_PATH = Regex("^([^/\\s]+)(/.*)?$")
    private val NON_DIGITS = Regex("\\D+")

    /** Address-field paste/blur result: the address without `:port`, and the split-out port. */
    data class SplitResult(val address: String, val port: String?)

    /**
     * Splits a trailing `:port` out of the address field. Returns the original input unchanged
     * when it does not end with a numeric port, so regular typing never jumps.
     */
    fun splitPortFromAddress(rawAddress: String): SplitResult {
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty()) return SplitResult(rawAddress, null)

        val schemeMatch = SCHEME_PREFIX.find(trimmed)
        val scheme = schemeMatch?.value.orEmpty()
        val rest = trimmed.substring(scheme.length)

        // IPv6 bracket form first so the colons inside brackets are not treated as a port.
        val ipv6 = IPV6_WITH_PORT.matchEntire(rest)
        if (ipv6 != null) {
            val (host, port) = ipv6.destructured
            return SplitResult(scheme + "[${host}]", port)
        }
        val hostPort = HOST_WITH_PORT.matchEntire(rest)
        if (hostPort != null) {
            val (host, port) = hostPort.destructured
            return SplitResult(scheme + host, port)
        }
        return SplitResult(rawAddress, null)
    }

    /**
     * Paste-time variant of [splitPortFromAddress]: only splits when the pasted value carries a
     * scheme (typed `host:port` mid-edit is left alone until blur) and ends with a numeric port.
     */
    fun splitPortFromPastedValue(rawAddress: String): SplitResult? {
        val hasScheme = SCHEME_PREFIX.containsMatchIn(rawAddress.trim())
        if (!hasScheme) return null
        val split = splitPortFromAddress(rawAddress)
        if (split.port == null) return null
        return split
    }

    /** Filters the port field to digits and caps it at [MAX_PORT_LENGTH] characters. */
    fun sanitizePortInput(rawPort: String): String =
        rawPort.filter(Char::isDigit).take(MAX_PORT_LENGTH)

    /**
     * Composes the final URL from both fields and validates the port. Returns [ComposeResult].
     * The port typed in the port field wins over any port still present in the address; when the
     * port field is empty the address-embedded port applies, otherwise the 8096 default.
     */
    fun compose(address: String, port: String): ComposeResult {
        val trimmedAddress = address.trim()
        if (trimmedAddress.isEmpty()) return ComposeResult.MissingAddress

        val normalizedPortText = sanitizePortInput(port)
        if (normalizedPortText.isNotEmpty()) {
            val typedPort = normalizedPortText.toIntOrNull()
            if (typedPort == null || typedPort < MIN_PORT || typedPort > MAX_PORT) {
                return ComposeResult.InvalidPort
            }
        }

        // Strip any scheme, then prefer the port-field value over an address-embedded port.
        val schemeMatch = SCHEME_PREFIX.find(trimmedAddress)
        val scheme = schemeMatch?.value?.lowercase()?.removeSuffix("://") ?: "http"
        val withoutScheme = trimmedAddress.replaceFirst(SCHEME_PREFIX, "")
        val ipv6 = IPV6_WITH_PORT.matchEntire(withoutScheme)
        val hostPort = HOST_WITH_PORT.matchEntire(withoutScheme)
        val hostOnly = when {
            ipv6 != null -> "[${ipv6.groupValues[1]}]"
            hostPort != null -> hostPort.groupValues[1]
            else -> {
                // Keep a base path if present (e.g. nas.example.com:8920/emby has none here).
                BASE_PATH.matchEntire(withoutScheme)?.groupValues?.get(1) ?: withoutScheme
            }
        }
        if (hostOnly.isEmpty() || hostOnly.any { it.isWhitespace() }) {
            return ComposeResult.MissingAddress
        }

        // An empty port field falls back to the address-embedded port, then to the 8096 default.
        val effectivePort = when {
            normalizedPortText.isNotEmpty() -> normalizedPortText.toInt()
            hostPort != null -> hostPort.groupValues[2].toIntOrNull()
            else -> DEFAULT_PORT.toIntOrNull()
        }
        if (effectivePort == null || effectivePort < MIN_PORT || effectivePort > MAX_PORT) {
            return ComposeResult.InvalidPort
        }

        val rawUrl = "$scheme://$hostOnly:$effectivePort"
        val normalized = ServerUrlNormalizer.normalizeOrNull(rawUrl)
            ?: return ComposeResult.MissingAddress
        return ComposeResult.Valid(normalized)
    }

    /** Outcome of [compose]; errors never trigger a network request. */
    sealed interface ComposeResult {
        data class Valid(val normalizedUrl: String) : ComposeResult
        data object MissingAddress : ComposeResult
        data object InvalidPort : ComposeResult
    }
}
