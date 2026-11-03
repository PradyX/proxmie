package com.prady.proxmie.data.inventory

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.domain.storage.StorageTarget
import kotlin.math.floor
import kotlin.time.Instant

/**
 * Parses `/cluster/resources` 1:1 with Flutter's `ResourceParser`. Rows the
 * server sends that are unrelated, malformed or duplicated are counted
 * instead of silently trusted; the UI surfaces the count as partial data.
 */
class ResourceParser {
    private var invalid = 0

    private fun text(value: Any?): String? {
        if (value !is String || value.isEmpty() || value.length > 256) return null
        if (CONTROL.containsMatchIn(value)) return null
        return value
    }

    private fun number(value: Any?): Double? = when (value) {
        null, is Boolean -> null
        is Number -> value.toDouble()
        is String -> value.toDoubleOrNull()
        else -> value.toString().toDoubleOrNull()
    }

    private fun integer(value: Any?, positive: Boolean = false): Long? {
        if (value == null) return null
        val parsed = number(value)
        // A zero in a "positive" slot means the server did not report it.
        if (positive && parsed == 0.0) return null
        if (parsed == null ||
            !parsed.isFinite() ||
            parsed < (if (positive) 1.0 else 0.0) ||
            parsed > MAX_SAFE_INTEGER ||
            parsed != floor(parsed)
        ) {
            invalid++
            return null
        }
        return parsed.toLong()
    }

    private fun cpu(value: Any?): Double? {
        if (value == null) return null
        val parsed = number(value)
        if (parsed == null || !parsed.isFinite() || parsed < 0.0 || parsed > 1.0) {
            invalid++
            return null
        }
        return parsed
    }

    private fun metrics(row: Map<*, *>, active: Boolean): ResourceMetrics = ResourceMetrics(
        cpu = if (active) cpu(row["cpu"]) else null,
        cpus = integer(row["maxcpu"], positive = true),
        memory = if (active) integer(row["mem"]) else null,
        maxMemory = integer(row["maxmem"], positive = true),
        disk = if (active) integer(row["disk"]) else null,
        maxDisk = integer(row["maxdisk"], positive = true),
        uptime = if (active) integer(row["uptime"]) else null,
        netIn = if (active) integer(row["netin"]) else null,
        netOut = if (active) integer(row["netout"]) else null,
        diskRead = if (active) integer(row["diskread"]) else null,
        diskWrite = if (active) integer(row["diskwrite"]) else null,
    )

    fun parse(
        data: Any?,
        connectionId: String,
        sourceUrl: String,
        checkedAt: Instant,
    ): LiveInventory {
        val rows = data as? List<*>
            ?: throw ConnectionFailure(
                ConnectionProblem.response,
                "The server did not return a valid resource inventory. Check the server and reverse proxy.",
            )
        invalid = 0
        var skipped = 0
        val nodes = mutableListOf<LiveNode>()
        val guests = mutableListOf<LiveGuest>()
        val storages = mutableListOf<StorageMount>()
        val seen = mutableSetOf<String>()
        for (value in rows) {
            val row = value as? Map<*, *>
            val type = if (row == null) null else text(row["type"])
            if (row == null || type == null) {
                skipped++
                continue
            }
            if (type !in setOf("node", "qemu", "lxc", "storage")) continue
            val node = text(row["node"])
            if (node == null || !NODE_SEGMENT.matches(node)) {
                skipped++
                continue
            }
            when (type) {
                "node" -> {
                    if (row["id"] != "node/$node" || !seen.add("node/$node")) {
                        skipped++
                        continue
                    }
                    val status = when (row["status"]) {
                        "online" -> NodeStatus.online
                        "offline" -> NodeStatus.offline
                        else -> NodeStatus.unknown
                    }
                    nodes.add(
                        LiveNode(
                            name = node,
                            status = status,
                            metrics = metrics(row, active = status == NodeStatus.online),
                        ),
                    )
                }

                "storage" -> {
                    val storage = text(row["storage"])
                    if (storage == null ||
                        !StorageTarget.validSegment(storage) ||
                        row["id"] != "storage/$node/$storage" ||
                        !seen.add("storage/$node/$storage")
                    ) {
                        skipped++
                        continue
                    }
                    val status = when (row["status"]) {
                        "available" -> StorageStatus.available
                        "unavailable" -> StorageStatus.unavailable
                        else -> StorageStatus.unknown
                    }
                    val used = if (status == StorageStatus.available) integer(row["disk"]) else null
                    val total = integer(row["maxdisk"], positive = true)
                    val inconsistent = used != null && total != null && used > total
                    if (inconsistent) invalid++
                    val rawShared = row["shared"]
                    val shared = when {
                        rawShared == true -> true
                        rawShared == false -> false
                        (rawShared as? Number)?.toDouble() == 1.0 -> true
                        (rawShared as? Number)?.toDouble() == 0.0 -> false
                        else -> null
                    }
                    if (row["shared"] != null && shared == null) invalid++
                    storages.add(
                        StorageMount(
                            target = StorageTarget(connectionId, node, storage),
                            status = status,
                            backend = text(row["plugintype"]),
                            content = text(row["content"])
                                ?.split(',')
                                ?.map { it.trim() }
                                ?.filter { it.isNotEmpty() }
                                ?.toSet()
                                .orEmpty(),
                            shared = shared,
                            used = if (inconsistent) null else used,
                            total = total,
                        ),
                    )
                }

                else -> {
                    val id = integer(row["vmid"], positive = true)
                    if (id == null || row["id"] != "$type/$id" || !seen.add("$type/$id")) {
                        skipped++
                        continue
                    }
                    val status = when (row["status"]) {
                        "running" -> GuestStatus.running
                        "stopped" -> GuestStatus.stopped
                        else -> GuestStatus.unknown
                    }
                    val template = when (val raw = row["template"]) {
                        is Boolean -> raw
                        is Number -> raw.toDouble() == 1.0
                        else -> false
                    }
                    val kind = if (type == "qemu") GuestKind.vm else GuestKind.container
                    guests.add(
                        LiveGuest(
                            connectionId = connectionId,
                            id = id,
                            kind = kind,
                            node = node,
                            name = text(row["name"]) ?: "${if (kind == GuestKind.vm) "VM" else "Container"} $id",
                            status = status,
                            template = template,
                            lock = text(row["lock"]),
                            pool = text(row["pool"]),
                            tags = text(row["tags"])
                                ?.split(';')
                                ?.map { it.trim() }
                                ?.filter { it.isNotEmpty() }
                                ?.distinct()
                                .orEmpty(),
                            metrics = metrics(row, active = !template && status == GuestStatus.running),
                        ),
                    )
                }
            }
        }
        return LiveInventory(
            connectionId = connectionId,
            sourceUrl = sourceUrl,
            checkedAt = checkedAt,
            nodes = nodes.sortedBy { it.name },
            guests = guests.sortedBy { it.id },
            storages = storages.sortedWith(compareBy({ it.target.node }, { it.target.storage })),
            skippedRows = skipped,
            invalidMetrics = invalid,
        )
    }

    companion object {
        private const val MAX_SAFE_INTEGER = 9007199254740991.0
        private val CONTROL = Regex("""[\x00-\x1f\x7f]""")
        private val NODE_SEGMENT = Regex("""^[A-Za-z0-9][A-Za-z0-9_.-]*$""")
    }
}
