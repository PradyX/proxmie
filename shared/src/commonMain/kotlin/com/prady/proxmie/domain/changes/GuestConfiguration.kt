package com.prady.proxmie.domain.changes

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.GuestTarget

/**
 * A guest configuration read before an edit or disk growth. The digest pins the
 * exact configuration the user reviewed; the server rejects a write prepared
 * against any other read. Only the fields Proxmie can safely edit are exposed.
 */
class GuestConfiguration private constructor(
    val target: GuestTarget,
    val config: Map<String, Any?>,
    val current: Map<String, Any?>,
    val pending: Map<String, Any?>,
    val permissions: Set<String>,
) {
    val nameKey: String
        get() = if (target.kind == GuestKind.vm) "name" else "hostname"

    val name: String
        get() = config[nameKey]?.toString()?.takeIf { it.isNotBlank() }
            ?: current["name"]?.toString()?.takeIf { it.isNotBlank() }
            ?: target.id.toString()

    val digest: String get() = config["digest"] as String

    val locked: Boolean
        get() = config["lock"] != null || current["lock"] != null

    val template: Boolean
        get() = flag(config["template"]) == true || flag(current["template"]) == true

    val cores: Int? get() = number(config["cores"])?.toInt()
    val sockets: Int? get() = number(config["sockets"])?.toInt()
    val vcpus: Int? get() = number(config["vcpus"])?.toInt()
    val cpuunits: Int? get() = number(config["cpuunits"])?.toInt()
    val cpulimit: Double? get() = number(config["cpulimit"])
    val memory: Int? get() = number(config["memory"])?.toInt()
    val balloon: Int? get() = number(config["balloon"])?.toInt()
    val shares: Int? get() = number(config["shares"])?.toInt()
    val swap: Int? get() = number(config["swap"])?.toInt()
    val tags: String get() = config["tags"]?.toString().orEmpty()

    /** The resolver list, as an LXC or a cloud-init VM stores it. */
    val nameserver: String get() = config["nameserver"]?.toString()?.trim().orEmpty()

    /** The DNS search domain, as an LXC or a cloud-init VM stores it. */
    val searchdomain: String get() = config["searchdomain"]?.toString()?.trim().orEmpty()

    /**
     * A VM only takes `nameserver`/`searchdomain` through cloud-init, so the
     * section offers those fields when a cloud-init drive is attached.
     */
    val cloudInit: Boolean
        get() = target.kind == GuestKind.vm && config.entries.any { (key, value) ->
            CLOUD_DISK.matches(key) && value.toString().contains("cloudinit")
        }
    val startup: String get() = config["startup"]?.toString().orEmpty()
    val onboot: Boolean get() = flag(config["onboot"]) == true

    val running: Boolean get() = current["status"] == "running"

    /** Proxmox's own default when the key is absent: network, disk and USB. */
    val hotplug: Set<String>
        get() = (config["hotplug"]?.toString() ?: DEFAULT_HOTPLUG)
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    /** When a write to [key] reaches the guest, from what the server reports. */
    fun effectFor(key: String): HardwareEffect {
        val field = HardwareNumbers.forKey(key) ?: return HardwareEffect.restart
        return HardwareNumbers.effect(field, target.kind, running, hotplug)
    }

    /**
     * Flutter only offers a preset for a Linux VM template with one NIC and a
     * single cloud-init drive. The destination check passes [templateRequired]
     * because a clone is no longer a template once Proxmox creates it.
     */
    fun supportsCloudInit(templateRequired: Boolean = template): Boolean {
        if (target.kind != GuestKind.vm || !templateRequired) return false
        if (config["ostype"] != "l26") return false
        val custom = config["cicustom"]
        if (custom != null && custom != "") return false
        if (config["net0"] !is String) return false
        if (config.keys.any { EXTRA_NET.matches(it) }) return false
        return config.entries.any { (key, value) ->
            CLOUD_DISK.matches(key) && value.toString().contains("cloudinit")
        }
    }

    /** The guest's network interfaces, in slot order. */
    val network: List<NetworkInterface>
        get() = NetworkInterfaces.parse(config, target.kind)

    /** The lowest `netN` slot a new interface can take, or null when all are used. */
    val freeNetworkSlot: String?
        get() = NetworkInterfaces.lowestFreeSlot(config)

    /** When a NIC write reaches this guest, from what the server reports. */
    val networkEffect: HardwareEffect
        get() = NetworkInterfaces.effect(target.kind, running, hotplug)

    /** Bytes per disk, parsed from the server's size=... component. */
    val disks: Map<String, Long>
        get() {
            val result = linkedMapOf<String, Long>()
            config.forEach { (key, raw) ->
                val matches = when (target.kind) {
                    GuestKind.vm -> VM_DISK.matches(key)
                    GuestKind.container -> CONTAINER_DISK.matches(key)
                }
                if (!matches) return@forEach
                val value = raw as? String ?: return@forEach
                if (value.contains("media=cdrom") || value.contains("cloudinit")) return@forEach
                if (!value.substringBefore(',').contains(':')) return@forEach
                val match = SIZE_IN_CONFIG.find(value) ?: return@forEach
                val amount = match.groupValues[1].toDoubleOrNull() ?: return@forEach
                val unit = UNIT_BYTES[match.groupValues[2]] ?: return@forEach
                val bytes = (amount * unit).toLong()
                if (bytes > 0) result[key] = bytes
            }
            return result
        }

    /**
     * Returns only changed, validated fields. Choosing the wrong name key for
     * the guest kind, or a field this port cannot write, fails closed.
     */
    fun edits(desired: Map<String, Any?>): Map<String, Any?> {
        if (desired.isEmpty()) return emptyMap()
        val changes = linkedMapOf<String, Any?>()
        desired.forEach { (key, value) ->
            if (key !in EDITABLE && !NetworkInterfaces.slotPattern.matches(key) && key != "delete") {
                throw invalid
            }
            if (key == "name" && nameKey != "name") throw invalid
            if (key == "hostname" && nameKey != "hostname") throw invalid
            val field = HardwareNumbers.forKey(key)
            val normalized: Any = if (field != null) {
                if (target.kind !in field.audience) throw invalid
                val checked = HardwareNumbers.normalise(field, target.kind, value) ?: throw invalid
                // Bounds Proxmox applies across two fields: a vCPU count over the
                // core count, and a balloon above the memory it borrows from. The
                // values set by this same edit win over the ones already stored.
                when (key) {
                    "vcpus" -> {
                        val limit = (changes["cores"] as? Number)?.toInt() ?: cores ?: throw invalid
                        if ((checked as Int) > limit) throw invalid
                    }
                    "balloon" -> {
                        val limit = (changes["memory"] as? Number)?.toInt() ?: memory ?: throw invalid
                        if ((checked as Int) > limit) throw invalid
                    }
                    "memory" -> {
                        val floor = (changes["balloon"] as? Number)?.toInt() ?: balloon ?: 0
                        if ((checked as Int) < floor) throw invalid
                    }
                }
                checked
            } else when {
                NetworkInterfaces.slotPattern.matches(key) -> {
                    // A NIC is written whole: the screen hands back the server's
                    // own string with only the edited components replaced, so
                    // its MAC, static address and device type survive.
                    if (value !is String || !NetworkInterfaces.valid(value, target.kind)) throw invalid
                    value
                }
                key == "delete" -> {
                    if (value !is String) throw invalid
                    val slots = value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    if (slots.isEmpty() || slots.size != slots.distinct().size) throw invalid
                    slots.forEach { slot ->
                        val removable = NetworkInterfaces.slotPattern.matches(slot) ||
                            slot == "nameserver" ||
                            slot == "searchdomain"
                        if (!removable || config[slot] == null) throw invalid
                    }
                    slots.joinToString(",")
                }
                key == "nameserver" -> {
                    if (value !is String || !DnsOptions.validServers(value)) throw invalid
                    DnsOptions.normaliseServers(value)
                }
                key == "searchdomain" -> {
                    if (value !is String || !DnsOptions.validSearchDomain(value)) throw invalid
                    DnsOptions.normaliseSearchDomain(value)
                }
                key == "name" || key == "hostname" -> {
                    if (value !is String || !NAME.matches(value)) throw invalid
                    value
                }
                key == "tags" -> {
                    if (value !is String || value.length > 1024) throw invalid
                    if (value.isNotEmpty() && !value.split(';').all { TAG.matches(it) }) {
                        throw invalid
                    }
                    value
                }
                key == "startup" -> {
                    if (value !is String || !STARTUP.matches(value)) throw invalid
                    value
                }
                key == "onboot" -> if (flag(value) == true) 1 else {
                    if (flag(value) == false) 0 else throw invalid
                }
                else -> throw invalid
            }
            val previous = config[key] ?: if (key == "onboot") 0 else ""
            if (previous.toString() != normalized.toString()) changes[key] = normalized
        }
        return changes
    }

    /**
     * Refuses locked/templated guests and enforces the exact Proxmox permission
     * for each edited key before anything is sent.
     */
    fun authorize(kind: GuestChangeKind, body: Map<String, Any?>) {
        if (locked || template) {
            throw ConnectionFailure(
                ConnectionProblem.unsupported,
                "Locked guests and templates cannot be edited here.",
            )
        }
                    val required = when (kind) {
            GuestChangeKind.edit -> body.keys
                .filter { it != "digest" }
                .map { key ->
                    when {
                        key == "delete" || NetworkInterfaces.slotPattern.matches(key) ->
                            "VM.Config.Network"
                        else -> HardwareNumbers.forKey(key)?.permission ?: "VM.Config.Options"
                    }
                }
                .toSet()
            GuestChangeKind.grow -> setOf("VM.Config.Disk")
            GuestChangeKind.snapshot -> setOf("VM.Snapshot")
            GuestChangeKind.rollback -> emptySet()
            GuestChangeKind.backup -> setOf("VM.Backup")
        }
        if (kind == GuestChangeKind.rollback &&
            "VM.Snapshot" !in permissions &&
            "VM.Snapshot.Rollback" !in permissions
        ) {
            throw permissionFailure()
        }
        if (!permissions.containsAll(required)) throw permissionFailure()
    }

    /**
     * Validates a requested total disk size against the live configuration.
     * Growth is an absolute GiB total, never an increment, and Proxmox cannot
     * shrink a disk. Returns a user-facing problem, or null when valid.
     */
    fun growthProblem(disk: String, size: String): String? {
        val currentBytes = disks[disk] ?: return "Choose a disk that is still present on this guest."
        val match = Regex("""^(\d{1,5})G$""").matchEntire(size)
            ?: return "Choose a supported disk and a larger total size in GiB. " +
                "Disk shrinking is unavailable."
        val gib = match.groupValues[1].toLongOrNull()
            ?: return "Choose a supported disk and a larger total size in GiB. " +
                "Disk shrinking is unavailable."
        val targetBytes = gib * 1_073_741_824L
        if (targetBytes <= currentBytes || gib > MAX_DISK_GIB) {
            return "Choose a supported disk and a larger total size in GiB. " +
                "Disk shrinking is unavailable."
        }
        return null
    }

    fun requireGrowth(disk: String, size: String) {
        growthProblem(disk, size)?.let {
            throw ConnectionFailure(ConnectionProblem.unsupported, it)
        }
    }

    companion object {
        val invalid = ConnectionFailure(
            ConnectionProblem.response,
            "Guest information changed or is incomplete. Refresh and review the guest again.",
        )

        /** A readable body that belongs to a different guest id is a mismatch, not an unreadable read. */
        val targetMismatch = ConnectionFailure(
            ConnectionProblem.response,
            "Guest information changed or is incomplete. Refresh and review the guest again.",
        )

        private val DIGEST = Regex("^[a-fA-F0-9]{40}$")
        private val VM_DISK = Regex("""^(scsi|virtio|sata|ide)\d+$""")
        private val CLOUD_DISK = Regex("""^(ide|scsi|sata)\d+$""")
        private val EXTRA_NET = Regex("""^(net|ipconfig)[1-9]\d*$""")
        private val CONTAINER_DISK = Regex("""^(rootfs|mp\d+)$""")
        private val SIZE_IN_CONFIG = Regex("""(?:^|,)size=(\d+(?:\.\d+)?)([KMGT])(?:,|$)""")
        private val UNIT_BYTES = mapOf(
            "K" to 1024.0,
            "M" to 1_048_576.0,
            "G" to 1_073_741_824.0,
            "T" to 1_099_511_627_776.0,
        )
        private val NAME = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]{0,62}$")
        private val TAG = Regex("^[A-Za-z0-9_][A-Za-z0-9_.+-]{0,63}$")
        private val STARTUP = Regex("^order=\\d{1,6}(?:,up=\\d{1,6})?(?:,down=\\d{1,6})?$")
        private val EDITABLE =
            HardwareNumbers.all.mapTo(linkedSetOf()) { it.key } +
                setOf("name", "hostname", "tags", "startup", "onboot", "nameserver", "searchdomain")
        private const val DEFAULT_HOTPLUG = "network,disk,usb"
        private const val MAX_DISK_GIB = 16_384L

        fun parse(target: GuestTarget, data: Any?): GuestConfiguration {
            val payload = data as? Map<*, *> ?: throw invalid
            val rawConfig = payload["configuration"] as? Map<*, *> ?: throw invalid
            val rawCurrent = payload["current"] as? Map<*, *> ?: throw invalid
            val rawPending = payload["pending"] as? List<*> ?: throw invalid
            val rawPermissions = payload["permissions"] as? Map<*, *> ?: throw invalid

            val config = stringMap(rawConfig)
            val current = stringMap(rawCurrent)
            val digest = config["digest"] as? String ?: throw invalid
            if (!DIGEST.matches(digest)) throw invalid
            if ((current["vmid"] as? Number)?.toLong() != target.id) throw targetMismatch
            if (current["status"] !in setOf("running", "stopped")) throw invalid

            val granted = rawPermissions["/vms/${target.id}"] as? Map<*, *> ?: throw invalid
            val permissions = granted.keys.map {
                it as? String ?: throw invalid
            }.toSet()

            val pending = linkedMapOf<String, Any?>()
            rawPending.forEach { raw ->
                val row = raw as? Map<*, *> ?: throw invalid
                val key = row["key"] as? String ?: throw invalid
                if (row.containsKey("pending")) {
                    pending[key] = row["pending"]
                } else if (flag(row["delete"]) == true) {
                    pending[key] = null
                }
            }

            return GuestConfiguration(
                target = target,
                config = config,
                current = current,
                pending = pending,
                permissions = permissions,
            )
        }

        private fun stringMap(raw: Map<*, *>): Map<String, Any?> =
            raw.entries.associate { (key, value) ->
                (key as? String ?: throw invalid) to value
            }

        private fun permissionFailure() = ConnectionFailure(
            ConnectionProblem.permission,
            "The guest configuration permission for these fields is missing. " +
                "Proxmie does not request broader access.",
        )

        private fun number(value: Any?): Double? = when (value) {
            is Number -> value.toDouble()
            is String -> value.toDoubleOrNull()
            else -> null
        }

        private fun flag(value: Any?): Boolean? = when (value) {
            is Boolean -> value
            is Number -> when (value.toDouble()) {
                1.0 -> true
                0.0 -> false
                else -> null
            }
            is String -> when (value) {
                "1" -> true
                "0" -> false
                else -> null
            }
            else -> null
        }

        private fun integer(value: Any?, min: Int, max: Int): Int {
            val number = number(value) ?: throw invalid
            val result = number.toInt()
            if (result.toDouble() != number || result !in min..max) throw invalid
            return result
        }

    }
}
