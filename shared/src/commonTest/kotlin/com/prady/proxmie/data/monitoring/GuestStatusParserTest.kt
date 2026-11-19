package com.prady.proxmie.data.monitoring

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Instant

private val READ_AT = Instant.parse("2026-11-19T10:00:00Z")
private const val GB = 1_073_741_824L

class GuestStatusParserTest {

    private val parser = GuestStatusParser()
    private val target = GuestTarget("conn-1", "pve1", GuestKind.container, 200)

    @Test
    fun aRunningGuestReportsItsCounters() {
        val payload = mapOf(
            "status" to "running",
            "cpu" to 0.42,
            "cpus" to 2,
            "mem" to 1 * GB,
            "maxmem" to 2 * GB,
            "disk" to 3 * GB,
            "maxdisk" to 8 * GB,
            "uptime" to 9_000,
            "netin" to 1_024,
            "netout" to 512,
            "diskread" to 64,
            "diskwrite" to 32,
        )

        val status = parser.status(payload, target, READ_AT)

        assertEquals(GuestStatus.running, status.status)
        assertEquals(0.42, status.metrics.cpu)
        assertEquals(2L, status.metrics.cpus)
        assertEquals(0.5, status.metrics.memoryFraction)
        assertEquals(9_000L, status.metrics.uptime)
        assertEquals(1_024L, status.metrics.netIn)
        assertEquals(32L, status.metrics.diskWrite)
        assertEquals(READ_AT, status.readAt)
        assertEquals(target, status.target)
    }

    @Test
    fun aStoppedGuestHasNoLiveCountersButKeepsItsCapacity() {
        val payload = mapOf(
            "status" to "stopped",
            "cpu" to 0,
            "mem" to 0,
            "maxmem" to 2 * GB,
            "maxdisk" to 8 * GB,
            "uptime" to 0,
        )

        val status = parser.status(payload, target, READ_AT)

        assertEquals(GuestStatus.stopped, status.status)
        assertNull(status.metrics.cpu, "a stopped guest is not a 0% reading")
        assertNull(status.metrics.memory)
        assertNull(status.metrics.uptime)
        assertEquals(2 * GB, status.metrics.maxMemory)
        assertEquals(8 * GB, status.metrics.maxDisk)
    }

    @Test
    fun impossibleValuesStayUnknown() {
        val payload = mapOf("status" to "running", "cpu" to 3.0, "mem" to -1, "maxmem" to 0)

        val status = parser.status(payload, target, READ_AT)

        assertNull(status.metrics.cpu)
        assertNull(status.metrics.memory)
        assertNull(status.metrics.maxMemory)
    }

    @Test
    fun anUnknownStatusStaysUnknown() {
        val status = parser.status(mapOf("status" to "paused"), target, READ_AT)

        assertEquals(GuestStatus.unknown, status.status)
    }

    @Test
    fun aLockIsCarriedForThePage() {
        val status = parser.status(
            mapOf("status" to "running", "lock" to "backup"),
            target,
            READ_AT,
        )

        assertEquals("backup", status.lock)
    }

    @Test
    fun aPayloadThatIsNotAMapFailsLoudly() {
        assertFailsWith<ConnectionFailure> {
            parser.status(listOf("running"), target, READ_AT)
        }
    }
}
