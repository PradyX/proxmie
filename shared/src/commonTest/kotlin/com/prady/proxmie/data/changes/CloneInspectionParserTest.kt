package com.prady.proxmie.data.changes

import com.prady.proxmie.domain.changes.CloneRequest
import com.prady.proxmie.domain.changes.GuestConfiguration
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val INSPECT_SOURCE = GuestTarget("conn-1", "pve1", GuestKind.vm, 100)
private val INSPECT_DIGEST = "b".repeat(40)
private const val GIB = 1_073_741_824L

private fun inspectConfig(
    kind: GuestKind = GuestKind.vm,
    changes: MutableMap<String, Any?>.() -> Unit = {},
): LinkedHashMap<String, Any?> = linkedMapOf<String, Any?>(
    "digest" to INSPECT_DIGEST,
    "name" to "web",
    if (kind == GuestKind.vm) {
        "scsi0" to "local-lvm:vm-100-disk-0,size=8G"
    } else {
        "rootfs" to "local-lvm:subvol-100-disk-0,size=8G"
    },
    "net0" to "virtio=02:00:00:00:00:01,bridge=vmbr0",
).apply(changes)

private fun inspectRequest(
    source: GuestTarget = INSPECT_SOURCE,
    node: String = source.node,
    full: Boolean = true,
    storage: String? = if (full) "local-lvm" else null,
    snapshot: String? = null,
) = CloneRequest(
    source = source,
    newId = 150,
    name = "web-copy",
    node = node,
    full = full,
    storage = storage,
    snapshot = snapshot,
    format = null,
)

private fun store(
    shared: Any? = 1,
    sourceActive: Any? = 1,
    targetActive: Any? = 1,
    sourceEnabled: Any? = 1,
    targetEnabled: Any? = 1,
    avail: Any? = 100L * GIB,
    content: String = "images,rootdir",
): Map<String, Any?> = mapOf(
    "config" to mapOf("shared" to shared, "content" to content),
    "sourceStatus" to mapOf(
        "active" to sourceActive, "enabled" to sourceEnabled,
        "avail" to avail, "content" to content,
    ),
    "targetStatus" to mapOf(
        "active" to targetActive, "enabled" to targetEnabled,
        "avail" to avail, "content" to content,
    ),
)

private fun targetPermissions(): LinkedHashMap<String, Any?> = linkedMapOf(
    "/vms/150" to linkedMapOf<String, Any?>(
        "VM.Allocate" to 1, "VM.Audit" to 1,
        "VM.Config.Options" to 1, "VM.Config.Cloudinit" to 1,
    ),
    "/storage/local-lvm" to mapOf("Datastore.AllocateSpace" to 1),
    "/storage/local-iso" to mapOf("Datastore.AllocateSpace" to 1),
    "/sdn/zones/localnetwork/vmbr0" to mapOf("SDN.Use" to 1),
)

private fun inspectRaw(
    config: Map<String, Any?> = inspectConfig(),
    selected: Map<String, Any?> = config,
    feature: Any? = 1,
    freeId: Any? = 150,
    nodes: List<Any?> = listOf(
        mapOf("node" to "pve1", "status" to "online"),
        mapOf("node" to "pve2", "status" to "online"),
    ),
    sourcePermissions: Map<String, Any?> = mapOf("VM.Clone" to 1),
    permissions: MutableMap<String, Any?> = targetPermissions(),
    stores: MutableMap<String, Any?> = linkedMapOf(
        "local-lvm" to store(),
        "local-iso" to store(),
    ),
    currentStatus: String = "stopped",
): Map<String, Any?> = linkedMapOf(
    "configuration" to mapOf(
        "configuration" to config,
        "currentConfig" to config,
        "pending" to emptyList<Any?>(),
        "current" to mapOf(
            "vmid" to 100, "status" to currentStatus, "name" to "web",
        ),
        "permissions" to mapOf("/vms/100" to sourcePermissions),
    ),
    "selected" to selected,
    "feature" to mapOf("hasFeature" to feature),
    "freeId" to freeId,
    "nodes" to nodes,
    "permissions" to permissions,
    "stores" to stores,
)

