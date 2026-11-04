package com.prady.proxmie.domain.services

import com.prady.proxmie.domain.inventory.LiveGuest

/** One web endpoint a credential-free probe actually answered. */
data class ServiceEndpoint(
    val host: String,
    val port: Int,
    val scheme: String,
    val verified: Boolean = true,
) {
    val uri: String
        get() {
            val address = if (host.contains(':')) "[$host]" else host
            return "$scheme://$address:$port"
        }
}

/** One guest service, with every address that answered on the same port/scheme. */
data class DiscoveredService(
    val guest: LiveGuest,
    val endpoints: List<ServiceEndpoint>,
    val label: String,
) {
    val endpoint: ServiceEndpoint get() = endpoints.first()
}

/**
 * Reads the addresses Proxmox reports for a guest. It is deliberately strict:
 * loopback, link-local, multicast, unspecified and IPv4-mapped addresses are
 * not dialled, a malformed row is skipped, and at most four addresses per guest
 * are kept — the same bounded shape Flutter's `guestAddresses` accepts.
 */
object GuestAddressParser {
    fun addresses(raw: Any?): List<String> {
        val rows = when (raw) {
            is Map<*, *> -> raw["result"]
            else -> raw
        } as? List<*> ?: return emptyList()
        if (rows.size > 128) return emptyList()
        val found = linkedSetOf<String>()
        fun add(value: Any?) {
            if (value !is String || value.length > 128 || '%' in value) return
            val address = value.substringBefore('/')
            val normalized = when {
                ':' in address -> ServiceAddress.normalizeIpv6(address)
                else -> normalizeIpv4(address)
            } ?: return
            if (usable(normalized)) found += normalized
        }
        for (row in rows) {
            val map = row as? Map<*, *> ?: continue
            if (map["name"] == "lo") continue
            add(map["inet"])
            add(map["inet6"])
            val addresses = map["ip-addresses"] as? List<*> ?: continue
            if (addresses.size > 128) continue
            for (entry in addresses) {
                val ip = entry as? Map<*, *> ?: continue
                add(ip["ip-address"])
            }
        }
        return found.sortedWith(
            compareBy<String> { ':' in it }.thenBy { it },
        ).take(4)
    }

    private fun normalizeIpv4(text: String): String? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        val numbers = parts.map { part ->
            if (part.isEmpty() || part.length > 3 || !part.all { it.isDigit() }) return null
            if (part.length > 1 && part.startsWith('0')) return null
            part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
        }
        return numbers.joinToString(".")
    }

    private fun usable(address: String): Boolean {
        if (':' in address) {
            val lower = address.lowercase()
            if (lower == "::" || lower == "::1") return false
            if (lower.startsWith("fe8") || lower.startsWith("fe9") ||
                lower.startsWith("fea") || lower.startsWith("feb")
            ) {
                return false
            }
            if (lower.startsWith("ff")) return false
            if (lower.startsWith("::ffff:")) return false
            return true
        }
        val first = address.substringBefore('.').toIntOrNull() ?: return false
        if (first == 0 || first == 127 || first >= 224) return false
        return !address.startsWith("169.254.")
    }
}
