package com.prady.proxmie.data.changes

import com.prady.proxmie.domain.changes.CloudInitPreset
import com.prady.proxmie.domain.changes.DnsOptions
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.changes.GuestConfiguration
import com.prady.proxmie.domain.changes.HardwareNumbers
import com.prady.proxmie.domain.changes.NetworkInterfaces
import com.prady.proxmie.domain.changes.taskType
import com.prady.proxmie.domain.changes.validCloneName
import com.prady.proxmie.domain.changes.validSnapshotName
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.storage.StorageTarget

/**
 * Validates every lifecycle change before it can reach a server, 1:1 in spirit
 * with Flutter's `guest_management_transport_io` checks.
 *
 * The rule is the same for all of them: the body must pin the configuration
 * digest that was read a moment earlier, carry only keys this change is allowed
 * to send, and name a snapshot, disk or storage the server will accept. If any
 * of that is missing the change is rejected locally and no request is made.
 */
object ChangeParser {
    val invalid = ConnectionFailure(
        ConnectionProblem.response,
        "This change was not sent: its details no longer match the server's. " +
            "Refresh the guest and review it again.",
    )

    /** Flutter's `reuseInvalid` copy, used for every clone-shape failure. */
    val cloneInvalid = CloneInspectionParser.invalid

    private val DIGEST = Regex("^[a-fA-F0-9]{40}$")
    private val CONTROL = Regex("""[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]""")
    private val DISK = Regex("""^((scsi|virtio|sata|ide)\d+|rootfs|mp\d+)$""")
    private val SIZE = Regex("""^\+?\d+(\.\d+)?[KMGT]?$""")
    private val NAME = Regex("""^[A-Za-z0-9][A-Za-z0-9_.-]{0,62}$""")
    private val TAG = Regex("""^[A-Za-z0-9_][A-Za-z0-9_.+-]{0,63}$""")
    private val CLONE_FORMAT = setOf("raw", "qcow2", "vmdk")
    private val STARTUP = Regex("""^order=\d{1,6}(?:,up=\d{1,6})?(?:,down=\d{1,6})?$""")
    private val HEX_PART = Regex("""^[A-Fa-f0-9]{8,16}$""")
    private val TEMPLATE = Regex("""^(/[^\s]+|[A-Za-z0-9._-]+:\S+)$""")

    /** Configuration keys this port can write. Anything else fails closed. */
    private val EDIT_KEYS = setOf(
        "digest", "delete", "onboot", "protection", "description", "tags", "startup",
        "name", "hostname", "nameserver", "searchdomain",
    ) + HardwareNumbers.all.map { it.key }

    private val CLONE_KEYS = setOf(
        "newid", "node", "name", "hostname", "description", "storage", "full", "target",
        "pool", "snapname", "format",
    )

    private val CLONE_CONFIG_KEYS = setOf("digest", "onboot", "delete") + CloudInitPreset.fields
    private val CLONE_DELETE_KEYS = setOf("cipassword", "nameserver", "searchdomain")

    private val PROVISION_KEYS = setOf(
        "vmid", "name", "hostname", "memory", "cores", "sockets", "ostemplate", "rootfs",
        "storage", "scsi0", "ide2", "net0", "net1", "ipconfig0", "sshkeys", "password",
        "description", "tags", "onboot", "unprivileged", "start", "features", "ostype",
        "arch", "bios", "boot", "scsihw", "machine", "pool", "swap", "disk", "ciuser",
        "cipassword", "searchdomain", "ssh-public-keys",
        "nameserver", "citype",
    )

