package com.prady.proxmie.data.monitoring

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.monitoring.NodeStatusDetail
import com.prady.proxmie.domain.monitoring.StorageContent
import com.prady.proxmie.domain.monitoring.StorageVolume
import com.prady.proxmie.domain.storage.StorageTarget
import kotlin.math.floor

/**
 * Parses `/nodes/{node}/status` and `/nodes/{node}/storage/{storage}/content`.
 * Same rules as `ResourceParser`: a value that cannot be true is dropped and
 * counted, never rounded into something the user would act on.
 */
class NodeStatusParser {
    private var invalid = 0

    private fun text(value: Any?): String? {
        if (value !is String || value.isEmpty() || value.length > 256) return null
        if (CONTROL.containsMatchIn(value)) return null
        return value
    }

    private fun number(value: Any?): Double? = when (value) {
        null, is Boolean -> null
        is Number -> value.toDouble()
        is String -> value.toDoubleOrNull()
        else -> value.toString().toDoubleOrNull()
    }

    private fun integer(value: Any?, positive: Boolean = false): Long? {
        if (value == null) return null
        val parsed = number(value)
        if (positive && parsed == 0.0) return null
        if (parsed == null ||
            !parsed.isFinite() ||
            parsed < (if (positive) 1.0 else 0.0) ||
            parsed > MAX_SAFE_INTEGER ||
            parsed != floor(parsed)
        ) {
            invalid++
            return null
        }
        return parsed.toLong()
    }

    /** Proxmox writes flags as booleans or 0/1; anything else stays unknown. */
    private fun boolean(value: Any?): Boolean? = when (value) {
        null -> null
        is Boolean -> value
        is Number -> when {
            value.toDouble() == 1.0 -> true
            value.toDouble() == 0.0 -> false
            else -> {
                invalid++
                null
            }
        }
        else -> {
            invalid++
            null
        }
    }

    private fun fraction(value: Any?): Double? {
        if (value == null) return null
        val parsed = number(value)
        if (parsed == null || !parsed.isFinite() || parsed < 0.0 || parsed > 1.0) {
            invalid++
            return null
        }
        return parsed
    }

    /**
     * Proxmox reports node usage as `{ used, total, free }` — unlike a cluster
     * resource row, which uses `mem`/`maxmem` and `disk`/`maxdisk`.
     */
    private fun memory(value: Any?, key: String = "used"): Pair<Long?, Long?> {
        val map = value as? Map<*, *> ?: return null to null
        return integer(map[key]) to integer(map["total"], positive = true)
    }

    fun nodeStatus(value: Any?, node: String): NodeStatusDetail {
        val map = value as? Map<*, *> ?: throw ConnectionFailure(
            ConnectionProblem.response,
            "The server did not return valid node information. Check the server and reverse proxy.",
        )
        invalid = 0
        val (memUsed, memTotal) = memory(map["memory"])
        val (swapUsed, swapTotal) = memory(map["swap"])
        val (rootUsed, rootTotal) = memory(map["rootfs"])
        val loadAverage = (map["loadavg"] as? List<*>)
            ?.mapNotNull { item ->
                val parsed = number(item)
                if (parsed == null || !parsed.isFinite() || parsed < 0.0) {
                    invalid++
                    null
                } else {
                    parsed
                }
            }
            .orEmpty()
        return NodeStatusDetail(
            node = node,
            uptimeSeconds = integer(map["uptime"]),
            cpu = fraction(map["cpu"]),
            cpus = integer(map["cpuinfo"].let { (it as? Map<*, *>)?.get("cpus") }, positive = true),
            memoryUsed = memUsed,
            memoryTotal = memTotal,
            swapUsed = swapUsed,
            swapTotal = swapTotal,
            rootUsed = rootUsed,
            rootTotal = rootTotal,
            loadAverage = loadAverage,
            kernelVersion = text((map["kversion"] as? String) ?: map["current-kernel"].let {
                (it as? Map<*, *>)?.get("version")
            }),
            pveVersion = text(map["pveversion"]),
            skippedFields = invalid,
        )
    }

    fun storageContent(value: Any?, node: String, storage: String): StorageContent {
        if (!StorageTarget.validSegment(node) || !StorageTarget.validSegment(storage)) {
            throw ConnectionFailure(
                ConnectionProblem.address,
                "Select a valid node and storage.",
            )
        }
        val rows = value as? List<*> ?: throw ConnectionFailure(
            ConnectionProblem.response,
            "The server did not return valid storage content. Check the server and reverse proxy.",
        )
        invalid = 0
        var skipped = 0
        val volumes = mutableListOf<StorageVolume>()
        val seen = mutableSetOf<String>()
        for (row in rows) {
            val map = row as? Map<*, *>
            val volid = text(map?.get("volid"))
            if (map == null || volid == null || volid.length > 1024 || !seen.add(volid)) {
                skipped++
                continue
            }
            volumes.add(
                StorageVolume(
                    volumeId = volid,
                    node = node,
                    storage = storage,
                    guestId = integer(map["vmid"], positive = true),
                    size = integer(map["size"]),
                    format = text(map["format"]),
                    content = text(map["content"]),
                    createdAt = integer(map["ctime"]),
                    approximateSize = integer(map["approximate-size"]),
                    protected = boolean(map["protected"]),
                ),
            )
        }
        return StorageContent(
            node = node,
            storage = storage,
            volumes = volumes.sortedBy { it.volumeId },
            skippedRows = skipped + invalid,
        )
    }

    companion object {
        private const val MAX_SAFE_INTEGER = 9007199254740991.0
        private val CONTROL = Regex("""[\x00-\x1f\x7f]""")
    }
}