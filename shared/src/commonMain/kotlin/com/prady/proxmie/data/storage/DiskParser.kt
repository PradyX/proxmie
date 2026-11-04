package com.prady.proxmie.data.storage

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.storage.NodeDisk
import com.prady.proxmie.domain.storage.SmartAttribute
import com.prady.proxmie.domain.storage.SmartHealth
import com.prady.proxmie.domain.storage.SmartReport
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.time.Instant

/**
 * Reads `/nodes/{node}/disks/list` and `/nodes/{node}/disks/smart`. Everything
 * is whitelisted: a device path, a health word from a closed vocabulary and
 * bounded attribute rows. Unreadable rows are skipped, never invented.
 */
class DiskParser {
    private fun text(value: Any?, maximum: Int = 128): String? {
        if (value !is String) return null
        val trimmed = value.trim()
        if (trimmed.isEmpty() || trimmed.length > maximum || CONTROL.containsMatchIn(trimmed)) {
            return null
        }
        return trimmed
    }

    private fun number(value: Any?, minimum: Long = 0): Long? {
        val parsed = when (value) {
            is Number -> value.toDouble()
            is String -> value.toDoubleOrNull()
            else -> null
        } ?: return null
        if (!parsed.isFinite() || parsed < minimum || parsed > MAX_SAFE_INTEGER) return null
        val rounded = parsed.roundToLong()
        return if (rounded < minimum) null else rounded
    }

    /** A disk list read; a non-list answer is a failure, not an empty node. */
    fun disks(value: Any?): List<NodeDisk> {
        if (value !is List<*> || value.size > 512) throw invalid()
        val seen = mutableSetOf<String>()
        val parsed = mutableListOf<NodeDisk>()
        for (row in value) {
            val map = row as? Map<*, *> ?: continue
            val device = text(map["devpath"]) ?: continue
            if (!DEVICE.matches(device) || !seen.add(device)) continue
            parsed.add(
                NodeDisk(
                    device = device,
                    vendor = text(map["vendor"]),
                    model = text(map["model"]),
                    serial = text(map["serial"], maximum = 64),
                    size = number(map["size"], minimum = 1),
                    type = text(map["type"], maximum = 32),
                    used = text(map["used"], maximum = 64),
                    health = text(map["health"], maximum = 32),
                ),
            )
        }
        return parsed.sortedBy { it.device }
    }

    /**
     * One SMART report. An answer with neither a health word nor one readable
     * attribute is not a report; an unfamiliar health word is kept as unknown,
     * never translated into a pass.
     */
    fun smart(value: Any?, device: String, checkedAt: Instant): SmartReport {
        if (value !is Map<*, *>) throw invalid()
        if (!DEVICE.matches(device)) {
            throw ConnectionFailure(
                ConnectionProblem.address,
                "Enter a device path such as /dev/sda. Proxmox reads SMART from one device at a time.",
            )
        }
        val attributes = mutableListOf<SmartAttribute>()
        val rows = value["attributes"]
        if (rows is List<*>) {
            for (row in rows.take(64)) {
                val map = row as? Map<*, *> ?: continue
                val name = text(map["name"]) ?: continue
                attributes.add(
                    SmartAttribute(
                        id = (number(map["id"]) ?: 0).toInt(),
                        name = name,
                        value = number(map["value"])?.toInt(),
                        worst = number(map["worst"])?.toInt(),
                        threshold = number(map["threshold"])?.toInt(),
                        raw = text(map["raw"], maximum = 64),
                        flags = text(map["flags"], maximum = 16),
                    ),
                )
            }
        }
        val healthWord = text(value["health"], maximum = 32)
        val health = when (healthWord?.uppercase()) {
            "PASSED", "OK" -> SmartHealth.passed
            "FAILED", "FAIL", "BAD" -> SmartHealth.failing
            else -> SmartHealth.unknown
        }
        if (healthWord == null && attributes.isEmpty()) throw invalid()
        return SmartReport(
            device = device,
            checkedAt = checkedAt,
            health = health,
            type = text(value["type"], maximum = 32),
            attributes = attributes,
        )
    }

    private fun invalid() = ConnectionFailure(
        ConnectionProblem.response,
        "The node's disk information is incomplete. These disks stay unknown rather than being shown as absent.",
    )

    companion object {
        val DEVICE = Regex("""^/dev/[A-Za-z0-9][A-Za-z0-9._/-]{0,119}$""")
        private val CONTROL = Regex("""[\x00-\x1f\x7f]""")
        private const val MAX_SAFE_INTEGER = 9007199254740991.0
    }
}
