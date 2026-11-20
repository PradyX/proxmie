package com.prady.proxmie.domain.changes

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val DIGEST = "a".repeat(40)
private val VM = GuestTarget("conn-1", "pve1", GuestKind.vm, 100)
private val LXC = GuestTarget("conn-1", "pve1", GuestKind.container, 101)

private fun payload(
    target: GuestTarget = VM,
    config: Map<String, Any?> = mapOf(
        "digest" to DIGEST,
        "name" to "web",
        "cores" to 4,
        "memory" to 4096,
        "tags" to "prod;web",
        "startup" to "order=1,up=30",
        "onboot" to 1,
        "scsi0" to "local-lvm:vm-100-disk-0,size=32G",
    ),
    current: Map<String, Any?> = mapOf(
        "vmid" to target.id,
        "status" to "stopped",
        "name" to "web",
    ),
    pending: List<Any?> = emptyList(),
    permissions: Map<String, Any?> = mapOf("VM.Config.Options" to 1, "VM.Config.CPU" to 1),
): Map<String, Any?> = mapOf(
    "configuration" to config,
    "pending" to pending,
    "current" to current,
    "permissions" to mapOf("/vms/${target.id}" to permissions),
)

class GuestConfigurationTest {
    @Test
    fun parsesTheReviewedFieldsAndDisks() {
        val parsed = GuestConfiguration.parse(
            VM,
            payload(
                config = mapOf(
                    "digest" to DIGEST,
                    "name" to "web",
                    "cores" to 4,
                    "memory" to 4096,
                    "tags" to "prod;web",
                    "startup" to "order=1,up=30",
                    "onboot" to 1,
                    "scsi0" to "local-lvm:vm-100-disk-0,size=32G",
                    "ide2" to "local:iso/installer.iso,media=cdrom",
                ),
            ),
        )
        assertEquals("web", parsed.name)
        assertEquals(4, parsed.cores)
        assertEquals(4096, parsed.memory)
        assertEquals("prod;web", parsed.tags)
        assertEquals("order=1,up=30", parsed.startup)
        assertTrue(parsed.onboot)
        assertEquals(32L * 1024 * 1024 * 1024, parsed.disks["scsi0"])
        assertFalse(parsed.disks.containsKey("ide2"))
        assertFalse(parsed.locked)
        assertFalse(parsed.template)
    }

    @Test
    fun pendingRowsAreVisibleAndTheDigestIsMandatory() {
        val parsed = GuestConfiguration.parse(
            VM,
            payload(
                pending = listOf(
                    mapOf("key" to "tags", "pending" to "next"),
                    mapOf("key" to "description", "delete" to 1),
                    mapOf("key" to "unrelated", "delete" to 0),
                ),
            ),
        )
        assertEquals(mapOf("tags" to "next", "description" to null), parsed.pending)

        val noDigest = payload(config = mapOf("name" to "web"))
        assertFailsWith<ConnectionFailure> { GuestConfiguration.parse(VM, noDigest) }
        assertEquals(ConnectionProblem.response, assertFailsWith<ConnectionFailure> {
            GuestConfiguration.parse(VM, noDigest)
        }.problem)
    }

