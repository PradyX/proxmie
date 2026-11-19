package com.prady.proxmie.domain.monitoring

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-19T10:00:00Z")

private fun series(metric: RrdMetric, vararg values: Double?): RrdSeries =
    RrdSeries(
        metric = metric,
        points = values.mapIndexed { index, value ->
            RrdPoint(NOW.plusSeconds(index.toLong()), value)
        },
    )

private fun Instant.plusSeconds(seconds: Long): Instant =
    Instant.fromEpochMilliseconds(toEpochMilliseconds() + seconds * 1000)

class RrdHistoryTest {

    private fun hourOfSamples(times: List<Instant>, value: (Int) -> Double?) = RrdHistory(
        node = "pve1",
        guestId = null,
        timeframe = RrdTimeframe.hour,
        readAt = NOW,
        series = listOf(
            RrdSeries(
                metric = RrdMetric.cpu,
                points = times.mapIndexed { index, time -> RrdPoint(time, value(index)) },
            ),
        ),
    )

    @Test
    fun aWindowKeepsOnlyItsOwnTailOfServerSamples() {
        val hour = hourOfSamples((1..60).map { NOW.plusSeconds(it * 60L) }) { it / 100.0 }

        val five = hour.windowed(5.minutes).series(RrdMetric.cpu)!!

        assertEquals(6, five.points.size, "a five-minute window keeps both of its ends")
        assertEquals(0.59, five.latest)
        assertEquals(60, hour.windowed(60.minutes).series(RrdMetric.cpu)!!.points.size)
    }

    @Test
    fun aWindowEndsAtTheNewestSampleNotAtTheClock() {
        val lagging = hourOfSamples((1..10).map { NOW.plusSeconds(it * 60L) }) { it / 100.0 }

        val five = lagging.windowed(5.minutes).series(RrdMetric.cpu)!!

        assertEquals(6, five.points.size, "a lagging server shifts the slice, it does not empty it")
        assertEquals(0.09, five.latest)
    }

    @Test
    fun runsSplitTheLineWhereTheServerLeftAGap() {
        val reported = series(RrdMetric.cpu, 0.1, 0.2, null, 0.4, 0.5, null, null, 0.8)

        assertEquals(listOf(0..1, 3..4, 7..7), reported.reportedRuns())
    }

    @Test
    fun statisticsOnlyUseReportedSamples() {
        val reported = series(RrdMetric.netIn, 100.0, null, 300.0)

        assertEquals(200.0, reported.average)
        assertEquals(100.0, reported.minimum)
        assertEquals(300.0, reported.maximum)
        assertEquals(300.0, reported.latest)
        assertEquals(2, reported.reportedCount)
    }

    @Test
    fun anEmptySeriesHasNoDataAndNoStatistics() {
        val empty = series(RrdMetric.memory, null, null)

        assertFalse(empty.hasData)
        assertEquals(null, empty.average)
        assertEquals(null, empty.minimum)
        assertEquals(null, empty.maximum)
        assertTrue(empty.reportedRuns().isEmpty())
    }

    @Test
    fun fractionsScaleToTheirOwnPeak() {
        assertEquals(0.5, rrdAxisMaximum(listOf(series(RrdMetric.cpu, 0.1, 0.42))))
        assertEquals(0.05, rrdAxisMaximum(listOf(series(RrdMetric.memory, 0.024))))
    }

    @Test
    fun anIdleFractionKeepsAReadableFloor() {
        assertEquals(0.002, rrdAxisMaximum(listOf(series(RrdMetric.cpu, 0.0004, 0.0005))))
        assertEquals(0.002, rrdAxisMaximum(listOf(series(RrdMetric.cpu, 0.0))))
    }

    @Test
    fun aBusyFractionNeverScalesPastOneHundredPercent() {
        assertEquals(1.0, rrdAxisMaximum(listOf(series(RrdMetric.cpu, 0.97))))
    }

    @Test
    fun theAxisIsLabelledInItsOwnUnit() {
        assertEquals("0.2%", formatRrdAxis(0.002, RrdUnit.fraction))
        assertEquals("5%", formatRrdAxis(0.05, RrdUnit.fraction))
        assertEquals("100%", formatRrdAxis(1.0, RrdUnit.fraction))
        assertEquals("1.9 MiB/s", formatRrdAxis(2_000_000.0, RrdUnit.bytesPerSecond))
    }

    @Test
    fun ratesRoundUpToAReadableScale() {
        assertEquals(5.0, niceMaximum(3.7))
        assertEquals(20_000.0, niceMaximum(12_000.0))
        assertEquals(1_000.0, niceMaximum(900.0))
        assertEquals(1.0, niceMaximum(0.0))
    }

    @Test
    fun theAxisUsesTheTallestSeries() {
        val series = listOf(
            series(RrdMetric.netIn, 1_048_576.0, 2_000_000.0),
            series(RrdMetric.netOut, 512.0),
        )

        assertEquals(2_000_000.0, rrdAxisMaximum(series))
    }

    @Test
    fun valuesAreFormattedInTheirOwnUnits() {
        assertEquals("42.3%", formatRrdValue(0.4234, RrdUnit.fraction))
        assertEquals("100.0%", formatRrdValue(1.0, RrdUnit.fraction))
        assertEquals("512 B/s", formatRrdValue(512.0, RrdUnit.bytesPerSecond))
        assertEquals("1.0 MiB/s", formatRrdValue(1_048_576.0, RrdUnit.bytesPerSecond))
        assertEquals("Unavailable", formatRrdValue(null, RrdUnit.fraction))
        assertEquals("Unavailable", formatRrdValue(Double.NaN, RrdUnit.bytesPerSecond))
    }
}
