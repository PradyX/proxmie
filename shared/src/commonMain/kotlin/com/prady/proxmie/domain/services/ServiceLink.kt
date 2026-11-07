package com.prady.proxmie.domain.services

import com.prady.proxmie.core.common.currentTimeMillis

/**
 * A user-configured link to one of their own services, 1:1 with Flutter's
 * `ServiceLink`.
 *
 * The URL is stored and opened exactly as typed: http is allowed because many
 * lab services run plain http on the LAN, and the port must already be part of
 * the URL. Nothing is scanned, guessed or rewritten when a link is opened.
 * The icon is optional catalog metadata; it is only claimed once its bytes are
 * in the local library.
 */
data class ServiceLink(
    val id: String,
    val label: String,
    val url: String,
    val icon: String? = null,
    val iconVariant: ServiceIconVariant = ServiceIconVariant.base,
) {
    fun toMap(): Map<String, String> = buildMap {
        put("id", id)
        put("label", label)
        put("url", url)
        if (icon != null) {
            put("icon", icon)
            if (iconVariant != ServiceIconVariant.base) {
                put("iconVariant", iconVariant.storageName)
            }
        }
    }

    /** The compact `host[:port][/path]` form shown in the manage list. */
    val addressLabel: String get() = ServiceAddress.display(url)

    companion object {
        private val CONTROL = Regex("[\\x00-\\x1f\\x7f]")
        private var sequence = 0

        /**
         * Validates exactly what the user typed. Returns null for a label that
         * is empty/over 60 characters or a URL that is not a dialable http(s)
         * address. The stored id is generated only for a valid link.
         */
        fun parse(
            label: String?,
            url: String?,
            icon: String? = null,
            iconVariant: ServiceIconVariant = ServiceIconVariant.base,
        ): ServiceLink? {
            if (label == null || url == null) return null
            val cleanLabel = label.replace(CONTROL, " ").trim()
            if (cleanLabel.isEmpty() || cleanLabel.length > 60) return null
            if (url.length > 500 || CONTROL.containsMatchIn(url) || ' ' in url) return null
            val parts = ServiceAddress.parse(url) ?: return null
            if (!ServiceAddress.dialableHost(parts.host)) return null
            val cleanIcon = icon?.takeIf(::validServiceIconSlug)
            return ServiceLink(
                id = newId(),
                label = cleanLabel,
                url = url,
                icon = cleanIcon,
                iconVariant = if (cleanIcon == null) {
                    ServiceIconVariant.base
                } else {
                    iconVariant
                },
            )
        }

        /** Validates a stored row, keeping its original id and position. */
        fun fromMap(value: Map<String, *>): ServiceLink? {
            val id = value["id"] as? String ?: return null
            if (id.isEmpty() || id.length > 40) return null
            val parsed = parse(
                label = value["label"] as? String,
                url = value["url"] as? String,
                icon = value["icon"] as? String,
                iconVariant = ServiceIconVariant.fromStorage(value["iconVariant"] as? String),
            ) ?: return null
            return ServiceLink(
                id = id,
                label = parsed.label,
                url = parsed.url,
                icon = parsed.icon,
                iconVariant = parsed.iconVariant,
            )
        }

        private fun newId(): String {
            val stamp = currentTimeMillis().toString(36)
            val ordinal = sequence++
            return "$stamp-$ordinal".take(40)
        }
    }
}

/**
 * Parsing and composing the three pieces the editor shows. Flutter's dialog
 * starts from the connection address and asks for the service's port; this
 * mirrors the same rules without a platform URI parser.
 */
object ServiceAddress {
    private val CONTROL = Regex("[\\x00-\\x1f\\x7f]")
    private val IPV6_GROUP = Regex("^[0-9A-Fa-f]{1,4}$")

    data class Parts(
        val scheme: String,
        val host: String,
        val port: Int?,
        /** Path, query and fragment exactly as typed; empty or starts with '/'. */
        val suffix: String,
    )

    val schemes = listOf("https", "http")

    /** Returns the parsed pieces only for a usable http(s) address. */
    fun parse(url: String): Parts? {
        val separator = url.indexOf("://")
        if (separator <= 0) return null
        val scheme = url.substring(0, separator).lowercase()
        if (scheme !in schemes) return null
        val rest = url.substring(separator + 3)
        if (rest.isEmpty() || ' ' in rest || CONTROL.containsMatchIn(rest)) return null
        val boundary = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (boundary < 0) rest else rest.substring(0, boundary)
        val suffix = if (boundary < 0) "" else rest.substring(boundary)
        if (authority.isEmpty()) return null
        val hostPort = authority.substringAfterLast('@')
        var host: String
        var portText: String? = null
        if (hostPort.startsWith("[")) {
            val close = hostPort.indexOf(']')
            if (close <= 1) return null
            host = hostPort.substring(1, close)
            val tail = hostPort.substring(close + 1)
            if (tail.isNotEmpty()) {
                if (!tail.startsWith(':')) return null
                portText = tail.substring(1)
            }
        } else {
            if (hostPort.count { it == ':' } > 1) return null
            val colon = hostPort.lastIndexOf(':')
            host = if (colon < 0) hostPort else hostPort.substring(0, colon)
            portText = if (colon < 0) null else hostPort.substring(colon + 1)
        }
        if (host.isEmpty()) return null
        val port = if (portText == null) {
            null
        } else {
            if (portText.isEmpty() || !portText.all { it.isDigit() }) return null
            portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        }
        if (host.contains(':') && normalizeIpv6(host) == null) return null
        return Parts(scheme, host, port, suffix)
    }