private fun assertInspectionFailure(
    raw: Any?,
    expected: ConnectionFailure,
    request: CloneRequest = inspectRequest(),
    cloudInit: Boolean = false,
) {
    val failure = assertFailsWith<ConnectionFailure> {
        CloneInspectionParser.parse(request, raw, cloudInit)
    }
    assertEquals(expected.problem, failure.problem)
    assertEquals(expected.message, failure.message)
}

class CloneInspectionParserTest {
    @Test
    fun cloneMessagesMatchFlutterExactly() {
        assertEquals(
            "Clone information changed or is incomplete. Refresh and review the source and destination again.",
            CloneInspectionParser.invalid.message,
        )
        assertEquals(
            "Use a stopped LXC or a ready snapshot for a full copy. Linked copies require an existing template. Locked sources cannot be cloned.",
            CloneInspectionParser.unsupportedSource.message,
        )
        assertEquals(
            "The source storage does not support this clone option.",
            CloneInspectionParser.unsupportedCopy.message,
        )
        assertEquals(
            "Cloning requires VM.Clone on the source, VM.Allocate, VM.Audit and VM.Config.Options on the new guest, plus VM.Config.Cloudinit for a preset.",
            CloneInspectionParser.clonePermission.message,
        )
        assertEquals(
            "Presets require a Linux VM template with a cloud-init drive and one net0 interface, without custom cloud-init snippets. The guest image must already include cloud-init.",
            CloneInspectionParser.unsupportedPreset.message,
        )
        assertEquals(
            "SDN.Use is required on each copied bridge.",
            CloneInspectionParser.bridgePermission.message,
        )
        assertEquals(
            "Choose active storage visible on both nodes. Cloning to another node requires shared source and destination storage.",
            CloneInspectionParser.sharedStorageRequired.message,
        )
        assertEquals(
            "Choose guest storage with enough free space and Datastore.AllocateSpace permission. Full copies reserve the source disk capacities.",
            CloneInspectionParser.capacityRequired.message,
        )
        assertEquals(
            "Bind mounts and host device disks cannot be cloned here.",
            CloneInspectionParser.unsupportedDisk.message,
        )
    }

    @Test
    fun passingInspectionCapturesTheSourceSnapshotAndDiskSizes() {
        val result = CloneInspectionParser.parse(inspectRequest(), inspectRaw())
        assertEquals("web", result.source.name)
        assertEquals("local-lvm:vm-100-disk-0", result.disks["scsi0"])
        assertEquals(8L * GIB, result.sizes["scsi0"])
    }

    @Test
    fun malformedPayloadAndReassignedIdUseTheInvalidCloneMessage() {
        assertInspectionFailure(null, CloneInspectionParser.invalid)
        assertInspectionFailure(inspectRaw(freeId = 151), CloneInspectionParser.invalid)
        assertInspectionFailure(
            inspectRaw().toMutableMap().also { it.remove("stores") },
            CloneInspectionParser.invalid,
        )
    }

    @Test
    fun lockedSourcesAreRejectedBeforeAnyCloneRequest() {
        assertInspectionFailure(
            inspectRaw(config = inspectConfig { put("lock", "backup") }),
            CloneInspectionParser.unsupportedSource,
        )
    }

    @Test
    fun linkedCopiesRequireATemplateSource() {
        assertInspectionFailure(
            inspectRaw(),
            CloneInspectionParser.unsupportedSource,
            request = inspectRequest(full = false),
        )
    }

    @Test
    fun runningContainersRequireAReadySnapshot() {
        val source = GuestTarget("conn-1", "pve1", GuestKind.container, 100)
        val config = inspectConfig(kind = GuestKind.container)
        assertInspectionFailure(
            inspectRaw(config = config, currentStatus = "running"),
            CloneInspectionParser.unsupportedSource,
            request = inspectRequest(source = source),
        )
    }

