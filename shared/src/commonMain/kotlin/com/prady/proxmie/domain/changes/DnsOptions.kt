package com.prady.proxmie.domain.changes

/**
 * The two DNS keys Proxmox stores on a guest: `nameserver` (an LXC's resolver
 * list, and a VM's cloud-init resolver list) and `searchdomain`.
 *
 * Both are written as a single string. Proxmox separates resolvers with spaces,
 * so the editor normalises whatever the user typed into that shape and the
 * parser validates the same text before it leaves the device.
 */
object DnsOptions {
    /** Proxmox accepts a short list; more than this is a typo, not a config. */
    const val maxServers = 8

    private val CONTROL = Regex("""[\x00-\x1f\x7f]""")
    private val LABEL = Regex("""^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$""")
    private val HEX_GROUP = Regex("""^[0-9A-Fa-f]{1,4}$""")
    private val SEPARATORS = Regex("""[\s,]+""")

    /** True when [value] is a single IPv4 or IPv6 address. */
    fun validAddress(value: String): Boolean = isAddress(value.trim())

    /**
     * The `nameserver` string for the fields the editor shows, in the order the
     * user sees them. Blank fields drop out; anything the guest already holds
     * beyond the fields shown is passed last so it is never silently lost.
     */
    fun compose(vararg values: String): String =
        values.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

    /** True when [value] is 1…8 IPv4 or IPv6 addresses. */
    fun validServers(value: String): Boolean {
        if (CONTROL.containsMatchIn(value)) return false
        val parts = split(value)
        return parts.isNotEmpty() && parts.size <= maxServers && parts.all(::isAddress)
    }

    /** The list as Proxmox stores it: one space between addresses. */
    fun normaliseServers(value: String): String = split(value).joinToString(" ")

    /** True when [value] is a single DNS domain (`lan`, `corp.example.com`). */
    fun validSearchDomain(value: String): Boolean {
        val text = normaliseSearchDomain(value)
        if (text.isEmpty() || text.length > 253) return false
        if (CONTROL.containsMatchIn(text)) return false
        return text.split('.').all { LABEL.matches(it) }
    }

    /** The domain without surrounding space or a trailing root dot. */
    fun normaliseSearchDomain(value: String): String = value.trim().removeSuffix(".")

    private fun split(value: String): List<String> =
        value.split(SEPARATORS).filter { it.isNotBlank() }

    private fun isAddress(raw: String): Boolean =
        ipv4(raw) || ipv6(raw)

    private fun ipv4(raw: String): Boolean {
        val parts = raw.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 &&
                part.all { it.isDigit() } &&
                (part == "0" || !part.startsWith("0")) &&
                part.toInt() <= 255
        }
    }

    private fun ipv6(raw: String): Boolean {
        if (raw.length > 45 || raw.count { it == ':' } < 2) return false
        if (raw.startsWith('[') || raw.endsWith(']')) return false
        val compressed = raw.contains("::")
        if (compressed && raw.indexOf("::") != raw.lastIndexOf("::")) return false
        val halves = raw.split("::")
        if (halves.size > 2) return false
        val head = halves[0].split(':').filter { it.isNotEmpty() }
        val tail = if (halves.size == 2) halves[1].split(':').filter { it.isNotEmpty() } else emptyList()
        if (head.size + tail.size > 8) return false
        if (!compressed && head.size != 8) return false
        return (head + tail).all { HEX_GROUP.matches(it) }
    }
}
