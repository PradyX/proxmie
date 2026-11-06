package com.prady.proxmie.data.changes

import com.prady.proxmie.domain.changes.CloneInspection
import com.prady.proxmie.domain.changes.CloneRequest
import com.prady.proxmie.domain.changes.GuestConfiguration
import com.prady.proxmie.domain.changes.cloneValuesEqual
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.storage.StorageTarget

/**
 * The pre-clone inspection, in the same order as Flutter's
 * `CloneInspection.parse`. It is deliberately separate from
 * [ChangeParser.validateClone]: shape validation happens first, then these
 * checks against the server's live source, destination ACLs, bridges, storage
 * and capacity. Any failure is blocking and happens before a clone POST.
 */
object CloneInspectionParser {
    val invalid = ConnectionFailure(
        ConnectionProblem.response,
        "Clone information changed or is incomplete. Refresh and review the source and destination again.",
    )
    val unsupportedSource = ConnectionFailure(
        ConnectionProblem.unsupported,
        "Use a stopped LXC or a ready snapshot for a full copy. Linked copies require an existing template. Locked sources cannot be cloned.",
    )
    val unsupportedCopy = ConnectionFailure(
        ConnectionProblem.unsupported,
        "The source storage does not support this clone option.",
    )
    val clonePermission = ConnectionFailure(
        ConnectionProblem.permission,
        "Cloning requires VM.Clone on the source, VM.Allocate, VM.Audit and VM.Config.Options on the new guest, plus VM.Config.Cloudinit for a preset.",
    )
    val unsupportedPreset = ConnectionFailure(
        ConnectionProblem.unsupported,
        "Presets require a Linux VM template with a cloud-init drive and one net0 interface, without custom cloud-init snippets. The guest image must already include cloud-init.",
    )
    val bridgePermission = ConnectionFailure(
        ConnectionProblem.permission,
        "SDN.Use is required on each copied bridge.",
    )
    val sharedStorageRequired = ConnectionFailure(
        ConnectionProblem.unsupported,
        "Choose active storage visible on both nodes. Cloning to another node requires shared source and destination storage.",
    )
    val capacityRequired = ConnectionFailure(
        ConnectionProblem.permission,
        "Choose guest storage with enough free space and Datastore.AllocateSpace permission. Full copies reserve the source disk capacities.",
    )
    val unsupportedDisk = ConnectionFailure(
        ConnectionProblem.unsupported,
        "Bind mounts and host device disks cannot be cloned here.",
    )

    private val VM_DISK = Regex("""^(scsi|virtio|sata|ide|efidisk|tpmstate)\d+$""")
    private val CONTAINER_DISK = Regex("""^(rootfs|mp\d+)$""")
    private val VM_DEVICE = Regex("""^(scsi|ide|sata|virtio)\d+$""")
    private val NET = Regex("""^net\d+$""")
    private val EXTRA_NET = Regex("""^(net|ipconfig)[1-9]\d*$""")
    private val CLOUD_DISK = Regex("""^(ide|scsi|sata)\d+$""")
    private val BRIDGE = Regex("""(?:^|,)bridge=([^,]+)""")
    private val SIZE = Regex("""(?:^|,)size=(\d+(?:\.\d+)?)([KMGT])(?:,|$)""")
    private val UNITS = mapOf(
        "K" to 1024.0,
        "M" to 1_048_576.0,
        "G" to 1_073_741_824.0,
        "T" to 1_099_511_627_776.0,
    )
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991.0
    private const val LINKED_RESERVE = 1_048_576L