    /**
     * Flutter dials a dotted name/IPv4 or a valid IPv6 literal. A bare word
     * such as `localhost` or a typo is refused rather than handed to the OS.
     */
    fun dialableHost(host: String): Boolean =
        if (host.contains(':')) normalizeIpv6(host) != null else host.contains('.')

    /** `host[:port][/path]`, with IPv6 brackets restored. */
    fun display(url: String): String {
        val parts = parse(url) ?: return url
        val host = if (parts.host.contains(':')) "[${parts.host}]" else parts.host
        val port = parts.port?.let { ":$it" }.orEmpty()
        return "$host$port${parts.suffix}"
    }

    /** Splits a stored URL into editor fields; the host keeps no brackets. */
    fun fromUrl(url: String): Parts? = parse(url)

    /** The exact URL the editor would open, or null when a field is unusable. */
    fun compose(scheme: String, location: String, port: String): String? {
        if (scheme !in schemes) return null
        val cleanLocation = location.trim()
        if (cleanLocation.isEmpty() || ' ' in cleanLocation ||
            CONTROL.containsMatchIn(cleanLocation)
        ) {
            return null
        }
        val cleanPort = port.trim()
        if (cleanPort.isNotEmpty()) {
            val value = cleanPort.toIntOrNull()
            if (value == null || value !in 1..65535) return null
        }
        val slash = cleanLocation.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val authority = if (slash < 0) cleanLocation else cleanLocation.substring(0, slash)
        val suffix = if (slash < 0) "" else cleanLocation.substring(slash)
        if (authority.isEmpty()) return null
        val url = "$scheme://$authority${if (cleanPort.isEmpty()) "" else ":$cleanPort"}$suffix"
        val parsed = parse(url) ?: return null
        if (!dialableHost(parsed.host)) return null
        return url
    }

    /** First label of a named, dotted host, or null for an IP/bare host. */
    fun hostPrefix(location: String): String? {
        val authority = authorityOf(location)
        val dot = authority.indexOf('.')
        if (dot <= 0) return null
        val first = authority.substring(0, dot)
        if (first.all { it.isDigit() }) return null
        return first
    }

    /** Replaces the first host label, keeping the rest of the name and path. */
    fun withHostPrefix(location: String, prefix: String): String? {
        if (prefix.isEmpty()) return null
        val current = hostPrefix(location) ?: return null
        val authority = authorityOf(location)
        return "$prefix${authority.substring(current.length)}${location.substring(authority.length)}"
    }

    /** DNS-label form of a typed name; null when nothing usable is left. */
    fun hostLabelFromName(name: String): String? {
        val label = name.trim().lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
        return label.ifEmpty { null }
    }

    private fun authorityOf(location: String): String {
        val slash = location.indexOfFirst { it == '/' || it == '?' || it == '#' }
        return if (slash < 0) location else location.substring(0, slash)
    }

    /**
     * Full IPv6 syntax check and canonical compression. A zone id (`%eth0`)
     * is refused, matching Flutter's guest-address filter.
     */
    fun normalizeIpv6(text: String): String? {
        if (text.isEmpty() || '%' in text || text.count { it == ':' } < 2) return null
        val halves = text.split("::")
        if (halves.size > 2) return null
        val left = if (halves[0].isEmpty()) emptyList() else halves[0].split(':')
        val right = if (halves.size == 1 || halves[1].isEmpty()) emptyList() else halves[1].split(':')
        fun groups(values: List<String>): List<Int>? {
            val out = mutableListOf<Int>()
            for ((index, value) in values.withIndex()) {
                if (index == values.lastIndex && '.' in value) {
                    val octets = value.split('.')
                    if (octets.size != 4) return null
                    val numbers = octets.map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
                    out += (numbers[0] shl 8) or numbers[1]
                    out += (numbers[2] shl 8) or numbers[3]
                } else {
                    if (!IPV6_GROUP.matches(value)) return null
                    out += value.toInt(16)
                }
            }
            return out
        }
        val first = groups(left) ?: return null
        val last = groups(right) ?: return null
        val total = first.size + last.size
        if (halves.size == 2 && total < 8) {
            val middle = List(8 - first.size - last.size) { 0 }
            return compress(first + middle + last)
        }
        if (first.size + last.size != 8) return null
        return compress(first + last)
    }

    private fun compress(groups: List<Int>): String {
        var bestStart = -1
        var bestLength = 0
        var index = 0
        while (index < groups.size) {
            if (groups[index] != 0) {
                index++
                continue
            }
            var end = index
            while (end < groups.size && groups[end] == 0) end++
            if (end - index > bestLength) {
                bestStart = index
                bestLength = end - index
            }
            index = end
        }
        if (bestLength < 2) return groups.joinToString(":") { it.toString(16) }
        val left = groups.take(bestStart).joinToString(":") { it.toString(16) }
        val right = groups.drop(bestStart + bestLength).joinToString(":") { it.toString(16) }
        return "$left::$right"
    }
}