    /** Rejects a change whose body a server must never receive. */
    fun validateBody(target: GuestTarget, kind: GuestChangeKind, body: Map<String, Any?>) {
        if (!target.valid || body.isEmpty()) throw invalid
        val digest = body["digest"] as? String
        if (digest == null || !DIGEST.matches(digest)) throw invalid
        when (kind) {
            GuestChangeKind.edit -> {
                if (body.keys.any {
                        it !in EDIT_KEYS && !NetworkInterfaces.slotPattern.matches(it)
                    }
                ) {
                    throw invalid
                }
                if (body.keys.none { it != "digest" }) throw invalid
                val nameKey = if (target.apiKind == "qemu") "name" else "hostname"
                if (body.containsKey("name") && nameKey != "name") throw invalid
                if (body.containsKey("hostname") && nameKey != "hostname") throw invalid
                body["delete"]?.let { raw ->
                    if (raw !is String) throw invalid
                    val slots = raw.split(',')
                    if (slots.isEmpty() || slots.size != slots.distinct().size) throw invalid
                    if (slots.any {
                            !NetworkInterfaces.slotPattern.matches(it) &&
                                it != "nameserver" && it != "searchdomain"
                        }
                    ) {
                        throw invalid
                    }
                }
                // DNS travels as the strings Proxmox stores; the editor and this
                // parser validate them with the same rules.
                body["nameserver"]?.let { names ->
                    if (names !is String || !DnsOptions.validServers(names)) throw invalid
                }
                body["searchdomain"]?.let { domain ->
                    if (domain !is String || !DnsOptions.validSearchDomain(domain)) throw invalid
                }
                // A NIC travels as the server's own netN string with the edited
                // components replaced, so the same validator guards it here.
                body.forEach { (key, value) ->
                    if (!NetworkInterfaces.slotPattern.matches(key)) return@forEach
                    if (value !is String || !NetworkInterfaces.valid(value, target.kind)) throw invalid
                }
                // Hardware bounds come from the same table the editor uses, so a
                // value the screen accepts cannot be refused here (or the reverse).
                body.forEach { (key, value) ->
                    if (key == "digest") return@forEach
                    val field = HardwareNumbers.forKey(key) ?: return@forEach
                    if (target.kind !in field.audience) throw invalid
                    HardwareNumbers.normalise(field, target.kind, value) ?: throw invalid
                }
                body[nameKey]?.let {
                    if (it !is String || !NAME.matches(it)) throw invalid
                }
                body["tags"]?.let {
                    if (it !is String || it.length > 1024) throw invalid
                    if (it.isNotEmpty() && !it.split(';').all { tag -> TAG.matches(tag) }) {
                        throw invalid
                    }
                }
                body["startup"]?.let {
                    if (it !is String || !STARTUP.matches(it)) throw invalid
                }
                body["onboot"]?.let { if (!isFlag(it)) throw invalid }
            }

            GuestChangeKind.grow -> {
                if (body.keys.any { it !in setOf("digest", "disk", "size") }) throw invalid
                val disk = body["disk"] as? String ?: throw invalid
                val size = body["size"] as? String ?: throw invalid
                if (!DISK.matches(disk) || !SIZE.matches(size)) throw invalid
            }

            GuestChangeKind.snapshot -> {
                if (body.keys.any { it !in setOf("snapname", "description", "vmstate", "digest") }) {
                    throw invalid
                }
                val name = body["snapname"] as? String ?: throw invalid
                if (!validSnapshotName(name)) throw invalid
                body["description"]?.let {
                    if (it !is String || it.length > 4096 || CONTROL.containsMatchIn(it)) throw invalid
                }
                body["vmstate"]?.let { if (!isFlag(it)) throw invalid }
            }

            GuestChangeKind.rollback -> {
                if (body.keys.any { it !in setOf("snapname", "start", "digest") }) throw invalid
                val name = body["snapname"] as? String ?: throw invalid
                if (!validSnapshotName(name)) throw invalid
                body["start"]?.let { if (!isFlag(it)) throw invalid }
            }

            GuestChangeKind.backup -> {
                if (body.keys.any {
                        it !in setOf("vmid", "storage", "mode", "compress", "remove", "notes", "digest")
                    }
                ) {
                    throw invalid
                }
                if (body["vmid"]?.toString() != target.id.toString()) throw invalid
                // Retaining the previous backup is the only mode this port sends.
                val remove = body["remove"] ?: 0
                if (!(remove == 0 || remove == "0" || remove == false)) throw invalid
                val storage = body["storage"] as? String ?: throw invalid
                if (!StorageTarget.validSegment(storage)) throw invalid
                if (body["mode"] !in setOf("snapshot", "suspend", "stop")) throw invalid
                if (body["compress"] !in setOf("zstd", "gzip", "lzo", "0")) throw invalid
                body["notes"]?.let {
                    if (it !is String || it.length > 4000 || CONTROL.containsMatchIn(it)) throw invalid
                }
            }
        }
    }

