package com.prady.proxmie.domain.companion

/** A user-correctable hint. It does not establish network reachability or trust. */
enum class AddressKind {
    tailscale,
    local,
    other,
}

val AddressKind.label: String
    get() = when (this) {
        AddressKind.tailscale -> "Tailscale"
        AddressKind.local -> "Local network"
        AddressKind.other -> "Other / unsure"
    }

private val IPV4_REGEX = Regex("""^\d+(\.\d+){3}$""")
private val DNS_LABEL_REGEX = Regex("""^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?$""")
private const val TAILSCALE_V6_PREFIX = "fd7a:115c:a1e0:"

/**
 * Validated Proxmox server address. 1:1 with Flutter's `ServerAddress`:
 * same normalization (missing scheme defaults to https, single trailing
 * slash dropped, host lowercased) and same hint classification. Throws
 * [IllegalArgumentException] carrying the user-facing message (the role
 * `FormatException` plays on the Flutter side); callers surface `message`.
 */
class ServerAddress private constructor(
    val url: String,
    val hint: AddressKind,
) {
    /** Lowercased scheme of the normalized [url]. */
    val scheme: String get() = url.substringBefore("://")

    override fun equals(other: Any?): Boolean =
        other is ServerAddress && url == other.url && hint == other.hint

    override fun hashCode(): Int = 31 * url.hashCode() + hint.hashCode()

    override fun toString(): String = "ServerAddress($url)"

    companion object {
        fun parse(input: String): ServerAddress {
            val raw = input.trim()
            if (raw.isEmpty()) {
                throw IllegalArgumentException("Enter your server address to continue.")
            }
            val value = if ("://" in raw) raw else "https://$raw"
            val schemeEnd = value.indexOf("://")
            if (schemeEnd <= 0) {
                throw IllegalArgumentException("Use an http:// or https:// server address.")
            }
            val scheme = value.substring(0, schemeEnd).lowercase()
            if (scheme != "http" && scheme != "https") {
                throw IllegalArgumentException("Use an http:// or https:// server address.")
            }
            val afterScheme = value.substring(schemeEnd + 3)
            if (afterScheme.isEmpty()) {
                throw IllegalArgumentException("Use an http:// or https:// server address.")
            }
            val pathStart = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
            val authority = if (pathStart < 0) afterScheme else afterScheme.substring(0, pathStart)
            val remainder = if (pathStart < 0) "" else afterScheme.substring(pathStart)
            if (remainder.isNotEmpty() && remainder != "/") {
                throw IllegalArgumentException(
                    "Use the server address without a page path, query, or fragment.",
                )
            }
            if (authority.isEmpty()) {
                throw IllegalArgumentException("Enter a valid IP address or hostname.")
            }
            if ('@' in authority) {
                throw IllegalArgumentException("Keep usernames and passwords out of the URL.")
            }
            if (raw.any { it.isWhitespace() }) {
                throw IllegalArgumentException("Enter a valid IP address or hostname.")
            }

            val host: String
            val port: Int?
            if (authority.startsWith('[')) {
                val close = authority.indexOf(']')
                if (close <= 0) {
                    throw IllegalArgumentException("Use an http:// or https:// server address.")
                }
                host = authority.substring(0, close + 1)
                val tail = authority.substring(close + 1)
                port = when {
                    tail.isEmpty() -> null
                    tail.startsWith(':') -> parsePort(tail.substring(1))
                    else -> throw IllegalArgumentException("Use an http:// or https:// server address.")
                }
            } else {
                if ('[' in authority || ']' in authority) {
                    throw IllegalArgumentException("Use an http:// or https:// server address.")
                }
                val colon = authority.lastIndexOf(':')
                if (colon < 0) {
                    host = authority
                    port = null
                } else {
                    host = authority.substring(0, colon)
                    port = parsePort(authority.substring(colon + 1))
                }
                if (host.isEmpty() || ':' in host) {
                    throw IllegalArgumentException("Enter a valid IP address or hostname.")
                }
            }

            val hint = classify(host)
            val normalizedHost = host.lowercase()
            val url = buildString {
                append(scheme)
                append("://")
                append(normalizedHost)
                if (port != null) append(':').append(port)
            }
            return ServerAddress(url, hint)
        }

        private fun parsePort(text: String): Int {
            val port = text.toIntOrNull()
                ?: throw IllegalArgumentException("Use an http:// or https:// server address.")
            if (port < 1 || port > 65535) {
                throw IllegalArgumentException("Use a port between 1 and 65535.")
            }
            return port
        }

        private fun classify(host: String): AddressKind {
            if (':' in host) {
                val inner = host.lowercase().removeSurrounding("[", "]")
                return if (inner.startsWith(TAILSCALE_V6_PREFIX)) AddressKind.tailscale else AddressKind.other
            }
            if (IPV4_REGEX.matches(host)) {
                val octets = host.split('.').map {
                    it.toIntOrNull()
                        ?: throw IllegalArgumentException("Each part of an IPv4 address must be 0–255.")
                }
                if (octets.any { it > 255 }) {
                    throw IllegalArgumentException("Each part of an IPv4 address must be 0–255.")
                }
                return when {
                    octets[0] == 100 && octets[1] in 64..127 -> AddressKind.tailscale
                    octets[0] == 10 ||
                        (octets[0] == 172 && octets[1] in 16..31) ||
                        (octets[0] == 192 && octets[1] == 168) -> AddressKind.local
                    else -> AddressKind.other
                }
            }
            val dnsHost = host.lowercase().let { if (it.endsWith('.')) it.dropLast(1) else it }
            val labels = dnsHost.split('.')
            if (dnsHost.length > 253 ||
                labels.any { it.isEmpty() || it.length > 63 || !DNS_LABEL_REGEX.matches(it) }
            ) {
                throw IllegalArgumentException("Enter a valid IP address or hostname.")
            }
            return if (dnsHost.endsWith(".ts.net")) AddressKind.tailscale else AddressKind.other
        }
    }
}