    @Test
    fun editsReturnOnlyValidatedChangedFields() {
        val parsed = GuestConfiguration.parse(VM, payload())
        val changes = parsed.edits(
            mapOf(
                "name" to "web-2",
                "cores" to 4,
                "memory" to 8192,
                "tags" to "prod;web",
                "startup" to "order=2",
                "onboot" to true,
            ),
        )
        assertEquals(
            mapOf("name" to "web-2", "memory" to 8192, "startup" to "order=2"),
            changes,
        )
        assertTrue(parsed.edits(mapOf("cores" to 4, "onboot" to 1)).isEmpty())
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("unknown" to 1)) }
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("cores" to 0)) }
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("memory" to 127)) }
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("name" to "-bad")) }
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("tags" to "bad tag")) }
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("onboot" to 2)) }
    }

    @Test
    fun containersUseHostnameAndRejectVmName() {
        val parsed = GuestConfiguration.parse(
            LXC,
            payload(
                target = LXC,
                config = mapOf(
                    "digest" to DIGEST,
                    "hostname" to "tools",
                    "rootfs" to "local-lvm:subvol-101-disk-0,size=8G",
                ),
            ),
        )
        assertEquals("tools", parsed.name)
        assertEquals("hostname", parsed.nameKey)
        assertEquals(8L * 1024 * 1024 * 1024, parsed.disks["rootfs"])
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("name" to "tools-2")) }
        assertEquals("tools-2", parsed.edits(mapOf("hostname" to "tools-2"))["hostname"])
    }

    @Test
    fun growthMustBeLargerAndOnAPresentDisk() {
        val parsed = GuestConfiguration.parse(VM, payload())
        assertNull(parsed.growthProblem("scsi0", "40G"))
        assertNotNull(parsed.growthProblem("scsi0", "+8G"))
        assertNotNull(parsed.growthProblem("scsi0", "32G"))
        assertNotNull(parsed.growthProblem("scsi0", "16G"))
        assertNotNull(parsed.growthProblem("scsi0", "16385G"))
        assertNotNull(parsed.growthProblem("scsi1", "40G"))
        assertNotNull(parsed.growthProblem("scsi0", "40"))
        assertFailsWith<ConnectionFailure> { parsed.requireGrowth("scsi0", "16G") }
    }

    @Test
    fun permissionsAndLocksFailClosed() {
        val optionsOnly = GuestConfiguration.parse(
            VM,
            payload(permissions = mapOf("VM.Config.Options" to 1)),
        )
        assertFailsWith<ConnectionFailure> {
            optionsOnly.authorize(GuestChangeKind.edit, mapOf("digest" to DIGEST, "cores" to 2))
        }
        optionsOnly.authorize(
            GuestChangeKind.edit,
            mapOf("digest" to DIGEST, "tags" to "next"),
        )
        assertEquals(
            ConnectionProblem.permission,
            assertFailsWith<ConnectionFailure> {
                optionsOnly.authorize(
                    GuestChangeKind.grow,
                    mapOf("digest" to DIGEST, "disk" to "scsi0", "size" to "40G"),
                )
            }.problem,
        )

        val locked = GuestConfiguration.parse(
            VM,
            payload(config = mapOf("digest" to DIGEST, "lock" to "backup", "name" to "web")),
        )
        assertEquals(
            ConnectionProblem.unsupported,
            assertFailsWith<ConnectionFailure> {
                locked.authorize(GuestChangeKind.edit, mapOf("digest" to DIGEST, "tags" to "next"))
            }.problem,
        )
    }

    @Test
    fun cpuAndMemoryDepthComeFromOneValidatedTable() {
        val parsed = GuestConfiguration.parse(
            VM,
            payload(
                config = mapOf(
                    "digest" to DIGEST,
                    "name" to "web",
                    "cores" to 4,
                    "sockets" to 2,
                    "cpuunits" to 1024,
                    "cpulimit" to "0.5",
                    "memory" to 4096,
                    "balloon" to 1024,
                    "shares" to 1000,
                    "scsi0" to "local-lvm:vm-100-disk-0,size=32G",
                ),
            ),
        )
        assertEquals(2, parsed.sockets)
        assertEquals(1024, parsed.cpuunits)
        assertEquals(0.5, parsed.cpulimit)
        assertEquals(1024, parsed.balloon)
        assertEquals(1000, parsed.shares)

        assertEquals(
            mapOf("sockets" to 4, "cpulimit" to 2.25, "balloon" to 2048),
            parsed.edits(mapOf("sockets" to 4, "cpulimit" to "2.25", "balloon" to 2048)),
        )
        assertEquals(mapOf("vcpus" to 4), parsed.edits(mapOf("vcpus" to 4)))
        // Whole numbers only, bounds from the table, and the limits Proxmox applies
        // across two fields.
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("sockets" to 9)) }
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("cpulimit" to 129)) }
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("cpuunits" to 7)) }
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("vcpus" to 6)) }
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("balloon" to 8192)) }
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("memory" to 512)) }
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("cores" to "4.5")) }
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("swap" to 512)) }
    }

    @Test
    fun containersTakeSwapAndRejectVmOnlyCpuFields() {
        val parsed = GuestConfiguration.parse(
            LXC,
            payload(
                target = LXC,
                config = mapOf(
                    "digest" to DIGEST,
                    "hostname" to "tools",
                    "memory" to 512,
                    "swap" to 512,
                ),
                permissions = mapOf("VM.Config.Memory" to 1),
            ),
        )
        assertEquals(512, parsed.swap)
        assertEquals(mapOf("swap" to 1024), parsed.edits(mapOf("swap" to 1024)))
        assertEquals(mapOf("memory" to 16), parsed.edits(mapOf("memory" to 16)))
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("memory" to 15)) }
        assertFailsWith<ConnectionFailure> { parsed.edits(mapOf("sockets" to 2)) }

        parsed.authorize(GuestChangeKind.edit, mapOf("digest" to DIGEST, "swap" to 1024))
        assertFailsWith<ConnectionFailure> {
            parsed.authorize(GuestChangeKind.edit, mapOf("digest" to DIGEST, "cpuunits" to 512))
        }
    }

    @Test
    fun effectComesFromStatusAndTheHotplugSetting() {
        val stopped = GuestConfiguration.parse(VM, payload())
        assertEquals(HardwareEffect.restart, stopped.effectFor("cores"))

        val hot = GuestConfiguration.parse(
            VM,
            payload(
                config = mapOf("digest" to DIGEST, "name" to "web", "hotplug" to "cpu,memory"),
                current = mapOf("vmid" to VM.id, "status" to "running", "name" to "web"),
            ),
        )
        assertEquals(HardwareEffect.live, hot.effectFor("cores"))
        assertEquals(HardwareEffect.live, hot.effectFor("memory"))
        assertEquals(HardwareEffect.restart, hot.effectFor("sockets"))
        assertEquals(setOf("cpu", "memory"), hot.hotplug)

        val container = GuestConfiguration.parse(
            LXC,
            payload(
                target = LXC,
                config = mapOf("digest" to DIGEST, "hostname" to "tools", "memory" to 512),
                current = mapOf("vmid" to LXC.id, "status" to "running"),
            ),
        )
        assertEquals(HardwareEffect.live, container.effectFor("memory"))
    }
}
