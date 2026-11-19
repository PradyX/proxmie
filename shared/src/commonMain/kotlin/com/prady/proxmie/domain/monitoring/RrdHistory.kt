package com.prady.proxmie.domain.monitoring

import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The windows the history panel offers. Proxmox's finest server range is
 * `hour`, at one sample a minute, so every window reads that same range and
 * shows its own tail of it; the wire value is the only thing sent, and no
 * window pretends the server recorded more than it did.
 */
enum class RrdTimeframe(
    val api: String,
    val chipLabel: String,
    val description: String,
    val window: Duration,
) {
    fiveMinutes("hour", "5m", "last 5 minutes", 5.minutes),
    fifteenMinutes("hour", "15m", "last 15 minutes", 15.minutes),
    thirtyMinutes("hour", "30m", "last 30 minutes", 30.minutes),
    hour("hour", "1h", "last hour", 60.minutes),
}

enum class RrdUnit {
    fraction,
    bytesPerSecond,
}

/** One charted quantity. The key is the Proxmox field it is read from. */
enum class RrdMetric(val key: String, val label: String, val unit: RrdUnit) {
    cpu("cpu", "CPU", RrdUnit.fraction),
    memory("mem", "Memory", RrdUnit.fraction),
    netIn("netin", "In", RrdUnit.bytesPerSecond),
    netOut("netout", "Out", RrdUnit.bytesPerSecond),
    diskRead("diskread", "Read", RrdUnit.bytesPerSecond),
    diskWrite("diskwrite", "Write", RrdUnit.bytesPerSecond),
}

/**
 * One sample. A missing value is `null` and stays a hole in the line: the
 * server not reporting a point is not the same as it reporting zero.
 */
data class RrdPoint(val time: Instant, val value: Double?)

data class RrdSeries(val metric: RrdMetric, val points: List<RrdPoint>) {
    val reportedCount: Int get() = points.count { it.value != null }

    val hasData: Boolean get() = reportedCount > 0

    val latest: Double? get() = points.lastOrNull { it.value != null }?.value

    val minimum: Double?
        get() = points.mapNotNull { it.value }.minOrNull()

    val maximum: Double?
        get() = points.mapNotNull { it.value }.maxOrNull()

    val average: Double?
        get() {
            val values = points.mapNotNull { it.value }
            return if (values.isEmpty()) null else values.sum() / values.size
        }
}

/**
 * Indexes of consecutive reported samples. Each range is one unbroken line
 * segment, so a gap in the server's answer is drawn as a gap.
 */
fun RrdSeries.reportedRuns(): List<IntRange> {
    val runs = mutableListOf<IntRange>()
    var start = -1
    points.forEachIndexed { index, point ->
        val reported = point.value != null
        if (reported && start < 0) start = index
        if (!reported && start >= 0) {
            runs += start until index
            start = -1
        }
    }
    if (start >= 0) runs += start until points.size
    return runs
}

/** Every sample Proxmox reported for one target in one range. */
data class RrdHistory(
    val node: String,
    val guestId: Long?,
    val timeframe: RrdTimeframe,
    val series: List<RrdSeries>,
    val readAt: Instant,
    /** Rows that carried no usable time or no usable value at all. */
    val skippedPoints: Int = 0,
) {
    val partial: Boolean get() = skippedPoints > 0

    val reportedPoints: Int get() = series.firstOrNull()?.reportedCount ?: 0

    val hasData: Boolean get() = series.any { it.hasData }

    fun series(metric: RrdMetric): RrdSeries? = series.firstOrNull { it.metric == metric }
}

/**
 * The tail of a range: a five-minute chart shows the last five minutes of the
 * samples the server returned, cut from the front and never re-sampled. The
 * window ends at the newest sample, so a lagging server shifts the slice
 * instead of emptying it.
 */
fun RrdHistory.windowed(window: Duration): RrdHistory {
    val newest = series.flatMap { it.points }.maxOfOrNull { it.time } ?: return this
    val cutoff = newest - window
    return copy(
        series = series.map { chartSeries ->
            chartSeries.copy(points = chartSeries.points.filter { it.time >= cutoff })
        },
    )
}

/**
 * The smallest fraction axis. A guest running at 0.1% would otherwise be a
 * flat line on the baseline; this floor still leaves room for its movement.
 */
private const val MINIMUM_FRACTION_AXIS = 0.002

/**
 * Top of the vertical scale. Percentages scale to their own peak so an idle
 * guest is not a flat line, but never below [MINIMUM_FRACTION_AXIS] and never
 * above a full 100%; rates round up to a readable 1/2/5 step. The chart always
 * prints this maximum next to the lines, so a scaled chart cannot pretend a
 * small number is a big one.
 */
fun rrdAxisMaximum(series: List<RrdSeries>): Double {
    val values = series.flatMap { s -> s.points.mapNotNull { it.value } }
    val peak = values.maxOrNull() ?: return 1.0
    if (series.isNotEmpty() && series.all { it.metric.unit == RrdUnit.fraction }) {
        // A guest reporting 0% is still a fraction series: floor its peak too, so
        // the line is not pinned to the baseline of a 100% axis.
        val target = (peak * 1.15).coerceAtLeast(MINIMUM_FRACTION_AXIS)
        return niceMaximum(target).coerceIn(MINIMUM_FRACTION_AXIS, 1.0)
    }
    return niceMaximum(peak)
}

/** The axis maximum in the metric's own unit, e.g. `0.2%` or `2.0 MiB/s`. */
fun formatRrdAxis(maximum: Double, unit: RrdUnit): String = when (unit) {
    RrdUnit.fraction -> {
        val percent = maximum * 100
        val digits = if (percent >= 10.0 || percent % 1.0 == 0.0) 0 else 1
        "${decimal(percent, digits)}%"
    }

    RrdUnit.bytesPerSecond -> "${byteRate(maximum)}/s"
}

fun niceMaximum(raw: Double): Double {
    if (!raw.isFinite() || raw <= 0.0) return 1.0
    val exponent = floor(log10(raw))
    val magnitude = 10.0.pow(exponent)
    val normalized = raw / magnitude
    val step = when {
        normalized <= 1.0 -> 1.0
        normalized <= 2.0 -> 2.0
        normalized <= 5.0 -> 5.0
        else -> 10.0
    }
    return step * magnitude
}

/** A chart label for one value; unknown stays unavailable, never zero. */
fun formatRrdValue(value: Double?, unit: RrdUnit): String {
    if (value == null || !value.isFinite()) return "Unavailable"
    return when (unit) {
        RrdUnit.fraction -> "${decimal(value * 100, 1)}%"
        RrdUnit.bytesPerSecond -> "${byteRate(value)}/s"
    }
}

/** Bytes per second without a platform number formatter. */
fun byteRate(value: Double): String {
    if (!value.isFinite() || value < 0) return "Unavailable"
    if (value < 1024) return "${value.roundToLong()} B"
    val units = listOf("KiB", "MiB", "GiB", "TiB", "PiB")
    var amount = value / 1024
    var unit = 0
    while (amount >= 1024 && unit < units.lastIndex) {
        amount /= 1024
        unit++
    }
    return "${decimal(amount, 1)} ${units[unit]}"
}

private fun decimal(value: Double, digits: Int): String {
    var factor = 1.0
    repeat(digits) { factor *= 10 }
    val scaled = (value * factor).roundToLong()
    val whole = scaled / factor.toLong()
    val fraction = (scaled % factor.toLong()).let { if (it < 0) -it else it }
    if (digits == 0) return whole.toString()
    return "$whole.${fraction.toString().padStart(digits, '0')}"
}