    /**
     * Mirrors Flutter's `CloneRequest.validate`: a new id, the per-kind name
     * key, an online-node segment, a full copy with storage or a linked copy
     * without storage/format, a ready snapshot name and a VM-only disk format.
     */
    fun validateClone(source: GuestTarget, body: Map<String, Any?>) {
        if (!source.valid || body.isEmpty()) throw cloneInvalid
        if (body.keys.any { it !in CLONE_KEYS }) throw cloneInvalid
        val id = (body["newid"] as? Number)?.toLong()
            ?: (body["newid"] as? String)?.toLongOrNull()
            ?: throw cloneInvalid
        if (id < 100 || id > 999_999_999L || id == source.id) throw cloneInvalid

        val node = when (val raw = body["target"] ?: body["node"]) {
            null -> source.node
            is String -> raw
            else -> throw cloneInvalid
        }
        if (!StorageTarget.validSegment(node)) throw cloneInvalid
        if (body.containsKey("node") && body["node"] != node) throw cloneInvalid

        val nameKey = if (source.kind == GuestKind.vm) "name" else "hostname"
        val otherNameKey = if (nameKey == "name") "hostname" else "name"
        if (body.containsKey(otherNameKey)) throw cloneInvalid
        val name = body[nameKey] as? String ?: throw cloneInvalid
        if (!validCloneName(name)) throw cloneInvalid

        val full = when (val raw = body["full"] ?: 1) {
            is Boolean -> raw
            1, "1" -> true
            0, "0" -> false
            else -> throw cloneInvalid
        }
        val storage = body["storage"]
        val format = body["format"]
        if (full) {
            if (storage !is String || !StorageTarget.validSegment(storage)) throw cloneInvalid
        } else if (storage != null || format != null) {
            throw cloneInvalid
        }
        if (format != null) {
            if (source.kind != GuestKind.vm || format !is String || format !in CLONE_FORMAT) {
                throw cloneInvalid
            }
        }
        body["snapname"]?.let {
            if (it !is String || !validSnapshotName(it)) throw cloneInvalid
        }
        body["description"]?.let {
            if (it !is String || it.length > 256 || CONTROL.containsMatchIn(it)) throw cloneInvalid
        }
    }

    /** Converts an already validated clone body into the typed inspection input. */
    fun cloneRequest(source: GuestTarget, body: Map<String, Any?>): com.prady.proxmie.domain.changes.CloneRequest {
        validateClone(source, body)
        val id = (body["newid"] as? Number)?.toLong()
            ?: (body["newid"] as String).toLong()
        val node = (body["target"] ?: body["node"]) as? String ?: source.node
        val full = when (val raw = body["full"] ?: 1) {
            is Boolean -> raw
            1, "1" -> true
            else -> false
        }
        val nameKey = if (source.kind == GuestKind.vm) "name" else "hostname"
        return com.prady.proxmie.domain.changes.CloneRequest(
            source = source,
            newId = id,
            name = body[nameKey] as String,
            node = node,
            full = full,
            storage = body["storage"] as? String,
            snapshot = body["snapname"] as? String,
            format = body["format"] as? String,
        )
    }

