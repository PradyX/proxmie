package com.prady.proxmie.data.monitoring

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.monitoring.RrdHistory
import com.prady.proxmie.domain.monitoring.RrdMetric
import com.prady.proxmie.domain.monitoring.RrdPoint
import com.prady.proxmie.domain.monitoring.RrdSeries
import com.prady.proxmie.domain.monitoring.RrdTimeframe
import kotlin.time.Instant

/**
 * Parses `/nodes/{node}/rrddata` and the guest variants. Proxmox reports
 * percentages as fractions and I/O as bytes per second; both keep their units
 * here. A field that cannot be true is dropped to `null` (a gap), never
 * rounded to a number the chart would present as fact.
 */
class RrdParser {

    fun history(
        value: Any?,
        node: String,
        guestId: Long?,
        timeframe: RrdTimeframe,
        readAt: Instant,
    ): RrdHistory {
        val rows = value as? List<*> ?: throw ConnectionFailure(
            ConnectionProblem.response,
            "The server did not return usable history for this " +
                (if (guestId == null) "node." else "guest."),
        )
        var skipped = 0
        val samples = mutableListOf<Pair<Instant, Map<RrdMetric, Double?>>>()
        rows.forEach { row ->
            val map = row as? Map<*, *>
            val seconds = number(map?.get("time"))
            if (map == null || seconds == null || !seconds.isFinite() || seconds <= 0.0) {
                skipped++
                return@forEach
            }
            val values = linkedMapOf<RrdMetric, Double?>(
                RrdMetric.cpu to fraction(map["cpu"]),
                RrdMetric.memory to memoryFraction(map),
                RrdMetric.netIn to rate(map["netin"]),
                RrdMetric.netOut to rate(map["netout"]),
                RrdMetric.diskRead to rate(map["diskread"]),
                RrdMetric.diskWrite to rate(map["diskwrite"]),
            )
            if (values.values.all { it == null }) skipped++
            samples += Instant.fromEpochMilliseconds((seconds * 1000).toLong()) to values
        }
        val ordered = samples.sortedBy { it.first }
        val series = RrdMetric.entries.map { metric ->
            RrdSeries(
                metric = metric,
                points = ordered.map { (time, values) -> RrdPoint(time, values[metric]) },
            )
        }
        return RrdHistory(
            node = node,
            guestId = guestId,
            timeframe = timeframe,
            series = series,
            readAt = readAt,
            skippedPoints = skipped,
        )
    }

    private fun number(value: Any?): Double? = when (value) {
        null, is Boolean -> null
        is Number -> value.toDouble()
        is String -> value.toDoubleOrNull()
        else -> null
    }

    private fun fraction(value: Any?): Double? {
        val parsed = number(value) ?: return null
        if (!parsed.isFinite() || parsed < 0.0 || parsed > 1.0) return null
        return parsed
    }

    /**
     * A node reports `memused`/`memtotal`; a guest reports `mem`/`maxmem`.
     * Either pair works, and a missing or zero total is unknown, not 0%.
     */
    private fun memoryFraction(map: Map<*, *>): Double? {
        val used = number(map["mem"]) ?: number(map["memused"]) ?: return null
        val total = (number(map["maxmem"]) ?: number(map["memtotal"]))?.takeIf { it > 0.0 }
            ?: return null
        if (!used.isFinite() || used < 0.0) return null
        return (used / total).coerceIn(0.0, 1.0)
    }

    private fun rate(value: Any?): Double? {
        val parsed = number(value) ?: return null
        if (!parsed.isFinite() || parsed < 0.0) return null
        return parsed
    }
}
