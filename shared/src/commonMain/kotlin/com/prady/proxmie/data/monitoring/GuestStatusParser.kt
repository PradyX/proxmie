package com.prady.proxmie.data.monitoring

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.inventory.GuestLiveStatus
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.math.floor
import kotlin.time.Instant

/**
 * Parses `nodes/{node}/{qemu|lxc}/{vmid}/status/current`. Same honesty rules as
 * the inventory parser: a stopped or paused guest reports no CPU, memory,
 * uptime or I/O, and a value that cannot be true stays `null` instead of a
 * zero the detail page would present as a real reading.
 */
class GuestStatusParser {

    fun status(value: Any?, target: GuestTarget, readAt: Instant): GuestLiveStatus {
        val map = value as? Map<*, *> ?: throw ConnectionFailure(
            ConnectionProblem.response,
            "The server did not return this guest's current status. Check the server and reverse proxy.",
        )
        val running = map["status"] == "running"
        return GuestLiveStatus(
            target = target,
            status = when (map["status"]) {
                "running" -> GuestStatus.running
                "stopped" -> GuestStatus.stopped
                else -> GuestStatus.unknown
            },
            metrics = ResourceMetrics(
                cpu = if (running) fraction(map["cpu"]) else null,
                cpus = integer(map["cpus"], positive = true),
                memory = if (running) integer(map["mem"]) else null,
                maxMemory = integer(map["maxmem"], positive = true),
                disk = if (running) integer(map["disk"]) else null,
                maxDisk = integer(map["maxdisk"], positive = true),
                uptime = if (running) integer(map["uptime"]) else null,
                netIn = if (running) integer(map["netin"]) else null,
                netOut = if (running) integer(map["netout"]) else null,
                diskRead = if (running) integer(map["diskread"]) else null,
                diskWrite = if (running) integer(map["diskwrite"]) else null,
            ),
            lock = text(map["lock"]),
            readAt = readAt,
        )
    }

    private fun text(value: Any?): String? {
        if (value !is String || value.isEmpty() || value.length > 256) return null
        if (CONTROL.containsMatchIn(value)) return null
        return value
    }

    private fun number(value: Any?): Double? = when (value) {
        null, is Boolean -> null
        is Number -> value.toDouble()
        is String -> value.toDoubleOrNull()
        else -> null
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
            return null
        }
        return parsed.toLong()
    }

    private fun fraction(value: Any?): Double? {
        val parsed = number(value) ?: return null
        if (!parsed.isFinite() || parsed < 0.0 || parsed > 1.0) return null
        return parsed
    }

    private companion object {
        private const val MAX_SAFE_INTEGER = 9007199254740991.0
        private val CONTROL = Regex("""[\x00-\x1f\x7f]""")
    }
}