    /**
     * The post-clone configuration write is deliberately tiny: `onboot = 0`,
     * the selected preset fields, and deletion of inherited credentials or DNS
     * the preset does not replace. A non-VM or any other key fails closed.
     */
    fun validateCloneConfiguration(target: GuestTarget, body: Map<String, Any?>) {
        if (!target.valid || target.kind != GuestKind.vm || body.isEmpty()) throw invalid
        if (body.keys.any { it !in CLONE_CONFIG_KEYS }) throw invalid
        val digest = body["digest"] as? String ?: throw invalid
        if (!DIGEST.matches(digest)) throw invalid
        if (body["onboot"] != 0 && body["onboot"] != "0") throw invalid
        body["delete"]?.let { raw ->
            if (raw !is String) throw invalid
            val keys = raw.split(',').filter { it.isNotEmpty() }
            if (keys.isEmpty() || keys.size != keys.distinct().size ||
                keys.any { it !in CLONE_DELETE_KEYS }
            ) {
                throw invalid
            }
        }
        val cloud = body.filterKeys { it in CloudInitPreset.fields }.mapValues { (_, value) ->
            value as? String ?: throw invalid
        }
        if (cloud.isNotEmpty()) CloudInitPreset.validateConfiguration(cloud)
    }

    /** Builds the only configuration body a clone may receive. */
    fun cloneConfigurationBody(
        configuration: GuestConfiguration,
        cloudInit: Map<String, String>,
    ): Map<String, Any?> {
        val body = linkedMapOf<String, Any?>(
            "digest" to configuration.digest,
            "onboot" to 0,
        )
        body.putAll(cloudInit)
        val delete = CLONE_DELETE_KEYS.filter {
            it !in cloudInit && configuration.config[it] != null
        }
        if (delete.isNotEmpty()) body["delete"] = delete.joinToString(",")
        return body
    }

    /** Reads back the fields the clone write claims to have applied. */
    fun cloneConfigurationMatches(
        configuration: GuestConfiguration,
        cloudInit: Map<String, String>,
    ): Boolean {
        val onboot = configuration.config["onboot"]
        if (onboot != null && onboot != 0 && onboot != false && onboot != "0") return false
        if (configuration.pending.isNotEmpty()) return false
        cloudInit.forEach { (key, expected) ->
            val actual = when (key) {
                "sshkeys" -> CloudInitPreset.decodeComponent(
                    configuration.config[key]?.toString().orEmpty(),
                ).trim()
                "ipconfig0" -> configuration.config[key]?.toString().orEmpty()
                    .split(',').sorted().joinToString(",")
                else -> configuration.config[key]?.toString().orEmpty()
            }
            val wanted = when (key) {
                "sshkeys" -> CloudInitPreset.decodeComponent(expected).trim()
                "ipconfig0" -> expected.split(',').sorted().joinToString(",")
                else -> expected
            }
            if (actual != wanted) return false
        }
        if (cloudInit.isNotEmpty() && (configuration.config["cipassword"] != null ||
                (cloudInit["nameserver"] == null && configuration.config["nameserver"] != null) ||
                (cloudInit["searchdomain"] == null && configuration.config["searchdomain"] != null)
            )
        ) {
            return false
        }
        return true
    }

    /** Provisioning needs an id, a name, memory and a boot source or root disk. */
    fun validateProvision(node: String, kind: GuestKind, body: Map<String, Any?>) {
        if (!StorageTarget.validSegment(node) || body.isEmpty()) throw invalid
        if (body.keys.any { it !in PROVISION_KEYS }) throw invalid
        val id = (body["vmid"] as? Number)?.toLong()
            ?: (body["vmid"] as? String)?.toLongOrNull()
            ?: throw invalid
        if (id < 100 || id > 999_999_999L) throw invalid
        val name = (body["name"] ?: body["hostname"]) as? String ?: throw invalid
        if (!NAME.matches(name)) throw invalid
        val memory = (body["memory"] as? Number)?.toInt() ?: throw invalid
        if (memory < 16 || memory > 1_048_576) throw invalid
        body["cores"]?.let {
            val cores = (it as? Number)?.toInt() ?: throw invalid
            if (cores < 1 || cores > 128) throw invalid
        }
        body["nameserver"]?.let {
            val names = (it as? String)?.split(" ") ?: throw invalid
            if (names.isEmpty() || names.any { name -> !CloudInitPreset.ipv4Address(name) }) throw invalid
        }
        body["citype"]?.let { if (it != "nocloud") throw invalid }
        val bootSource = if (kind == GuestKind.vm) body["scsi0"] ?: body["ide2"] else body["rootfs"]
        if (bootSource !is String || bootSource.isEmpty()) throw invalid
        if (kind == GuestKind.container) {
            val template = body["ostemplate"] as? String ?: throw invalid
            if (!TEMPLATE.matches(template)) throw invalid
        }
    }