    @Test
    fun unsupportedCloneFeatureUsesTheUnsupportedCopyMessage() {
        assertInspectionFailure(
            inspectRaw(feature = 0),
            CloneInspectionParser.unsupportedCopy,
        )
    }

    @Test
    fun eitherNodeBeingOfflineUsesTheInvalidCloneMessage() {
        assertInspectionFailure(
            inspectRaw(
                nodes = listOf(
                    mapOf("node" to "pve1", "status" to "online"),
                    mapOf("node" to "pve2", "status" to "offline"),
                ),
            ),
            CloneInspectionParser.invalid,
            request = inspectRequest(node = "pve2"),
        )
    }

    @Test
    fun sourceCloneAclIsRequired() {
        assertInspectionFailure(
            inspectRaw(sourcePermissions = emptyMap()),
            CloneInspectionParser.clonePermission,
        )
    }

    @Test
    fun destinationAllocateAuditAndOptionsAclsAreRequired() {
        listOf("VM.Allocate", "VM.Audit", "VM.Config.Options").forEach { name ->
            val permissions = targetPermissions()
            @Suppress("UNCHECKED_CAST")
            val target = permissions["/vms/150"] as MutableMap<String, Any?>
            target.remove(name)
            assertInspectionFailure(
                inspectRaw(permissions = permissions),
                CloneInspectionParser.clonePermission,
            )
        }
    }

    @Test
    fun presetClonesAlsoRequireCloudinitPermission() {
        val permissions = targetPermissions()
        @Suppress("UNCHECKED_CAST")
        val target = permissions["/vms/150"] as MutableMap<String, Any?>
        target.remove("VM.Config.Cloudinit")
        assertInspectionFailure(
            inspectRaw(permissions = permissions),
            CloneInspectionParser.clonePermission,
            cloudInit = true,
        )
    }

    @Test
    fun aDiskWithoutASizeIsIncomplete() {
        assertInspectionFailure(
            inspectRaw(config = inspectConfig { put("scsi0", "local-lvm:vm-100-disk-0") }),
            CloneInspectionParser.invalid,
        )
    }

    @Test
    fun bindMountsAndHostDisksCannotBeCloned() {
        assertInspectionFailure(
            inspectRaw(config = inspectConfig { put("scsi1", "none") }),
            CloneInspectionParser.unsupportedDisk,
        )
    }

    @Test
    fun presetRequiresTheSameCloudInitSourceShapeAsFlutter() {
        assertInspectionFailure(
            inspectRaw(config = inspectConfig {
                put("template", 1)
                put("ostype", "l26")
                put("ide2", "local-lvm:vm-100-cloudinit,media=cdrom")
                put("cicustom", "user=local:snippets/custom.yaml")
            }),
            CloneInspectionParser.unsupportedPreset,
            cloudInit = true,
        )
    }

    @Test
    fun copiedBridgesNeedSdnUse() {
        val permissions = targetPermissions()
        permissions.remove("/sdn/zones/localnetwork/vmbr0")
        assertInspectionFailure(
            inspectRaw(permissions = permissions),
            CloneInspectionParser.bridgePermission,
        )
    }

    @Test
    fun crossNodeCopiesNeedSharedActiveStorageOnBothNodes() {
        assertInspectionFailure(
            inspectRaw(stores = linkedMapOf("local-lvm" to store(shared = 0))),
            CloneInspectionParser.sharedStorageRequired,
            request = inspectRequest(node = "pve2"),
        )
        assertInspectionFailure(
            inspectRaw(stores = linkedMapOf("local-lvm" to store(sourceActive = 0))),
            CloneInspectionParser.sharedStorageRequired,
        )
    }

