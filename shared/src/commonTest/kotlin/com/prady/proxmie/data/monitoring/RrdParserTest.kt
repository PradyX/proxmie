package com.prady.proxmie.data.monitoring

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.monitoring.RrdMetric
import com.prady.proxmie.domain.monitoring.RrdTimeframe
import com.prady.proxmie.domain.monitoring.reportedRuns
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val READ_AT = Instant.parse("2026-11-19T10:00:00Z")
private const val GB = 1_073_741_824L

private fun row(time: Any?, vararg values: Pair<String, Any?>): Map<String, Any?> =
    buildMap {
        put("time", time)
        values.forEach { (key, value) -> put(key, value) }
    }

class RrdParserTest {

    private val parser = RrdParser()

    @Test
    fun nodeRowsBecomePercentagesAndRates() {
        val payload = listOf(
            row(
                1_700_000_000,
                "cpu" to 0.5,
                "memused" to 4 * GB,
                "memtotal" to 8 * GB,
                "netin" to 1_000.0,
                "netout" to 500.0,
                "diskread" to 12.0,
                "diskwrite" to 8.0,
            ),
            row(
                1_700_000_060,
                "cpu" to 0.25,
                "memused" to 2 * GB,
                "memtotal" to 8 * GB,
                "netin" to 2_000.0,
                "netout" to 100.0,
                "diskread" to 0.0,
                "diskwrite" to 4.0,
            ),
        )

        val history = parser.history(payload, "pve1", null, RrdTimeframe.hour, READ_AT)

        assertEquals(6, history.series.size)
        assertEquals(2, history.reportedPoints)
        assertEquals(0.5, history.series(RrdMetric.cpu)?.points?.first()?.value)
        assertEquals(0.5, history.series(RrdMetric.memory)?.points?.first()?.value)
        assertEquals(2_000.0, history.series(RrdMetric.netIn)?.latest)
        assertEquals(0.0, history.series(RrdMetric.diskRead)?.latest)
        assertFalse(history.partial)
        assertEquals(READ_AT, history.readAt)
        assertTrue(history.hasData)
    }

    @Test
    fun guestRowsUseMemAndMaxMem() {
        val payload = listOf(
            row(1_700_000_000, "cpu" to 0.1, "mem" to 1_500_000_000L, "maxmem" to 2_000_000_000L),
        )

        val history = parser.history(payload, "pve1", 200, RrdTimeframe.fifteenMinutes, READ_AT)

        assertEquals(200, history.guestId)
        assertEquals(0.75, history.series(RrdMetric.memory)?.latest)
        assertEquals(0.1, history.series(RrdMetric.cpu)?.latest)
    }

    @Test
    fun aMissingFieldBecomesAGapAndThePointStays() {
        val payload = listOf(
            row(1_700_000_000, "cpu" to 0.5),
            row(1_700_000_060, "netin" to 100.0),
            row(1_700_000_120, "cpu" to 0.7),
        )

        val history = parser.history(payload, "pve1", null, RrdTimeframe.hour, READ_AT)
        val cpu = history.series(RrdMetric.cpu)
            ?: error("cpu series missing")

        assertEquals(3, cpu.points.size, "the gap keeps its position on the time axis")
        assertEquals(0.5, cpu.points[0].value)
        assertNull(cpu.points[1].value, "an absent sample is not zero")
        assertEquals(0.7, cpu.points[2].value)
        assertEquals(listOf(0..0, 2..2), cpu.reportedRuns())
        // The middle row carried flows but no CPU; it is a real row, so only the
        // row without any usable value is counted as skipped.
        assertEquals(0, history.skippedPoints)
    }

    @Test
    fun aRowWithNoUsableValueIsCountedAndLeftAsAGap() {
        val payload = listOf(
            row(1_700_000_000, "cpu" to 0.5),
            row(1_700_000_060),
            row(1_700_000_120, "cpu" to 0.7),
        )

        val history = parser.history(payload, "pve1", null, RrdTimeframe.hour, READ_AT)

        assertEquals(1, history.skippedPoints)
        assertTrue(history.partial)
        assertNull(history.series(RrdMetric.cpu)?.points?.get(1)?.value)
    }

    @Test
    fun rowsWithoutAUsableTimeAreSkipped() {
        val payload = listOf(
            mapOf("cpu" to 0.5),
            row("not-a-number", "cpu" to 0.2),
            row(1_700_000_000, "cpu" to 0.4),
        )

        val history = parser.history(payload, "pve1", null, RrdTimeframe.thirtyMinutes, READ_AT)

        assertEquals(1, history.reportedPoints)
        assertEquals(2, history.skippedPoints)
    }

    @Test
    fun rowsAreSortedByTime() {
        val payload = listOf(
            row(1_700_000_120, "cpu" to 0.7),
            row(1_700_000_000, "cpu" to 0.5),
        )

        val history = parser.history(payload, "pve1", null, RrdTimeframe.hour, READ_AT)
        val times = history.series(RrdMetric.cpu)?.points?.map { it.time } ?: emptyList()

        assertEquals(times.sorted(), times)
        assertEquals(0.5, history.series(RrdMetric.cpu)?.points?.first()?.value)
    }

    @Test
    fun impossibleValuesBecomeGaps() {
        val payload = listOf(
            row(1_700_000_000, "cpu" to 1.5, "memused" to -1L, "memtotal" to 8 * GB, "netin" to -5.0),
        )

        val history = parser.history(payload, "pve1", null, RrdTimeframe.hour, READ_AT)

        assertNull(history.series(RrdMetric.cpu)?.latest)
        assertNull(history.series(RrdMetric.memory)?.latest)
        assertNull(history.series(RrdMetric.netIn)?.latest)
        assertFalse(history.hasData)
    }

    @Test
    fun aPayloadThatIsNotAListFailsLoudly() {
        assertFailsWith<ConnectionFailure> {
            parser.history(mapOf("data" to emptyList<Any>()), "pve1", null, RrdTimeframe.hour, READ_AT)
        }
    }
}