    /**
     * Merges a cloud-init preset into a provisioning body. The preset must belong
     * to the connection being provisioned on, it only fills keys the body does
     * not already carry, and a body that disagrees with the preset on a preset
     * key is refused — two identities are never silently mixed into one guest.
     */
    fun applyPreset(
        body: Map<String, Any?>,
        preset: CloudInitPreset,
        connectionId: String,
    ): Map<String, Any?> {
        if (preset.connectionId != connectionId) throw invalid
        val cloud = preset.configuration
        cloud.forEach { (key, value) ->
            val existing = body[key]
            if (existing != null && existing.toString() != value) throw invalid
        }
        return body + cloud.filterKeys { it !in body }
    }

    /**
     * Reads what the server says about a guest and returns the digest the change
     * must pin. Refuses a locked, templated or mismatched guest before any write.
     */
    fun preflight(
        value: Any?,
        target: GuestTarget,
        guestName: String,
        kind: GuestChangeKind,
    ): String {
        val data = value as? Map<*, *> ?: throw invalid
        val configuration = data["configuration"] as? Map<*, *> ?: throw invalid
        val current = data["current"] as? Map<*, *> ?: throw invalid
        val pending = data["pending"] as? List<*> ?: throw invalid
        val permissions = data["permissions"] as? Map<*, *> ?: throw invalid

        val digest = configuration["digest"] as? String ?: throw invalid
        if (!DIGEST.matches(digest)) throw invalid
        val vmid = (current["vmid"] as? Number)?.toLong()
        val declaredName = current["name"]
        val template = when (val raw = current["template"] ?: configuration["template"]) {
            is Boolean -> raw
            is Number -> raw.toDouble() == 1.0
            else -> false
        }
        val state = current["status"]
        if (vmid != target.id ||
            state !in setOf("running", "stopped") ||
            current["lock"] != null ||
            template ||
            (declaredName != null && declaredName != guestName)
        ) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "The VM or LXC changed, is locked, or is not in a state this change can touch. " +
                    "Refresh its details before continuing.",
            )
        }
        val granted = permissions["/vms/${target.id}"] as? Map<*, *>
        if (granted == null || granted.isEmpty()) {
            throw ConnectionFailure(
                ConnectionProblem.permission,
                "This sign-in cannot change this VM or LXC. Read-only access still works; the " +
                    "change needs the matching permission on this guest's path.",
            )
        }
        // A configuration write carries the user's reviewed body, so it can land
        // beside a change still waiting for the guest's next start — that is the
        // ordinary case for memory or cores on a running guest. Snapshot, rollback
        // and backup capture or restore a state that write has already moved, so
        // they still ask for the pending change to be settled first.
        if (kind != GuestChangeKind.edit && kind != GuestChangeKind.grow &&
            pending.any { row -> (row as? Map<*, *>)?.containsKey("pending") == true }
        ) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "This VM or LXC has a pending change that is not applied yet. Apply or discard it " +
                    "before starting another change.",
            )
        }
        return digest
    }

    /** `GET /cluster/nextid` returns a small string or number. */
    fun nextGuestId(value: Any?): Long {
        val id = when (value) {
            is Number -> value.toDouble().takeIf { it.isFinite() && it % 1.0 == 0.0 }
                ?.toLong()
            is String -> value.toLongOrNull()
            else -> null
        } ?: throw invalid
        if (id < 100 || id > 999_999_999L) throw invalid
        return id
    }

    /** Validates the task id a change returns, against the change that was sent. */
    fun taskId(value: Any?, target: GuestTarget, kind: GuestChangeKind): String {
        if (value !is String || value.length > 1024 || CONTROL.containsMatchIn(value)) throw invalid
        val parts = value.split(':')
        val shapeOk = parts.size == 9 &&
            parts[0] == "UPID" &&
            parts[1] == target.node &&
            parts[5] == kind.taskType(target) &&
            parts[6] == target.id.toString() &&
            parts[7].isNotEmpty() &&
            parts[8].isEmpty() &&
            parts.subList(2, 5).all { HEX_PART.matches(it) }
        if (!shapeOk) throw invalid
        return value
    }

    /** The task type Proxmox reports for a snapshot deletion, per guest kind. */
    fun snapshotDeleteTaskType(target: GuestTarget): String =
        if (target.apiKind == "qemu") "qmdelsnapshot" else "vzdelsnapshot"

    /**
     * Validates the task id a snapshot deletion returns. The type strings
     * come from Proxmox's own task tables (`qmdelsnapshot` for VMs,
     * `vzdelsnapshot` for LXCs); anything else is refused rather than tracked.
     */
    fun snapshotDeleteTaskId(value: Any?, target: GuestTarget): String {
        if (value !is String || value.length > 1024 || CONTROL.containsMatchIn(value)) throw invalid
        val parts = value.split(':')
        val shapeOk = parts.size == 9 &&
            parts[0] == "UPID" &&
            parts[1] == target.node &&
            parts[5] == snapshotDeleteTaskType(target) &&
            parts[6] == target.id.toString() &&
            parts[7].isNotEmpty() &&
            parts[8].isEmpty() &&
            parts.subList(2, 5).all { HEX_PART.matches(it) }
        if (!shapeOk) throw invalid
        return value
    }

    /** Maps a tracked deletion task to a phase. An unknown status is an error. */
    fun snapshotDeleteStatus(
        value: Any?,
        target: GuestTarget,
        taskId: String,
    ): OperationPhase {
        val map = value as? Map<*, *> ?: throw invalid
        val matches = map["upid"] == taskId &&
            map["node"] == target.node &&
            map["id"].toString() == target.id.toString() &&
            map["type"] == snapshotDeleteTaskType(target)
        if (!matches) throw invalid
        val exit = map["exitstatus"]
        return when (map["status"]) {
            "running" -> if (exit == null) OperationPhase.running else throw invalid
            "stopped" -> when {
                exit == "OK" -> OperationPhase.succeeded
                exit is String && exit.isNotEmpty() -> OperationPhase.failed
                else -> throw invalid
            }

            else -> throw invalid
        }
    }

    /** Maps a tracked change task to a phase. An unknown status is an error. */
    fun taskStatus(
        value: Any?,
        target: GuestTarget,
        kind: GuestChangeKind,
        taskId: String,
    ): OperationPhase {
        val map = value as? Map<*, *> ?: throw invalid
        val matches = map["upid"] == taskId &&
            map["node"] == target.node &&
            map["id"].toString() == target.id.toString() &&
            map["type"] == kind.taskType(target)
        if (!matches) throw invalid
        val exit = map["exitstatus"]
        return when (map["status"]) {
            "running" -> if (exit == null) OperationPhase.running else throw invalid
            "stopped" -> when {
                exit == "OK" -> OperationPhase.succeeded
                exit is String && exit.isNotEmpty() -> OperationPhase.failed
                else -> throw invalid
            }

            else -> throw invalid
        }
    }

    private fun isFlag(value: Any?): Boolean =
        value == 0 || value == 1 || value == "0" || value == "1" || value is Boolean
}