    @Test
    fun fullCopiesNeedContentEnoughFreeSpaceAndAllocatePermission() {
        assertInspectionFailure(
            inspectRaw(stores = linkedMapOf("local-lvm" to store(content = "rootdir"))),
            CloneInspectionParser.capacityRequired,
        )
        assertInspectionFailure(
            inspectRaw(stores = linkedMapOf("local-lvm" to store(avail = 1))),
            CloneInspectionParser.capacityRequired,
        )
        val permissions = targetPermissions()
        permissions.remove("/storage/local-lvm")
        assertInspectionFailure(
            inspectRaw(permissions = permissions),
            CloneInspectionParser.capacityRequired,
        )
    }

    @Test
    fun linkedCopiesCheckTheSourceDiskStorageAndOneMiBReserve() {
        val config = inspectConfig {
            put("template", 1)
            put("ostype", "l26")
            put("ide2", "local-lvm:vm-100-cloudinit,media=cdrom")
        }
        val request = inspectRequest(full = false)
        CloneInspectionParser.parse(request, inspectRaw(config = config))
        assertInspectionFailure(
            inspectRaw(
                config = config,
                stores = linkedMapOf("local-lvm" to store(avail = 1024 * 1024 - 1)),
            ),
            CloneInspectionParser.capacityRequired,
            request = request,
        )
    }

    @Test
    fun isoAndCloudInitVolumesAreNotCopiedDisksButStillNeedStorage() {
        val config = inspectConfig {
            put("ide2", "local-lvm:vm-100-cloudinit,media=cdrom")
            put("ide3", "local-iso:iso/debian.iso,media=cdrom")
        }
        val result = CloneInspectionParser.parse(inspectRequest(), inspectRaw(config = config))
        assertEquals(setOf("scsi0"), result.disks.keys)
    }

    @Test
    fun blockingChecksRunInFluttersOrder() {
        assertInspectionFailure(
            inspectRaw(
                config = inspectConfig { put("lock", "backup") },
                feature = 0,
            ),
            CloneInspectionParser.unsupportedSource,
        )
        assertInspectionFailure(
            inspectRaw(feature = 0, nodes = emptyList()),
            CloneInspectionParser.unsupportedCopy,
        )
        assertInspectionFailure(
            inspectRaw(nodes = emptyList(), sourcePermissions = emptyMap()),
            CloneInspectionParser.invalid,
        )
        assertInspectionFailure(
            inspectRaw(
                config = inspectConfig { remove("scsi0") },
                sourcePermissions = emptyMap(),
            ),
            CloneInspectionParser.clonePermission,
        )
        assertInspectionFailure(
            inspectRaw(
                config = inspectConfig {
                    put("scsi0", "none")
                    put("template", 1)
                    put("ostype", "l26")
                },
                stores = linkedMapOf(),
            ),
            CloneInspectionParser.unsupportedDisk,
            cloudInit = true,
        )
        assertInspectionFailure(
            inspectRaw(
                permissions = targetPermissions().also {
                    it.remove("/sdn/zones/localnetwork/vmbr0")
                },
                stores = linkedMapOf(),
            ),
            CloneInspectionParser.bridgePermission,
        )
        assertInspectionFailure(
            inspectRaw(stores = linkedMapOf("local-lvm" to store(shared = 0, avail = 1))),
            CloneInspectionParser.sharedStorageRequired,
            request = inspectRequest(node = "pve2"),
        )
        assertInspectionFailure(
            inspectRaw(freeId = 151, config = inspectConfig { put("lock", "backup") }),
            CloneInspectionParser.invalid,
        )
    }

    @Test
    fun reInspectionComparesTheSourceSelectedConfigAndDiskSizes() {
        val first = CloneInspectionParser.parse(inspectRequest(), inspectRaw())
        val unchanged = CloneInspectionParser.parse(inspectRequest(), inspectRaw())
        val changed = CloneInspectionParser.parse(
            inspectRequest(),
            inspectRaw(config = inspectConfig { put("cores", 4) }),
        )
        assertTrue(CloneInspectionParser.unchanged(first, unchanged))
        assertFalse(CloneInspectionParser.unchanged(first, changed))
    }
}