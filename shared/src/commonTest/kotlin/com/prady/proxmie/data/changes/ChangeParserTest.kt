package com.prady.proxmie.data.changes

import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.changes.defaultCloneName
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant

/**
 * Every lifecycle change is validated locally before it can reach a server:
 * a missing digest, an unexpected key or a body that disagrees with the live
 * guest must fail closed.
 */
class ChangeParserTest {

    private val target = GuestTarget("conn-1", "pve1", GuestKind.vm, 100)
    private val digest = "a".repeat(40)
    private val taskId = "UPID:pve1:0000ABCD:00000001:00000002:qmsnapshot:100:root@pam:"

    private fun body(vararg pairs: Pair<String, Any?>): Map<String, Any?> =
        buildMap {
            put("digest", digest)
            pairs.forEach { (key, value) -> put(key, value) }
        }

    /**
     * The transport mirror must accept exactly the hardware values the editor's
     * table accepts: a bound stated twice is a bound that can drift.
     */
    @Test
    fun hardwareBoundsMatchTheEditorTable() {
        ChangeParser.validateBody(
            target,
            GuestChangeKind.edit,
            body(
                "sockets" to 2,
                "vcpus" to 2,
                "cpuunits" to 1024,
                "cpulimit" to "1.5",
                "balloon" to 1024,
                "shares" to 1000,
            ),
        )
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(target, GuestChangeKind.edit, body("sockets" to 9))
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(target, GuestChangeKind.edit, body("cpuunits" to 7))
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(target, GuestChangeKind.edit, body("swap" to 512))
        }
        val container = GuestTarget("conn-1", "pve1", GuestKind.container, 101)
        ChangeParser.validateBody(container, GuestChangeKind.edit, body("swap" to 512))
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(container, GuestChangeKind.edit, body("memory" to 15))
        }
    }

    @Test
    fun aChangeWithoutTheReviewedDigestIsRefused() {
        val failure = assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(target, GuestChangeKind.snapshot, mapOf("snapname" to "before"))
        }
        assertEquals(ChangeParser.invalid.message, failure.message)
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(target, GuestChangeKind.snapshot, body("snapname" to "before", "digest" to "short"))
        }
    }

    @Test
    fun snapshotAcceptsOnlyItsOwnKeysAndAUsableName() {
        ChangeParser.validateBody(
            target,
            GuestChangeKind.snapshot,
            body("snapname" to "before-upgrade", "description" to "pre 9.1", "vmstate" to 1),
        )
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(target, GuestChangeKind.snapshot, body("snapname" to "before", "force" to 1))
        }
    }

    @Test
    fun rollbackNeedsARealSnapshotName() {
        ChangeParser.validateBody(target, GuestChangeKind.rollback, body("snapname" to "before", "start" to 1))
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(target, GuestChangeKind.rollback, body("snapname" to "current"))
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(target, GuestChangeKind.rollback, body("snapname" to "before", "force" to 1))
        }
    }

    @Test
    fun backupMustNameThisGuestAndASupportedDestination() {
        ChangeParser.validateBody(
            target,
            GuestChangeKind.backup,
            body(
                "vmid" to "100",
                "storage" to "backup-store",
                "mode" to "snapshot",
                "compress" to "zstd",
                "remove" to 0,
            ),
        )
        // Wrong guest id: a backup for another VM must never be sent from here.
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(
                target,
                GuestChangeKind.backup,
                body("vmid" to "101", "storage" to "backup-store", "mode" to "snapshot", "compress" to "zstd"),
            )
        }
        // Removing the previous backup is a destructive choice this port does not make.
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(
                target,
                GuestChangeKind.backup,
                body(
                    "vmid" to "100", "storage" to "backup-store", "mode" to "snapshot",
                    "compress" to "zstd", "remove" to 1,
                ),
            )
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(
                target,
                GuestChangeKind.backup,
                body("vmid" to "100", "storage" to "backup-store", "mode" to "live", "compress" to "zstd"),
            )
        }
    }

    @Test
    fun growNeedsADiskAndASizeAndNothingElse() {
        ChangeParser.validateBody(target, GuestChangeKind.grow, body("disk" to "scsi0", "size" to "+5G"))
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(target, GuestChangeKind.grow, body("disk" to "cdrom", "size" to "+5G"))
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(target, GuestChangeKind.grow, body("disk" to "scsi0", "size" to "big"))
        }
    }

    @Test
    fun editRejectsKeysThisPortCannotWrite() {
        ChangeParser.validateBody(target, GuestChangeKind.edit, body("memory" to 2048, "cores" to 2))
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(target, GuestChangeKind.edit, body("hookscript" to "local:snippets/x.sh"))
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(target, GuestChangeKind.edit, body())
        }
    }

    @Test
    fun theTaskReceiptMustMatchTheChangeThatWasSent() {
        assertEquals(taskId, ChangeParser.taskId(taskId, target, GuestChangeKind.snapshot))
        assertFailsWith<ConnectionFailure> {
            // A power-action task is not a snapshot task.
            ChangeParser.taskId(
                "UPID:pve1:0000ABCD:00000001:00000002:qmstart:100:root@pam:",
                target,
                GuestChangeKind.snapshot,
            )
        }
        assertFailsWith<ConnectionFailure> { ChangeParser.taskId("not-a-task", target, GuestChangeKind.snapshot) }
    }

    @Test
    fun trackingMapsRunningSucceededAndFailed() {
        fun status(value: Any?, exit: String?) = mapOf(
            "upid" to taskId, "node" to "pve1", "id" to 100, "type" to "qmsnapshot",
            "status" to value, "exitstatus" to exit,
        )
        assertEquals(
            OperationPhase.running,
            ChangeParser.taskStatus(status("running", null), target, GuestChangeKind.snapshot, taskId),
        )
        assertEquals(
            OperationPhase.succeeded,
            ChangeParser.taskStatus(status("stopped", "OK"), target, GuestChangeKind.snapshot, taskId),
        )
        assertEquals(
            OperationPhase.failed,
            ChangeParser.taskStatus(status("stopped", "snapshot failed"), target, GuestChangeKind.snapshot, taskId),
        )
        assertFailsWith<ConnectionFailure> {
            ChangeParser.taskStatus(status("queued", null), target, GuestChangeKind.snapshot, taskId)
        }
    }

    @Test
    fun aSnapshotDeletionReceiptMustCarryTheDeleteTaskType() {
        val vmDelete = "UPID:pve1:0000ABCD:00000001:00000002:qmdelsnapshot:100:root@pam:"
        assertEquals(vmDelete, ChangeParser.snapshotDeleteTaskId(vmDelete, target))
        val lxc = GuestTarget("conn-1", "pve1", GuestKind.container, 101)
        val lxcDelete = "UPID:pve1:0000ABCD:00000001:00000002:vzdelsnapshot:101:root@pam:"
        assertEquals(lxcDelete, ChangeParser.snapshotDeleteTaskId(lxcDelete, lxc))
        // A snapshot-create task is not a deletion, and neither is another guest's.
        assertFailsWith<ConnectionFailure> {
            ChangeParser.snapshotDeleteTaskId(taskId, target)
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.snapshotDeleteTaskId(lxcDelete, target)
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.snapshotDeleteTaskId("not-a-task", target)
        }
    }

    @Test
    fun deletionTrackingMapsRunningSucceededAndFailed() {
        val deleteId = "UPID:pve1:0000ABCD:00000001:00000002:qmdelsnapshot:100:root@pam:"
        fun status(value: Any?, exit: String?) = mapOf(
            "upid" to deleteId, "node" to "pve1", "id" to 100, "type" to "qmdelsnapshot",
            "status" to value, "exitstatus" to exit,
        )
        assertEquals(
            OperationPhase.running,
            ChangeParser.snapshotDeleteStatus(status("running", null), target, deleteId),
        )
        assertEquals(
            OperationPhase.succeeded,
            ChangeParser.snapshotDeleteStatus(status("stopped", "OK"), target, deleteId),
        )
        assertEquals(
            OperationPhase.failed,
            ChangeParser.snapshotDeleteStatus(status("stopped", "no such snapshot"), target, deleteId),
        )
        assertFailsWith<ConnectionFailure> {
            ChangeParser.snapshotDeleteStatus(status("queued", null), target, deleteId)
        }
    }

    @Test
    fun cloneMustPickAFreeIdANameAndAValidTarget() {
        val valid = mapOf(
            "newid" to 150, "name" to "web-copy", "full" to 1, "storage" to "local-lvm",
        )
        ChangeParser.validateClone(target, valid)
        // Flutter adds target only for a cross-node clone; node remains accepted
        // for older persisted bodies and must agree with target when both exist.
        ChangeParser.validateClone(
            target,
            mapOf(
                "newid" to 150, "name" to "web-copy", "full" to 1,
                "storage" to "local-lvm", "target" to "pve2",
            ),
        )
        assertFailsWith<ConnectionFailure> {
            // Cloning onto itself would overwrite the source.
            ChangeParser.validateClone(target, valid + ("newid" to 100))
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateClone(target, valid + ("newid" to 99))
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateClone(target, valid + ("target" to "../etc"))
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateClone(
                target,
                valid + ("target" to "pve2") + ("node" to "pve1"),
            )
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateClone(target, valid + ("bogus" to 1))
        }
    }

    @Test
    fun cloneOptionsFollowFluttersRules() {
        val base = mapOf("newid" to 150, "name" to "web-copy")
        ChangeParser.validateClone(
            target,
            base + mapOf(
                "full" to 1, "storage" to "local-lvm", "snapname" to "before-upgrade",
                "format" to "qcow2", "target" to "pve2",
            ),
        )
        ChangeParser.validateClone(target, base + ("full" to 0))
        // Flutter's form starts in full-copy mode; an omitted flag means full.
        ChangeParser.validateClone(target, base + ("storage" to "local-lvm"))

        val invalid = listOf(
            base + ("full" to 1), // full needs storage
            base + mapOf("full" to 0, "storage" to "local-lvm"), // linked forbids storage
            base + mapOf("full" to 0, "format" to "raw"), // linked forbids format
            base + mapOf("full" to 1, "storage" to "local-lvm", "format" to "vhd"),
            base + mapOf("full" to 1, "storage" to "local-lvm", "snapname" to "current"),
            base + mapOf("full" to 1, "storage" to "local-lvm", "format" to "raw", "hostname" to "web-copy"),
            base + mapOf("full" to 2, "storage" to "local-lvm"),
            base + ("name" to "web_copy"), // Flutter's clone name is stricter than edit names
        )
        invalid.forEach { body ->
            assertFailsWith<ConnectionFailure> { ChangeParser.validateClone(target, body) }
        }
    }

    @Test
    fun containersCloneWithHostnameAndNoVmFormat() {
        val container = GuestTarget("conn-1", "pve1", GuestKind.container, 101)
        ChangeParser.validateClone(
            container,
            mapOf(
                "newid" to 151, "hostname" to "ct-copy", "full" to 1,
                "storage" to "local-lvm",
            ),
        )
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateClone(
                container,
                mapOf("newid" to 151, "name" to "ct-copy", "full" to 1, "storage" to "local-lvm"),
            )
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateClone(
                container,
                mapOf(
                    "newid" to 151, "hostname" to "ct-copy", "full" to 1,
                    "storage" to "local-lvm", "format" to "raw",
                ),
            )
        }
    }

    @Test
    fun cloneDefaultsMatchFlutter() {
        assertEquals("web-copy", defaultCloneName("web"))
        assertEquals("a".repeat(48) + "-copy", defaultCloneName("a".repeat(60)))
        assertEquals(150L, ChangeParser.nextGuestId("150"))
        assertEquals(151L, ChangeParser.nextGuestId(151))
        assertFailsWith<ConnectionFailure> { ChangeParser.nextGuestId("99") }
        assertFailsWith<ConnectionFailure> { ChangeParser.nextGuestId("1.5") }
        assertFailsWith<ConnectionFailure> { ChangeParser.nextGuestId(null) }
    }

    @Test
    fun cloneConfigurationOnlyCarriesOnbootAndPresetFields() {
        ChangeParser.validateCloneConfiguration(
            target,
            mapOf("digest" to digest, "onboot" to 0),
        )
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateCloneConfiguration(
                target,
                mapOf("digest" to digest, "onboot" to 1),
            )
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateCloneConfiguration(
                target,
                mapOf("digest" to digest, "onboot" to 0, "delete" to "snapname"),
            )
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateCloneConfiguration(
                target,
                mapOf("digest" to digest, "onboot" to 0, "ciuser" to "operator"),
            )
        }
    }

    @Test
    fun provisioningNeedsAnIdANameMemoryAndABootSource() {
        ChangeParser.validateProvision(
            "pve1",
            GuestKind.container,
            mapOf(
                "vmid" to 200, "hostname" to "tools", "memory" to 1024,
                "ostemplate" to "local:vztmpl/debian-12.tar.zst",
                "rootfs" to "local-lvm:8",
            ),
        )
        // A VM without a disk or an ISO would be created and then fail to boot.
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateProvision(
                "pve1", GuestKind.vm, mapOf("vmid" to 201, "name" to "web", "memory" to 1024),
            )
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateProvision(
                "pve1", GuestKind.container,
                mapOf("vmid" to 200, "hostname" to "tools", "memory" to 8, "ostemplate" to "x", "rootfs" to "local-lvm:8"),
            )
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateProvision(
                "pve1", GuestKind.container,
                mapOf("vmid" to 200, "hostname" to "tools", "memory" to 1024, "ostemplate" to "local:vztmpl/x", "rootfs" to "local-lvm:8", "bogus" to 1),
            )
        }
    }

    @Test
    fun provisioningAcceptsCloudInitDnsAndImageType() {
        ChangeParser.validateProvision(
            "pve1", GuestKind.vm,
            mapOf(
                "vmid" to 200, "name" to "web", "memory" to 1024, "scsi0" to "local-lvm:1",
                "ciuser" to "operator", "ipconfig0" to "ip=dhcp",
                "nameserver" to "1.1.1.1 8.8.8.8", "citype" to "nocloud",
            ),
        )
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateProvision(
                "pve1", GuestKind.vm,
                mapOf(
                    "vmid" to 200, "name" to "web", "memory" to 1024, "scsi0" to "local-lvm:1",
                    "nameserver" to "not-an-address",
                ),
            )
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateProvision(
                "pve1", GuestKind.vm,
                mapOf(
                    "vmid" to 200, "name" to "web", "memory" to 1024, "scsi0" to "local-lvm:1",
                    "citype" to "configdrive2",
                ),
            )
        }
    }
}
