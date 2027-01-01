package com.neko.tv.core.auth

/**
 * Pure Kotlin parser for the login "address + separate port" two-field form.
 *
 * Rules (mirroring the design spec):
 * - The address field may carry a scheme (`http://` / `https://`), a host, an optional port and
 *   an optional base path (for reverse proxies, e.g. `https://host:8920/emby`).
 * - On paste/blur events the caller asks [splitPortFromAddress]; typing character-by-character
 *   must not be interrupted, so this only matches complete numeric ports.
 * - The port field accepts digits only, max 5 characters, value 1..65535 after normalization.
 * - IPv6 is supported in bracket form only (`[::1]:8096`, `[::1]`, `[::1]:`); a raw `host:port`
 *   never misparses a bare IPv6 literal because that requires brackets.
 * - Final URL composition is delegated to [ServerUrlNormalizer.normalize], which lowercases the
 *   host, drops default ports and trims trailing slashes.
 */
object ServerAddressPortParser {

    const val DEFAULT_PORT: String = "8096"
    const val DEFAULT_HTTPS_PORT: String = "443"
    const val SCHEME_DEFAULT_HTTP_PORT: String = "80"
    const val MIN_PORT: Int = 1
    const val MAX_PORT: Int = 65_535
    const val MAX_PORT_LENGTH: Int = 5

    private val SCHEME_PREFIX = Regex("^(https?)://", RegexOption.IGNORE_CASE)
    private val HOST_PORT_PATH = Regex(
        "^(\\[[0-9a-fA-F:]+]|[^/\\s:]+)(?::(\\d{0,5}))?(/[^\\s]*)?$",
    )
    private val NON_DIGITS = Regex("\\D+")

    /** Address-field paste/blur result: the address without `:port`, and the split-out port. */
    data class SplitResult(val address: String, val port: String?)

    private data class ParsedAddress(
        val scheme: String,
        val host: String,
        val port: String?,
        val path: String,
    )

    private fun parse(rawWithoutScheme: String, scheme: String): ParsedAddress? {
        val match = HOST_PORT_PATH.matchEntire(rawWithoutScheme) ?: return null
        val host = match.groupValues[1]
        val port = match.groupValues[2].takeIf { it.isNotEmpty() }
        val path = match.groupValues[3]
        return ParsedAddress(scheme = scheme, host = host, port = port, path = path)
    }

    /**
     * Splits a trailing `:port` (before an optional base path) out of the address field.
     * Returns the original input unchanged when it does not carry a numeric port.
     */
    fun splitPortFromAddress(rawAddress: String): SplitResult {
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty()) return SplitResult(rawAddress, null)
        val schemeMatch = SCHEME_PREFIX.find(trimmed)
        val scheme = schemeMatch?.value.orEmpty()
        val rest = trimmed.substring(scheme.length)
        val parsed = parse(rest, scheme) ?: return SplitResult(rawAddress, null)
        val port = parsed.port ?: return SplitResult(rawAddress, null)
        return SplitResult(scheme + parsed.host + parsed.path, port)
    }

    /**
     * Paste-time variant of [splitPortFromAddress]: only splits when the pasted value carries a
     * scheme (typed `host:port` mid-edit is left alone until blur) and contains a numeric port.
     */
    fun splitPortFromPastedValue(rawAddress: String): SplitResult? {
        val trimmed = rawAddress.trim()
        val schemeMatch = SCHEME_PREFIX.find(trimmed) ?: return null
        val scheme = schemeMatch.value
        val parsed = parse(trimmed.substring(scheme.length), scheme) ?: return null
        val port = parsed.port ?: return null
        return SplitResult(scheme + parsed.host + parsed.path, port)
    }

    /** Filters the port field to digits and caps it at [MAX_PORT_LENGTH] characters. */
    fun sanitizePortInput(rawPort: String): String =
        rawPort.filter(Char::isDigit).take(MAX_PORT_LENGTH)

    /**
     * Default port used when neither the port field nor the address carries one: `https` URLs
     * (commonly reverse proxies on 443) default to 443, everything else to the Emby HTTP port
     * 8096.
     */
    fun defaultPortFor(address: String): String =
        if (schemeOf(address) == "https") DEFAULT_HTTPS_PORT else DEFAULT_PORT

    /**
     * Port to prefill when reconnecting a saved normalized server URL that has no explicit port.
     * `ServerUrlNormalizer` strips only scheme-default ports (http 80 / https 443), so the scheme
     * standard is the exact reverse mapping and keeps saved servers on their original port.
     */
    fun savedServerDefaultPortFor(address: String): String =
        if (schemeOf(address) == "https") DEFAULT_HTTPS_PORT else SCHEME_DEFAULT_HTTP_PORT

    private fun schemeOf(address: String): String {
        val schemeMatch = SCHEME_PREFIX.find(address.trim())
        return schemeMatch?.value?.lowercase()?.removeSuffix("://") ?: "http"
    }

    /**
     * Composes the final URL from both fields and validates the port. Returns [ComposeResult].
     * The port typed in the port field wins over any port still present in the address; when the
     * port field is empty the address-embedded port applies, otherwise the scheme default
     * (https 443 / others 8096). Base paths and IPv6 bracket hosts are preserved.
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

        val schemeMatch = SCHEME_PREFIX.find(trimmedAddress)
        if (trimmedAddress.contains("://") && schemeMatch == null) {
            return ComposeResult.MissingAddress
        }
        val scheme = schemeMatch?.value?.lowercase()?.removeSuffix("://") ?: "http"
        val withoutScheme = trimmedAddress.replaceFirst(SCHEME_PREFIX, "")
        val parsed = parse(withoutScheme, scheme) ?: return ComposeResult.MissingAddress
        if (parsed.host.isEmpty() || parsed.host.any { it.isWhitespace() }) {
            return ComposeResult.MissingAddress
        }

        val effectivePort = when {
            normalizedPortText.isNotEmpty() -> normalizedPortText.toInt()
            parsed.port != null -> parsed.port.toIntOrNull()
            else -> defaultPortFor(trimmedAddress).toIntOrNull()
        }
        if (effectivePort == null || effectivePort < MIN_PORT || effectivePort > MAX_PORT) {
            return ComposeResult.InvalidPort
        }

        val rawUrl = "$scheme://${parsed.host}:$effectivePort${parsed.path}"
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
