package com.prady.proxmie.domain.inventory

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.storage.StorageMount

enum class NodeStatus {
    online,
    offline,
    unknown,
}

enum class GuestStatus {
    running,
    stopped,
    unknown,
}

/**
 * API values retain their units. Missing or invalid values stay `null` and
 * never become zero, so the UI can tell "unknown" from "idle".
 */
data class ResourceMetrics(
    val cpu: Double? = null,
    val cpus: Long? = null,
    val memory: Long? = null,
    val maxMemory: Long? = null,
    val disk: Long? = null,
    val maxDisk: Long? = null,
    val uptime: Long? = null,
    /** Cumulative byte counters since start; these are not rates. */
    val netIn: Long? = null,
    val netOut: Long? = null,
    val diskRead: Long? = null,
    val diskWrite: Long? = null,
) {
    val memoryFraction: Double?
        get() = if (memory != null && maxMemory != null && maxMemory != 0L) {
            memory.toDouble() / maxMemory
        } else {
            null
        }
}

data class LiveNode(
    val name: String,
    val status: NodeStatus,
    val metrics: ResourceMetrics,
)

data class LiveGuest(
    val connectionId: String,
    val id: Long,
    val kind: GuestKind,
    val node: String,
    val name: String,
    val status: GuestStatus,
    val template: Boolean,
    val metrics: ResourceMetrics,
    val lock: String? = null,
    val pool: String? = null,
    val tags: List<String> = emptyList(),
) {
    val routeId: String get() = "${kind.name}-$id"

    val key: String get() = "$connectionId/$routeId"
}

data class LiveInventory(
    val connectionId: String,
    val sourceUrl: String,
    val checkedAt: kotlin.time.Instant,
    val nodes: List<LiveNode>,
    val guests: List<LiveGuest>,
    val storages: List<StorageMount> = emptyList(),
    val skippedRows: Int = 0,
    val invalidMetrics: Int = 0,
) {
    val partial: Boolean get() = skippedRows > 0 || invalidMetrics > 0

    val running: Int get() = guests.count { !it.template && it.status == GuestStatus.running }

    val stopped: Int get() = guests.count { !it.template && it.status == GuestStatus.stopped }

    val unknown: Int get() = guests.count { !it.template && it.status == GuestStatus.unknown }

    /**
     * Only aggregates complete metrics from the visible online nodes: a
     * partial total would read as a real one.
     */
    val onlineTotals: ResourceMetrics
        get() {
            val online = nodes.filter { it.status == NodeStatus.online }
            if (online.isEmpty()) return ResourceMetrics()
            val cpuKnown = online.all { it.metrics.cpu != null && it.metrics.cpus != null }
            val memoryKnown = online.all {
                it.metrics.memory != null && it.metrics.maxMemory != null
            }
            val cpus = if (cpuKnown) online.sumOf { it.metrics.cpus ?: 0L } else null
            return ResourceMetrics(
                cpus = cpus,
                cpu = if (cpuKnown && cpus != null && cpus > 0) {
                    online.sumOf { (it.metrics.cpu ?: 0.0) * (it.metrics.cpus ?: 0L) } / cpus
                } else {
                    null
                },
                memory = if (memoryKnown) online.sumOf { it.metrics.memory ?: 0L } else null,
                maxMemory = if (memoryKnown) online.sumOf { it.metrics.maxMemory ?: 0L } else null,
            )
        }
}
