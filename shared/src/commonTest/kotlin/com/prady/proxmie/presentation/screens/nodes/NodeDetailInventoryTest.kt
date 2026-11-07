package com.prady.proxmie.presentation.screens.nodes

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.domain.storage.StorageTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val CONNECTION = "connection-a"

private fun node(name: String, status: NodeStatus = NodeStatus.online) =
    LiveNode(name = name, status = status, metrics = ResourceMetrics())

private fun guest(
    id: Long,
    node: String,
    status: GuestStatus = GuestStatus.running,
    template: Boolean = false,
    kind: GuestKind = GuestKind.container,
) = LiveGuest(
    connectionId = CONNECTION,
    id = id,
    kind = kind,
    node = node,
    name = "guest-$id",
    status = status,
    template = template,
    metrics = ResourceMetrics(cpu = 0.1, memory = 100, maxMemory = 200, maxDisk = 1_000),
)

private fun mount(node: String, storage: String) = StorageMount(
    target = StorageTarget(CONNECTION, node, storage),
    status = StorageStatus.available,
    content = setOf("backup"),
    used = 1_000,
    total = 2_000,
)

private fun snapshot(
    nodes: List<LiveNode>,
    guests: List<LiveGuest>,
    mounts: List<StorageMount>,
    skippedRows: Int = 0,
) = LiveInventory(
    connectionId = CONNECTION,
    sourceUrl = "https://pve.lab:8006",
    checkedAt = nowInstant(),
    nodes = nodes,
    guests = guests,
    storages = mounts,
    skippedRows = skippedRows,
)

class NodeDetailInventoryTest {
    @Test
    fun selectsOnlyThisNodesGuestsAndMounts() {
        val inventory = snapshot(
            nodes = listOf(node("pve1"), node("pve2")),
            guests = listOf(
                guest(100, "pve1"),
                guest(101, "pve1", GuestStatus.stopped),
                guest(102, "pve1", template = true),
                guest(200, "pve2"),
            ),
            mounts = listOf(mount("pve1", "local"), mount("pve2", "other")),
        )

        val model = NodeDetailInventory.from("pve1", inventory, fresh = true)!!

        assertEquals("pve1", model.node?.name)
        assertEquals(listOf(100L, 101L, 102L), model.guests.map { it.id })
        assertEquals(listOf("local"), model.mounts.map { it.target.storage })
        assertEquals(1, model.running)
        assertEquals(1, model.stopped)
        assertEquals(3, model.allVisibleGuests)
        assertTrue(model.fresh)
    }

    @Test
    fun templatesAreListedButNeverCountAsRunningOrVisible() {
        val inventory = snapshot(
            nodes = listOf(node("pve1")),
            guests = listOf(guest(900, "pve1", template = true)),
            mounts = emptyList(),
        )

        val model = NodeDetailInventory.from("pve1", inventory, fresh = true)!!

        assertEquals(1, model.guests.size)
        assertEquals(0, model.running)
        assertEquals(0, model.stopped)
        assertEquals(0, model.allVisibleGuests)
    }

    @Test
    fun aVisibleNodeWithNothingAttachedIsAnHonestEmptyState() {
        val inventory = snapshot(
            nodes = listOf(node("pve1")),
            guests = emptyList(),
            mounts = emptyList(),
        )

        val model = NodeDetailInventory.from("pve1", inventory, fresh = true)!!

        assertTrue(model.nodeVisible)
        assertTrue(model.guests.isEmpty())
        assertTrue(model.mounts.isEmpty())
        assertEquals(0, model.running)
        assertEquals(0, model.stopped)
        assertEquals(0, model.allVisibleGuests)
    }

    @Test
    fun anAbsentNodeIsNotFabricated() {
        val inventory = snapshot(
            nodes = listOf(node("pve2")),
            guests = listOf(guest(200, "pve2")),
            mounts = listOf(mount("pve2", "local")),
        )

        val model = NodeDetailInventory.from("pve1", inventory, fresh = true)!!

        assertFalse(model.nodeVisible)
        assertNull(model.node)
        assertTrue(model.guests.isEmpty())
        assertTrue(model.mounts.isEmpty())
        assertEquals(0, model.running)
        assertEquals(0, model.stopped)
        assertEquals(1, model.allVisibleGuests)
    }

    @Test
    fun unknownInventoryIsNotAnEmptyAnswer() {
        assertNull(NodeDetailInventory.from("pve1", null, fresh = false))
    }

    @Test
    fun aPartialReadKeepsTheRowsItCouldReadAndStaysPartial() {
        val inventory = snapshot(
            nodes = listOf(node("pve1")),
            guests = listOf(guest(100, "pve1")),
            mounts = listOf(mount("pve1", "local")),
            skippedRows = 2,
        )

        val model = NodeDetailInventory.from("pve1", inventory, fresh = true)!!

        assertTrue(inventory.partial)
        assertEquals(1, model.guests.size)
        assertEquals(1, model.mounts.size)
    }

    @Test
    fun anOfflineNodeNeverOffersFreshPowerActions() {
        val inventory = snapshot(
            nodes = listOf(node("pve1", NodeStatus.offline)),
            guests = listOf(guest(100, "pve1", GuestStatus.running)),
            mounts = emptyList(),
        )

        val model = NodeDetailInventory.from("pve1", inventory, fresh = true)!!

        assertTrue(model.fresh)
        assertFalse(model.actionsFresh)
    }

    @Test
    fun aPartialReadStillAllowsActionsOnTheRowsItCouldRead() {
        val inventory = snapshot(
            nodes = listOf(node("pve1")),
            guests = listOf(guest(100, "pve1", GuestStatus.running)),
            mounts = emptyList(),
            skippedRows = 1,
        )

        val model = NodeDetailInventory.from("pve1", inventory, fresh = true)!!

        assertTrue(inventory.partial)
        assertTrue(model.actionsFresh)
    }

    @Test
    fun staleInventoryIsCarriedAsLastKnown() {
        val inventory = snapshot(
            nodes = listOf(node("pve1", NodeStatus.offline)),
            guests = listOf(guest(100, "pve1", GuestStatus.stopped)),
            mounts = emptyList(),
        )

        val model = NodeDetailInventory.from("pve1", inventory, fresh = false)!!

        assertFalse(model.fresh)
        assertEquals(NodeStatus.offline, model.node?.status)
        assertEquals(1, model.stopped)
    }
}