    fun parse(
        request: CloneRequest,
        raw: Any?,
        cloudInit: Boolean = false,
    ): CloneInspection {
        val data = raw as? Map<*, *> ?: throw invalid
        val selectedRaw = data["selected"] as? Map<*, *> ?: throw invalid
        val feature = data["feature"] as? Map<*, *> ?: throw invalid
        val permissions = data["permissions"] as? Map<*, *> ?: throw invalid
        val stores = data["stores"] as? Map<*, *> ?: throw invalid
        val nodes = data["nodes"] as? List<*> ?: throw invalid
        if (data["freeId"]?.toString() != request.newId.toString()) throw invalid

        val source = try {
            GuestConfiguration.parse(request.source, data["configuration"])
        } catch (_: ConnectionFailure) {
            throw invalid
        }
        val selected = stringMap(selectedRaw)
        if (source.locked ||
            (!request.full && !source.template) ||
            (request.source.kind == GuestKind.container &&
                source.current["status"] == "running" &&
                request.snapshot == null)
        ) {
            throw unsupportedSource
        }
        if (!truthy(feature["hasFeature"])) throw unsupportedCopy
        if (selected["snapstate"] != null ||
            nodes.none { nodeOnline(it, request.source.node) } ||
            nodes.none { nodeOnline(it, request.node) }
        ) {
            throw invalid
        }

        val sourcePermissions =
            (data["configuration"] as? Map<*, *>)?.get("permissions") as? Map<*, *>
                ?: throw invalid
        if (!granted(sourcePermissions, "/vms/${request.source.id}", "VM.Clone") ||
            !granted(permissions, "/vms/${request.newId}", "VM.Allocate") ||
            !granted(permissions, "/vms/${request.newId}", "VM.Config.Options") ||
            !granted(permissions, "/vms/${request.newId}", "VM.Audit") ||
            (cloudInit && !granted(
                permissions,
                "/vms/${request.newId}",
                "VM.Config.Cloudinit",
            ))
        ) {
            throw clonePermission
        }

        val disks = volumeDisks(request.source.kind, selected)
        val sizes = diskSizes(request.source.kind, selected)
        if (disks.isEmpty() || disks.keys.any { sizes[it] == null }) throw invalid
        if (cloudInit && !supportsCloudInit(request.source.kind, selected, source.template)) {
            throw unsupportedPreset
        }

        val storageIds = disks.values
            .mapTo(linkedSetOf()) { it.substringBefore(':') }
        selected.forEach { (key, value) ->
            if (key.matches(VM_DEVICE) && value is String) {
                val volume = value.substringBefore(',')
                if (volume != "none" && volume != "cdrom" && volume.contains(':')) {
                    storageIds.add(volume.substringBefore(':'))
                }
            }
            if (NET.matches(key)) {
                val bridge = BRIDGE.find(value.toString())?.groupValues?.get(1)
                if (bridge == null ||
                    !StorageTarget.validSegment(bridge) ||
                    !granted(permissions, "/sdn/zones/localnetwork/$bridge", "SDN.Use")
                ) {
                    throw bridgePermission
                }
            }
        }
        request.storage?.let(storageIds::add)

        val requiredBytes = sizes.values.fold(0L) { total, size ->
            if (size > Long.MAX_VALUE - total) throw invalid
            total + size
        }
        for (id in storageIds) {
            val store = stores[id] as? Map<*, *> ?: throw invalid
            val config = store["config"] as? Map<*, *> ?: throw invalid
            val from = store["sourceStatus"] as? Map<*, *> ?: throw invalid
            val to = store["targetStatus"] as? Map<*, *> ?: throw invalid
            if (!truthy(from["active"]) ||
                !truthy(to["active"]) ||
                !truthy(from["enabled"]) ||
                !truthy(to["enabled"]) ||
                (request.node != request.source.node && !truthy(config["shared"]))
            ) {
                throw sharedStorageRequired
            }
            val usedForDisks = if (request.full) {
                id == request.storage
            } else {
                disks.values.any { it.startsWith("$id:") }
            }
            if (usedForDisks) {
                val content = (to["content"] ?: config["content"])
                    .toString()
                    .split(',')
                val free = number(to["avail"])
                val required = if (request.full) requiredBytes else LINKED_RESERVE
                val requiredContent =
                    if (request.source.kind == GuestKind.vm) "images" else "rootdir"
                if (requiredContent !in content ||
                    free == null ||
                    !free.isFinite() ||
                    free < required ||
                    !granted(permissions, "/storage/$id", "Datastore.AllocateSpace")
                ) {
                    throw capacityRequired
                }
            }
        }
        return CloneInspection(
            source = source,
            selected = selected,
            disks = disks,
            sizes = sizes,
        )
    }

