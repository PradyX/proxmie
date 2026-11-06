package com.prady.proxmie.data.changes

import com.prady.proxmie.domain.changes.GuestChangeKind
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
    fun cloneMustPickAFreeIdAndAValidNode() {
        ChangeParser.validateClone(target, mapOf("newid" to 150, "node" to "pve1", "name" to "web-copy"))
        assertFailsWith<ConnectionFailure> {
            // Cloning onto itself would overwrite the source.
            ChangeParser.validateClone(target, mapOf("newid" to 100, "node" to "pve1"))
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateClone(target, mapOf("newid" to 150, "node" to "../etc"))
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateClone(target, mapOf("newid" to 150, "node" to "pve1", "bogus" to 1))
        }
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
