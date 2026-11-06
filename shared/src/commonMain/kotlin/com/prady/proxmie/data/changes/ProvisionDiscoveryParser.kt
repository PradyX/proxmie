package com.prady.proxmie.data.changes

import com.prady.proxmie.domain.changes.MediaVolume
import com.prady.proxmie.domain.changes.NodeLink
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem

/**
 * Whitelists the creation-wizard discovery responses, 1:1 with Flutter's
 * `ProvisioningParser`: unknown rows are skipped, invalid envelopes fail closed,
 * and nothing is silently defaulted.
 */
object ProvisionDiscoveryParser {
    val invalid = ConnectionFailure(
        ConnectionProblem.response,
        "The server returned incomplete creation information. Re-read the server " +
            "details before continuing.",
    )

    private val SEGMENT = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]*$")
    private val CONTROL = Regex("[\\x00-\\x1f\\x7f]")
    private val LINK_TYPES = setOf(
        "bridge", "vnet", "bond", "eth", "OVSBridge", "OVSIntPort", "OVSBond",
    )
    private val MEDIA_TYPES = setOf("vztmpl", "iso")

    private fun text(value: Any?, max: Int = 256): String? {
        if (value !is String || value.isEmpty() || value.length > max) return null
        if (CONTROL.containsMatchIn(value)) return null
        return value
    }

    private fun integer(value: Any?, positive: Boolean = false, max: Long = 9_007_199_254_740_991L): Long? {
        val parsed: Double? = when (value) {
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull()
            else -> null
        }
        val number: Double = parsed ?: return null
        val minimum = if (positive) 1.0 else 0.0
        if (!number.isFinite() || number < minimum || number > max.toDouble()) return null
        if (number != kotlin.math.floor(number)) return null
        return number.toLong()
    }

    /** `GET /cluster/nextid` returns a small string or number. */
    fun nextId(data: Any?): Long {
        val id = integer(data, positive = true, max = 999_999_999L)
        if (id == null || id < 100) throw invalid
        return id
    }

    /** `GET /nodes/{node}/network`. */
    fun networks(data: Any?, node: String): List<NodeLink> {
        if (data !is List<*>) throw invalid
        val links = mutableListOf<NodeLink>()
        val seen = mutableSetOf<String>()
        for (row in data) {
            if (row !is Map<*, *>) continue
            val iface = text(row["iface"]) ?: continue
            val type = text(row["type"]) ?: continue
            if (!SEGMENT.matches(iface) || type !in LINK_TYPES || !seen.add(iface)) continue
            val rawActive = row["active"]
            val active = rawActive == true ||
                (rawActive as? Number)?.toDouble() == 1.0
            if (type != "bridge" && type != "vnet") continue
            links += NodeLink(iface = iface, type = type, active = active)
        }
        links.sortBy { it.iface }
        return links
    }

    /** `GET /nodes/{node}/storage/{storage}/content?content=vztmpl|iso`. */
    fun media(
        data: Any?,
        node: String,
        storage: String,
        content: String,
    ): List<MediaVolume> {
        if (data !is List<*> || content !in MEDIA_TYPES) throw invalid
        val volumes = mutableListOf<MediaVolume>()
        val seen = mutableSetOf<String>()
        for (row in data) {
            if (row !is Map<*, *>) continue
            val volid = text(row["volid"], max = 1024) ?: continue
            if (!volid.startsWith("$storage:") ||
                volid.length == storage.length + 1 ||
                !seen.add(volid) ||
                (row["content"] != null && row["content"] != content)
            ) {
                continue
            }
            volumes += MediaVolume(
                volid = volid,
                node = node,
                storage = storage,
                content = content,
                size = integer(row["size"]),
                format = text(row["format"]),
            )
        }
        volumes.sortBy { it.label }
        return volumes
    }
}