    /** Whether an inspection still matches the source and options that were reviewed. */
    fun unchanged(previous: CloneInspection, fresh: CloneInspection): Boolean =
        previous.source.digest == fresh.source.digest &&
            previous.source.name == fresh.source.name &&
            previous.source.current["status"] == fresh.source.current["status"] &&
            cloneValuesEqual(previous.disks, fresh.disks) &&
            cloneValuesEqual(previous.sizes, fresh.sizes) &&
            cloneValuesEqual(previous.selected, fresh.selected)

    /** Flutter's `CloneInspection.volumeDisks`: only real guest disks, not ISOs or cloud-init. */
    fun volumeDisks(kind: GuestKind, config: Map<String, Any?>): Map<String, String> {
        val result = linkedMapOf<String, String>()
        config.forEach { (key, value) ->
            if (!(if (kind == GuestKind.vm) VM_DISK.matches(key) else CONTAINER_DISK.matches(key))) {
                return@forEach
            }
            if (value !is String) throw invalid
            if (value.contains("media=cdrom") || value.contains("cloudinit")) return@forEach
            val volume = value.substringBefore(',')
            if (!volume.contains(':') ||
                !StorageTarget.validSegment(volume.substringBefore(':'))
            ) {
                throw unsupportedDisk
            }
            result[key] = volume
        }
        return result
    }

    /** Flutter's `CloneInspection.diskSizes`, requiring each copied disk's size. */
    fun diskSizes(kind: GuestKind, config: Map<String, Any?>): Map<String, Long> {
        val result = linkedMapOf<String, Long>()
        for (key in volumeDisks(kind, config).keys) {
            val match = SIZE.find(config[key].toString()) ?: continue
            val amount = match.groupValues[1].toDoubleOrNull() ?: throw invalid
            val unit = UNITS[match.groupValues[2]] ?: throw invalid
            val size = amount * unit
            if (!size.isFinite() || size <= 0.0 || size > MAX_SAFE_INTEGER) throw invalid
            result[key] = kotlin.math.ceil(size).toLong()
        }
        return result
    }

    /** Flutter's `supportsCloudInit`, against the selected snapshot config. */
    fun supportsCloudInit(
        kind: GuestKind,
        config: Map<String, Any?>,
        template: Boolean,
    ): Boolean {
        if (kind != GuestKind.vm || !template) return false
        if (config["ostype"] != "l26") return false
        val custom = config["cicustom"]
        if (custom != null && custom != "") return false
        if (config["net0"] !is String) return false
        if (config.keys.any { EXTRA_NET.matches(it) }) return false
        return config.entries.any {
            CLOUD_DISK.matches(it.key) && it.value.toString().contains("cloudinit")
        }
    }

    /** Proxmox permission rows use 1 and 0 for granted and denied; both are explicit. */
    fun granted(permissions: Map<*, *>, path: String, name: String): Boolean {
        val row = permissions[path] as? Map<*, *> ?: return false
        if (!row.containsKey(name)) return false
        return when (val value = row[name]) {
            is Boolean -> true
            is Number -> value.toDouble() == 0.0 || value.toDouble() == 1.0
            else -> false
        }
    }

    private fun nodeOnline(value: Any?, name: String): Boolean {
        val row = value as? Map<*, *> ?: return false
        return row["node"] == name && row["status"] == "online"
    }

    private fun stringMap(raw: Map<*, *>): Map<String, Any?> =
        raw.entries.associate { (key, value) ->
            (key as? String ?: throw invalid) to value
        }

    private fun truthy(value: Any?): Boolean = when (value) {
        is Boolean -> value
        is Number -> value.toDouble() == 1.0
        is String -> value == "1" || value == "true"
        else -> false
    }

    private fun number(value: Any?): Double? = when (value) {
        is Number -> value.toDouble()
        is String -> value.toDoubleOrNull()
        else -> null
    }
}
