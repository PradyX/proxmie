package com.prady.proxmie.domain.storage

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.monitoring.StorageVolume
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val CONNECTION = "server-" + "a".repeat(32)
private val NOW = Instant.parse("2026-11-04T12:00:00Z")

private fun volume(format: String? = "vma.zst") = StorageVolume(
    volumeId = "local:backup/vzdump-qemu-100.vma.zst",
    node = "pve",
    storage = "local",
    guestId = 100,
    format = format,
)

private fun inventory(guests: List<LiveGuest> = emptyList()) = LiveInventory(
    connectionId = CONNECTION,
    sourceUrl = "https://pve.example:8006",
    checkedAt = NOW,
    nodes = listOf(LiveNode("pve", NodeStatus.online, ResourceMetrics())),
    guests = guests,
    storages = listOf(
        StorageMount(
            target = StorageTarget(CONNECTION, "pve", "local-lvm"),
            status = StorageStatus.available,
            content = setOf("images"),
        ),
        StorageMount(
            target = StorageTarget(CONNECTION, "pve", "local-zfs"),
            status = StorageStatus.available,
            content = setOf("rootdir"),
        ),
    ),
)

class RestoreRulesTest {

    @Test
    fun onlyTheDocumentedArchiveFormatsAreClassified() {
        assertEquals(RestoreKind.vm, restoreKindFor(volume("vma")))
        assertEquals(RestoreKind.vm, restoreKindFor(volume("VMA.ZST")))
        assertEquals(RestoreKind.container, restoreKindFor(volume("tar")))
        assertEquals(RestoreKind.container, restoreKindFor(volume("tar.zst")))
        assertEquals(RestoreKind.container, restoreKindFor(volume("tgz")))
        assertNull(restoreKindFor(volume("qcow2")))
        assertNull(restoreKindFor(volume(null)))
    }

    @Test
    fun theSourceStorageComesFromTheVolumeId() {
        assertEquals("local", archiveStorage("local:backup/vzdump-qemu-100.vma.zst"))
        assertEquals("", archiveStorage("no-colon"))
        assertEquals("", archiveStorage(":backup/file"))
        assertEquals("", archiveStorage("bad storage:backup/file"))
    }

    @Test
    fun aVmBodyUsesArchiveAndAContainerBodyUsesOstemplate() {
        assertEquals(
            mapOf(
                "vmid" to 101L,
                "archive" to "local:backup/vzdump-qemu-100.vma.zst",
                "storage" to "local-lvm",
                "force" to 1,
                "start" to 1,
            ),
            RestoreRules.body(
                kind = RestoreKind.vm,
                vmid = 101,
                volume = "local:backup/vzdump-qemu-100.vma.zst",
                storage = "local-lvm",
                overwrite = true,
                start = true,
            ),
        )
        assertEquals(
            mapOf(
                "vmid" to 102L,
                "ostemplate" to "local:backup/vzdump-lxc-101.tar.zst",
                "restore" to 1,
                "storage" to "local-zfs",
            ),
            RestoreRules.body(
                kind = RestoreKind.container,
                vmid = 102,
                volume = "local:backup/vzdump-lxc-101.tar.zst",
                storage = "local-zfs",
                overwrite = false,
                start = false,
            ),
        )
    }

    @Test
    fun theTransportContractRejectsMissingAndUnexpectedFields() {
        val body = RestoreRules.body(
            RestoreKind.container,
            vmid = 102,
            volume = "local:backup/vzdump-lxc-101.tar.zst",
            storage = "local-zfs",
            overwrite = false,
            start = false,
        )
        RestoreRules.validateBody("pve", RestoreKind.container, body)

        assertFailsWith<com.prady.proxmie.domain.connections.ConnectionFailure> {
            RestoreRules.validateBody("pve", RestoreKind.container, body - "restore")
        }
        assertFailsWith<com.prady.proxmie.domain.connections.ConnectionFailure> {
            RestoreRules.validateBody("pve", RestoreKind.vm, body)
        }
        assertFailsWith<com.prady.proxmie.domain.connections.ConnectionFailure> {
            RestoreRules.validateBody("pve", RestoreKind.vm, body + mapOf("name" to "injected"))
        }
        assertFailsWith<com.prady.proxmie.domain.connections.ConnectionFailure> {
            RestoreRules.validateBody("pve", RestoreKind.vm, body + mapOf("vmid" to 99))
        }
        assertFailsWith<com.prady.proxmie.domain.connections.ConnectionFailure> {
            RestoreRules.validateBody("pve", RestoreKind.vm, body + mapOf("storage" to "../bad"))
        }
    }

    @Test
    fun anArchiveVolumeMustHaveAStorageAndASafePath() {
        assertTrue(RestoreRules.validVolume("local:backup/vzdump-qemu-100.vma.zst"))
        assertFalse(RestoreRules.validVolume("local:"))
        assertFalse(RestoreRules.validVolume("local:backup/../secret"))
        assertFalse(RestoreRules.validVolume("local:backup/has space.vma.zst"))
        assertFalse(RestoreRules.validVolume("bad storage:backup/file"))
    }

    @Test
    fun targetMountsRequireTheContentTypeTheRestoreNeeds() {
        assertEquals(
            listOf("local-lvm"),
            RestoreRules.targets(RestoreKind.vm, "pve", inventory().storages)
                .map { it.target.storage },
        )
        assertEquals(
            listOf("local-zfs"),
            RestoreRules.targets(RestoreKind.container, "pve", inventory().storages)
                .map { it.target.storage },
        )
    }

    @Test
    fun anExistingVisibleIdConflictsUnlessOverwriteIsChosen() {
        val guest = LiveGuest(
            connectionId = CONNECTION,
            id = 101,
            kind = GuestKind.vm,
            node = "pve",
            name = "web",
            status = GuestStatus.stopped,
            template = false,
            metrics = ResourceMetrics(),
        )
        assertEquals(guest, RestoreRules.conflict(inventory(listOf(guest)), 101))
        assertNull(RestoreRules.conflict(inventory(listOf(guest)), 102))
    }

    @Test
    fun theReviewNamesTheExactTargetAndConsequence() {
        val lines = RestoreRules.review(
            archive = volume(),
            kind = RestoreKind.vm,
            vmid = 101,
            overwrite = false,
            start = false,
            targetStorage = "local-lvm",
            sourceStorage = "local",
            node = "pve",
        )
        assertTrue(lines.any { it.contains("created as ID 101 on pve") })
        assertTrue(lines.any { it.contains("No existing ID 101 is replaced") })
        assertTrue(lines.any { it.contains("left stopped") })
    }
}
