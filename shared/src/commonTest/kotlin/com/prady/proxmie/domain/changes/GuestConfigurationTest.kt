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
}
