package com.prady.proxmie.data.monitoring

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun statusRow() = mapOf(
    "uptime" to 90_000,
    "cpu" to 0.42,
    "cpuinfo" to mapOf("cpus" to 8),
    "memory" to mapOf("used" to 4_000_000_000L, "total" to 16_000_000_000L, "free" to 12_000_000_000L),
    "swap" to mapOf("used" to 0, "total" to 0),
    "rootfs" to mapOf("used" to 10_000_000_000L, "total" to 100_000_000_000L),
    "loadavg" to listOf("1.5", "1.0", "0.5"),
    "kversion" to "Linux 6.8.12-4-pve",
    "pveversion" to "pve-manager/9.1.2/1234abcd",
)

class NodeStatusParserTest {
    @Test
    fun readsCountersAndKeepsTheirUnits() {
        val detail = NodeStatusParser().nodeStatus(statusRow(), "pve1")
        assertEquals("pve1", detail.node)
        assertEquals(90_000L, detail.uptimeSeconds)
        assertEquals(0.42, detail.cpu)
        assertEquals(8L, detail.cpus)
        assertEquals(4_000_000_000L, detail.memoryUsed)
        assertEquals(16_000_000_000L, detail.memoryTotal)
        assertEquals(0.25, detail.memoryFraction)
        assertEquals(listOf(1.5, 1.0, 0.5), detail.loadAverage)
        assertEquals("Linux 6.8.12-4-pve", detail.kernelVersion)
        assertEquals("pve-manager/9.1.2/1234abcd", detail.pveVersion)
        assertEquals(0, detail.skippedFields)
        assertTrue(!detail.partial)
    }

    @Test
    fun dropsImpossibleValuesAndCountsThem() {
        val detail = NodeStatusParser().nodeStatus(
            statusRow() + mapOf(
                "cpu" to 3.5,
                "loadavg" to listOf("nope", -1, "2.0"),
                "memory" to mapOf("used" to -5, "total" to 0),
            ),
            "pve1",
        )
        assertNull(detail.cpu)
        assertEquals(listOf(2.0), detail.loadAverage)
        assertNull(detail.memoryUsed)
        // A zero maximum is absence, not a corrupt value.
        assertNull(detail.memoryTotal)
        assertEquals(4, detail.skippedFields)
        assertTrue(detail.partial)
    }

    @Test
    fun refusesAResponseThatIsNotAnObject() {
        assertFailsWith<ConnectionFailure> {
            NodeStatusParser().nodeStatus(listOf(1, 2), "pve1")
        }.also { assertEquals(ConnectionProblem.response, it.problem) }
    }

    @Test
    fun storageContentKeepsVolumesInOrderAndCountsBadRows() {
        val content = NodeStatusParser().storageContent(
            listOf(
                mapOf(
                    "volid" to "local:backup/vzdump-qemu-100.vma.zst",
                    "vmid" to 100,
                    "size" to 2_000_000_000L,
                    "format" to "vma.zst",
                    "content" to "backup",
                    "ctime" to 1_700_000_000L,
                ),
                mapOf("volid" to "local:iso/debian-13.iso", "size" to 700_000_000L),
                // Duplicate volume: counted, not merged silently.
                mapOf("volid" to "local:iso/debian-13.iso", "size" to 1L),
                // No identity at all.
                mapOf("size" to 5),
                "garbage",
            ),
            "pve1",
            "local",
        )
        assertEquals(
            listOf("local:backup/vzdump-qemu-100.vma.zst", "local:iso/debian-13.iso"),
            content.volumes.map { it.volumeId },
        )
        // Duplicate volume, a row with no identity, and a non-row value.
        assertEquals(3, content.skippedRows)
        assertEquals("backup/vzdump-qemu-100.vma.zst", content.volumes.first().displayName)
        assertEquals(2_700_000_000L, content.totalSize)
        assertTrue(content.partial)
    }

    @Test
    fun storageContentKeepsBackupMetadata() {
        val volume = NodeStatusParser().storageContent(
            listOf(
                mapOf(
                    "volid" to "local:backup/vzdump-lxc-100.tar.zst",
                    "vmid" to "100",
                    "approximate-size" to 900,
                    "protected" to 1,
                ),
                mapOf(
                    "volid" to "local:backup/vzdump-lxc-101.tar.zst",
                    "protected" to 2,
                ),
            ),
            "pve1",
            "local",
        ).volumes

        assertEquals(900L, volume.first().approximateSize)
        assertEquals(true, volume.first().protected)
        assertNull(volume.last().protected)
    }

    @Test
    fun storageContentRefusesInvalidSegments() {
        for ((node, storage) in listOf("bad node" to "local", "pve1" to "../etc")) {
            assertFailsWith<ConnectionFailure> {
                NodeStatusParser().storageContent(emptyList<Any?>(), node, storage)
            }.also { assertEquals(ConnectionProblem.address, it.problem) }
        }
    }
}