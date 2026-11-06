package com.prady.proxmie.domain.changes

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem

/**
 * The two bounded first-wizard creation drafts, 1:1 with Flutter's
 * `ProvisioningParser`: a fixed field set, explicit non-start defaults, and no
 * privileged containers, host mounts, extra disks or automatic start.
 */
data class CreateGuestDraft(
    val kind: GuestKind,
    val vmid: Long,
    val name: String,
    /** `storage:template` for an LXC, `storage:iso` for a VM. */
    val media: String,
    val storage: String,
    val diskGiB: Int,
    val cores: Int,
    val memoryMiB: Int,
    val swapMiB: Int = 512,
    val bridge: String,
    val dhcp: Boolean = true,
    val cidr: String = "",
    val gateway: String = "",
    val nameserver: String = "",
    val password: String = "",
    val sshKeys: String = "",
    val osType: String = "l26",
) {

    /**
     * The exact POST body this reviewed draft would send. Every field is
     * checked here as well as at the transport boundary, so an invalid draft
     * never reaches a request.
     */
    fun payload(): Map<String, Any?> = when (kind) {
        GuestKind.container -> containerPayload()
        GuestKind.vm -> vmPayload()
    }

    /** Non-secret, ordered lines describing exactly what will be sent. */
    fun review(): List<String> {
        val body = payload()
        return buildList {
            add("${if (kind == GuestKind.vm) "VM" else "LXC"} ID · $vmid")
            add("Name · ${name.trim()}")
            add("${if (kind == GuestKind.vm) "Installer ISO" else "Template"} · $media")
            add("${if (kind == GuestKind.vm) "Disk" else "Root disk"} · $storage:${diskGiB} GiB")
            add("CPU · $cores core(s)")
            add("Memory · $memoryMiB MiB")
            if (kind == GuestKind.container) add("Swap · $swapMiB MiB")
            add("Network · ${body["net0"]}")
            if (kind == GuestKind.container && !dhcp) {
                add(
                    "Static address · ${cidr.trim()}" +
                        if (gateway.isBlank()) "" else " via ${gateway.trim()}",
                )
            }
            add(
                if (kind == GuestKind.container) {
                    "Unprivileged · yes (fixed)"
                } else {
                    "Firmware · SeaBIOS, disk then ISO boot order"
                },
            )
            add("Start after creation · no (fixed)")
            add("Start at boot · no (fixed)")
            if (kind == GuestKind.container && password.isNotEmpty()) {
                add("Root password · set for this request only (not shown, never stored)")
            }
        }
    }

    private fun containerPayload(): Map<String, Any?> {
        val host = name.trim()
        if (!validGuestId(vmid) ||
            !validHostname(host) ||
            !validVolumeId(media) ||
            !SEGMENT.matches(storage) ||
            diskGiB !in 1..4096 ||
            cores !in 1..128 ||
            memoryMiB !in 16..1048576 ||
            !validBridge(bridge)
        ) {
            throw invalidCreation
        }
        val network = buildList {
            add("name=eth0")
            add("bridge=$bridge")
            add(if (dhcp) "ip=dhcp" else "ip=${cidr.trim()}")
            if (!dhcp && gateway.isNotBlank()) add("gw=${gateway.trim()}")
        }
        return buildMap {
            put("vmid", vmid)
            put("hostname", host)
            put("ostemplate", media)
            put("storage", storage)
            put("rootfs", "$storage:$diskGiB")
            put("cores", cores)
            put("memory", memoryMiB)
            put("swap", swapMiB)
            put("net0", network.joinToString(","))
            if (nameserver.isNotBlank()) put("nameserver", nameserver.trim())
            if (password.isNotEmpty()) put("password", password)
            if (sshKeys.isNotBlank()) put("ssh-public-keys", sshKeys.trim())
            // Explicit, non-negotiable first-wizard defaults.
            put("unprivileged", 1)
            put("start", 0)
            put("onboot", 0)
        }
    }

    private fun vmPayload(): Map<String, Any?> {
        val guest = name.trim()
        if (!validGuestId(vmid) ||
            !validHostname(guest) ||
            media.isEmpty() ||
            media.length > 1024 ||
            CONTROL.containsMatchIn(media) ||
            !SEGMENT.matches(storage) ||
            diskGiB !in 1..4096 ||
            cores !in 1..128 ||
            memoryMiB !in 128..1048576 ||
            !validBridge(bridge) ||
            osType !in VM_TYPES
        ) {
            throw invalidCreation
        }
        return buildMap {
            put("vmid", vmid)
            put("name", guest)
            put("scsi0", "$storage:$diskGiB,format=raw")
            put("ide2", "$media,media=cdrom")
            put("scsihw", "virtio-scsi-pci")
            put("cores", cores)
            put("memory", memoryMiB)
            put("net0", "virtio,bridge=$bridge")
            put("ostype", osType)
            put("bios", "seabios")
            put("boot", "order=scsi0;ide2")
            put("start", 0)
            put("onboot", 0)
        }
    }

    private fun validGuestId(id: Long): Boolean = id in 100..999_999_999

    private fun validHostname(value: String): Boolean =
        value.isNotEmpty() && value.length <= 63 && HOSTNAME.matches(value)

    private fun validVolumeId(value: String): Boolean =
        value.length <= 1024 && value.contains(':') && !value.endsWith(':') &&
            !CONTROL.containsMatchIn(value)

    private fun validBridge(value: String): Boolean =
        value.isNotEmpty() && value.length <= 64 && SEGMENT.matches(value)

    private companion object {
        val SEGMENT = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]*$")
        val HOSTNAME = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?\$")
        val CONTROL = Regex("[\\x00-\\x1f\\x7f]")
        val VM_TYPES = setOf("l26", "l24", "other")
    }
}

/** The reference's single refusal for an invalid creation draft. */
val invalidCreation = ConnectionFailure(
    ConnectionProblem.response,
    "The server returned incomplete creation information. Re-read the server " +
        "details before continuing.",
)
