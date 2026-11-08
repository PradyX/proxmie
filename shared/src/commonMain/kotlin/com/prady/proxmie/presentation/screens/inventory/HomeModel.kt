package com.prady.proxmie.presentation.screens.inventory

import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.services.ServiceLink
import com.prady.proxmie.domain.storage.StorageMount
import kotlin.time.Instant

/** Cluster vitals as Home reads them, summed from online nodes only. */
data class HomeVitals(
    val nodesOnline: Int,
    val nodesTotal: Int,
    val running: Int,
    val guestsTotal: Int,
    val stopped: Int,
    val cpu: Double?,
    val memoryUsed: Long?,
    val memoryTotal: Long?,
    val memoryFraction: Double?,
    val nodesOffline: Int = 0,
    val nodesUnknown: Int = 0,
    val guestsUnknown: Int = 0,
    val templates: Int = 0,
)

/** One node and the guests it holds, so both layouts read the same grouping. */
data class HomeNode(
    val node: LiveNode,
    val guests: List<LiveGuest>,
)

/**
 * The one Home module model. Both compositions — Bento and Rack — render this
 * exact instance; no layout owns its own data plumbing or invents values.
 */
data class HomeModel(
    val fresh: Boolean,
    val loading: Boolean,
    val failure: String?,
    val checkedAt: Instant,
    val vitals: HomeVitals,
    val guests: List<LiveGuest>,
    val nodes: List<HomeNode>,
    val storages: List<StorageMount>,
    val services: List<ServiceLink>,
    /** Link id → downloaded PNG bytes; absent icons draw a monogram. */
    val serviceIconBytes: Map<String, ByteArray> = emptyMap(),
)

/** Builds [HomeModel] from the shared inventory state, or null before a read. */
fun homeModelOf(
    state: InventoryUiState,
    services: List<ServiceLink>,
    serviceIconBytes: Map<String, ByteArray> = emptyMap(),
): HomeModel? {
    val snapshot: LiveInventory = state.snapshot ?: return null
    val active = snapshot.guests.filter { !it.template }.sortedBy { it.id }
    val totals = snapshot.onlineTotals
    val byNode = snapshot.guests.groupBy { it.node }
    return HomeModel(
        fresh = state.fresh,
        loading = state.loading,
        failure = state.failure?.message,
        checkedAt = snapshot.checkedAt,
        vitals = HomeVitals(
            nodesOnline = snapshot.nodes.count { it.status == NodeStatus.online },
            nodesTotal = snapshot.nodes.size,
            running = snapshot.running,
            guestsTotal = active.size,
            stopped = active.count { it.status == GuestStatus.stopped },
            cpu = totals.cpu,
            memoryUsed = totals.memory,
            memoryTotal = totals.maxMemory,
            memoryFraction = totals.memoryFraction,
            nodesOffline = snapshot.nodes.count { it.status == NodeStatus.offline },
            nodesUnknown = snapshot.nodes.count { it.status == NodeStatus.unknown },
            guestsUnknown = active.count { it.status == GuestStatus.unknown },
            templates = snapshot.guests.count { it.template },
        ),
        guests = active,
        nodes = snapshot.nodes.map { node -> HomeNode(node, byNode[node.name].orEmpty()) },
        storages = snapshot.storages,
        services = services,
        serviceIconBytes = serviceIconBytes,
    )
}
