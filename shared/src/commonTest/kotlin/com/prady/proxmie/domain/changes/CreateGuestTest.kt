package com.prady.proxmie.domain.changes

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun lxc(
    vmid: Long = 120,
    name: String = "new-guest",
    media: String = "local:vztmpl/debian-12-standard_12.0-1_amd64.tar.zst",
    storage: String = "local-lvm",
    disk: Int = 8,
    cores: Int = 1,
    memory: Int = 1024,
    swap: Int = 512,
    bridge: String = "vmbr0",
    dhcp: Boolean = true,
    cidr: String = "",
    gateway: String = "",
    nameserver: String = "",
    password: String = "",
    sshKeys: String = "",
) = CreateGuestDraft(
    kind = GuestKind.container,
    vmid = vmid,
    name = name,
    media = media,
    storage = storage,
    diskGiB = disk,
    cores = cores,
    memoryMiB = memory,
    swapMiB = swap,
    bridge = bridge,
    dhcp = dhcp,
    cidr = cidr,
    gateway = gateway,
    nameserver = nameserver,
    password = password,
    sshKeys = sshKeys,
)

private fun vm(
    vmid: Long = 121,
    name: String = "new-vm",
    media: String = "local:iso/debian-12-netinst.iso",
    storage: String = "local-lvm",
    disk: Int = 8,
    cores: Int = 2,
    memory: Int = 2048,
    bridge: String = "vmbr0",
    osType: String = "l26",
) = CreateGuestDraft(
    kind = GuestKind.vm,
    vmid = vmid,
    name = name,
    media = media,
    storage = storage,
    diskGiB = disk,
    cores = cores,
    memoryMiB = memory,
    swapMiB = 0,
    bridge = bridge,
    osType = osType,
)

class CreateGuestTest {

    @Test
    fun lxcCreationIsUnprivilegedAndNeverStartsOnItsOwn() {
        val body = lxc().payload()
        assertEquals(120L, body["vmid"])
        assertEquals("new-guest", body["hostname"])
        assertEquals("local:vztmpl/debian-12-standard_12.0-1_amd64.tar.zst", body["ostemplate"])
        assertEquals("local-lvm", body["storage"])
        assertEquals("local-lvm:8", body["rootfs"])
        assertEquals(1, body["cores"])
        assertEquals(1024, body["memory"])
        assertEquals(512, body["swap"])
        assertEquals("name=eth0,bridge=vmbr0,ip=dhcp", body["net0"])
        assertEquals(1, body["unprivileged"])
        assertEquals(0, body["start"])
        assertEquals(0, body["onboot"])
        assertFalse(body.containsKey("password"))
        assertFalse(body.containsKey("ssh-public-keys"))
        assertFalse(body.containsKey("nameserver"))
    }

    @Test
    fun aStaticContainerAddressKeepsItsGatewayAndOptionalIdentity() {
        val body = lxc(
            dhcp = false,
            cidr = "10.0.0.5/24",
            gateway = "10.0.0.1",
            nameserver = "1.1.1.1",
            password = "synthetic",
            sshKeys = "ssh-ed25519 AAAA fixture",
        ).payload()
        assertEquals("name=eth0,bridge=vmbr0,ip=10.0.0.5/24,gw=10.0.0.1", body["net0"])
        assertEquals("1.1.1.1", body["nameserver"])
        assertEquals("synthetic", body["password"])
        assertEquals("ssh-ed25519 AAAA fixture", body["ssh-public-keys"])
    }

    @Test
    fun aVmBootsTheReviewedDiskThenIsoAndStaysStopped() {
        val body = vm().payload()
        assertEquals(121L, body["vmid"])
        assertEquals("new-vm", body["name"])
        assertEquals("local-lvm:8,format=raw", body["scsi0"])
        assertEquals("local:iso/debian-12-netinst.iso,media=cdrom", body["ide2"])
        assertEquals("virtio-scsi-pci", body["scsihw"])
        assertEquals("virtio,bridge=vmbr0", body["net0"])
        assertEquals("l26", body["ostype"])
        assertEquals("seabios", body["bios"])
        assertEquals("order=scsi0;ide2", body["boot"])
        assertEquals(0, body["start"])
        assertEquals(0, body["onboot"])
        assertFalse(body.containsKey("swap"))
    }

    @Test
    fun rejectedDraftsNeverBecomeAPayload() {
        val invalid = listOf(
            lxc(vmid = 99),
            lxc(vmid = 1_000_000_000),
            lxc(name = "-bad"),
            lxc(name = ""),
            lxc(name = "a".repeat(64)),
            lxc(media = ""),
            lxc(media = "local-lvm"),
            lxc(media = "local-lvm:"),
            lxc(storage = "-lvm"),
            lxc(disk = 0),
            lxc(disk = 4097),
            lxc(cores = 0),
            lxc(cores = 129),
            lxc(memory = 15),
            lxc(bridge = ""),
            lxc(bridge = "vm br0"),
            vm(media = ""),
            vm(memory = 127),
            vm(osType = "win11"),
            vm(storage = "local lvm"),
        )
        for (draft in invalid) {
            assertFailsWith<ConnectionFailure> { draft.payload() }
        }
    }

    @Test
    fun theReviewNamesEveryNonSecretChoice() {
        val lines = lxc(dhcp = false, cidr = "10.0.0.5/24", gateway = "10.0.0.1", password = "x")
            .review()
        assertTrue(lines.any { it.contains("Unprivileged · yes (fixed)") })
        assertTrue(lines.any { it.contains("Start after creation · no (fixed)") })
        assertTrue(lines.any { it.contains("Static address · 10.0.0.5/24 via 10.0.0.1") })
        assertTrue(lines.any { it.contains("Root password · set for this request only") })
        assertTrue(lines.none { it.contains("x\n") })
    }
}
