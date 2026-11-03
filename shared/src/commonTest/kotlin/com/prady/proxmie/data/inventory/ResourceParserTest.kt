package com.prady.proxmie.data.inventory

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.storage.StorageStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val CHECKED_AT = Instant.parse("2026-11-03T12:00:00Z")

private fun parse(rows: List<Any?>) =
    ResourceParser().parse(rows, "conn-1", "https://pve.lan:8006", CHECKED_AT)

private fun node(name: String, status: String) = mapOf(
    "id" to "node/$name",
    "type" to "node",
    "node" to name,
    "status" to status,
)

class ResourceParserTest {
    @Test
    fun keepsNodesGuestsAndStoragesInOrder() {
        val inventory = parse(
            listOf(
                mapOf(
                    "id" to "qemu/104",
                    "type" to "qemu",
                    "node" to "pve2",
                    "vmid" to 104,
                    "name" to "web",
                    "status" to "running",
                    "maxcpu" to 4,
                    "cpu" to 0.25,
                    "mem" to 2048,
                    "maxmem" to 8192,
                    "tags" to "prod; edge;prod",
                ),
                node("pve2", "online"),
                node("pve1", "online"),
                mapOf(
                    "id" to "storage/pve1/local",
                    "type" to "storage",
                    "node" to "pve1",
                    "storage" to "local",
                    "status" to "available",
                    "disk" to 100,
                    "maxdisk" to 400,
                    "content" to "iso,backup",
                    "shared" to 0,
                    "plugintype" to "dir",
                ),
                mapOf(
                    "id" to "lxc/105",
                    "type" to "lxc",
                    "node" to "pve1",
                    "vmid" to 105,
                    "status" to "stopped",
                    "template" to 1,
                ),
            ),
        )
        assertEquals(listOf("pve1", "pve2"), inventory.nodes.map { it.name })
        assertEquals(listOf(104L, 105L), inventory.guests.map { it.id })
        assertEquals(GuestKind.vm, inventory.guests[0].kind)
        assertEquals(GuestStatus.running, inventory.guests[0].status)
        assertEquals(listOf("prod", "edge"), inventory.guests[0].tags)
        assertEquals(0.25, inventory.guests[0].metrics.cpu)
        // Templates never report live metrics.
        assertNull(inventory.guests[1].metrics.cpu)
        assertEquals("Container 105", inventory.guests[1].name)
        // Stopped guests keep their configured maxima but no live usage.
        assertNull(inventory.guests[1].metrics.memory)
        assertEquals(StorageStatus.available, inventory.storages.single().status)
        assertEquals(setOf("iso", "backup"), inventory.storages.single().content)
        assertEquals(false, inventory.storages.single().shared)
        assertEquals(300L, inventory.storages.single().free)
        assertEquals(0, inventory.skippedRows)
        assertEquals(0, inventory.invalidMetrics)
        assertTrue(!inventory.partial)
    }

    @Test
    fun countsMalformedAndDuplicateRowsInsteadOfTrustingThem() {
        val inventory = parse(
            listOf(
                node("pve1", "online"),
                // Duplicate identity.
                node("pve1", "online"),
                // Identity that disagrees with its own fields.
                mapOf("id" to "node/pve9", "type" to "node", "node" to "pve2"),
                // Not an inventory row at all.
                "garbage",
                // Unrelated type is ignored, never counted as skipped.
                mapOf("id" to "pool/x", "type" to "pool", "node" to "pve1"),
                // Out-of-range CPU and a disk larger than its maximum.
                mapOf(
                    "id" to "qemu/100",
                    "type" to "qemu",
                    "node" to "pve1",
                    "vmid" to 100,
                    "status" to "running",
                    "cpu" to 4.2,
                    "maxdisk" to 99,
                    "disk" to 500,
                ),
                mapOf(
                    "id" to "storage/pve1/broken",
                    "type" to "storage",
                    "node" to "pve1",
                    "storage" to "broken",
                    "status" to "available",
                    "disk" to 900,
                    "maxdisk" to 100,
                ),
            ),
        )
        assertEquals(listOf("pve1"), inventory.nodes.map { it.name })
        // Duplicate identity, identity disagreeing with its fields, non-row value.
        assertEquals(3, inventory.skippedRows)
        // Out-of-range CPU plus the storage whose used exceeds its total.
        assertEquals(2, inventory.invalidMetrics)
        assertTrue(inventory.partial)
        assertNull(inventory.guests.single().metrics.cpu)
        // An impossible used/total pair is dropped rather than shown as full.
        assertNull(inventory.storages.single().used)
        assertEquals(100L, inventory.storages.single().total)
    }

    @Test
    fun zerosInPositiveSlotsStayUnknown() {
        val inventory = parse(
            listOf(
                mapOf(
                    "id" to "node/pve1",
                    "type" to "node",
                    "node" to "pve1",
                    "status" to "online",
                    "maxcpu" to 0,
                    "maxmem" to 0,
                ),
            ),
        )
        assertNull(inventory.nodes.single().metrics.cpus)
        assertNull(inventory.nodes.single().metrics.maxMemory)
        // A zero maximum is absence, not corruption.
        assertEquals(0, inventory.invalidMetrics)
    }

    @Test
    fun aggregatesOnlyCompleteOnlineNodes() {
        val inventory = parse(
            listOf(
                mapOf(
                    "id" to "node/a",
                    "type" to "node",
                    "node" to "a",
                    "status" to "online",
                    "cpu" to 0.5,
                    "maxcpu" to 2,
                    "mem" to 100,
                    "maxmem" to 400,
                ),
                mapOf(
                    "id" to "node/b",
                    "type" to "node",
                    "node" to "b",
                    "status" to "online",
                    "cpu" to 0.1,
                    "maxcpu" to 8,
                    "mem" to 300,
                    "maxmem" to 1600,
                ),
                mapOf(
                    "id" to "node/c",
                    "type" to "node",
                    "node" to "c",
                    "status" to "offline",
                    "cpu" to 0.9,
                    "maxcpu" to 4,
                ),
            ),
        )
        val totals = inventory.onlineTotals
        assertEquals(10L, totals.cpus)
        assertEquals((0.5 * 2 + 0.1 * 8) / 10, totals.cpu)
        assertEquals(400L, totals.memory)
        assertEquals(2000L, totals.maxMemory)
        assertEquals(NodeStatus.offline, inventory.nodes.last().status)
        // Offline nodes contribute nothing, not even their stale metrics.
        assertNull(inventory.nodes.last().metrics.memory)
    }

    @Test
    fun rejectsAResponseThatIsNotAList() {
        assertFailsWith<ConnectionFailure> {
            ResourceParser().parse(mapOf("data" to 1), "conn-1", "https://pve.lan", CHECKED_AT)
        }
    }
}
