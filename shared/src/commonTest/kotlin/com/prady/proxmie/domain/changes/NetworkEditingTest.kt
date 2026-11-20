package com.prady.proxmie.domain.changes

import com.prady.proxmie.data.changes.ChangeParser
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val DIGEST = "b".repeat(40)
private val VM = GuestTarget("conn-1", "pve1", GuestKind.vm, 120)
private val LXC = GuestTarget("conn-1", "pve1", GuestKind.container, 121)

private fun config(
    target: GuestTarget = VM,
    config: Map<String, Any?>,
    permissions: Map<String, Any?> = mapOf(
        "VM.Config.Network" to 1,
        "VM.Config.Options" to 1,
    ),
): GuestConfiguration = GuestConfiguration.parse(
    target,
    mapOf(
        "configuration" to (mapOf("digest" to DIGEST) + config),
        "current" to mapOf("vmid" to target.id, "status" to "running"),
        "pending" to emptyList<Any>(),
        "permissions" to mapOf("/vms/${target.id}" to permissions),
    ),
)

class NetworkInterfacesTest {

    @Test
    fun readsAVmInterfaceWithItsMacBridgeAndFlags() {
        val nic = NetworkInterfaces.parse(
            mapOf(
                "net0" to "virtio=BC:24:11:AA:BB:CC,bridge=vmbr0,tag=20,firewall=1,rate=10,mtu=1500",
            ),
            GuestKind.vm,
        ).single()

        assertEquals("net0", nic.slot)
        assertEquals("virtio", nic.model)
        assertEquals("BC:24:11:AA:BB:CC", nic.mac)
        assertEquals("vmbr0", nic.bridge)
        assertEquals(20, nic.tag)
        assertEquals(10.0, nic.rate)
        assertTrue(nic.firewall)
        assertFalse(nic.linkDown)
        assertEquals("virtio · vmbr0 · VLAN 20 · firewall", nic.summary)
    }

    @Test
    fun editingAnInterfaceKeepsTheMacAndAnLxcStaticAddress() {
        val nic = NetworkInterfaces.parse(
            "net0",
            "name=eth0,bridge=vmbr0,hwaddr=BC:24:11:AA:BB:CC,ip=10.0.0.5/24,gw=10.0.0.1",
            GuestKind.container,
        )!!

        val wire = nic.with(bridge = "vmbr1", tag = 30, rate = null, firewall = true, linkDown = false)

        assertTrue("bridge=vmbr1" in wire, wire)
        assertTrue("tag=30" in wire, wire)
        assertTrue("hwaddr=BC:24:11:AA:BB:CC" in wire, wire)
        assertTrue("ip=10.0.0.5/24" in wire, wire)
        assertTrue("gw=10.0.0.1" in wire, wire)
        assertTrue("firewall=1" in wire, wire)
        assertTrue(NetworkInterfaces.valid(wire, GuestKind.container), wire)
    }

    @Test
    fun clearingATagDropsTheComponent() {
        val nic = NetworkInterfaces.parse("net0", "virtio,bridge=vmbr0,tag=20", GuestKind.vm)!!
        val wire = nic.with(bridge = "vmbr0", tag = null, rate = null, firewall = false, linkDown = false)
        assertEquals("virtio,bridge=vmbr0", wire)
    }

    @Test
    fun picksTheLowestFreeSlot() {
        assertEquals(
            "net1",
            NetworkInterfaces.lowestFreeSlot(mapOf("net0" to "virtio,bridge=vmbr0", "net2" to "x")),
        )
        assertEquals("net0", NetworkInterfaces.lowestFreeSlot(emptyMap()))
        assertNull(NetworkInterfaces.lowestFreeSlot((0 until 10).associate { "net$it" to "x" }))
    }

    @Test
    fun createsVmAndLxcInterfaces() {
        assertEquals(
            "virtio,bridge=vmbr0",
            NetworkInterfaces.create(GuestKind.vm, "virtio", "vmbr0", null, "eth0"),
        )
        assertEquals(
            "virtio,bridge=vmbr0,tag=10",
            NetworkInterfaces.create(GuestKind.vm, "virtio", "vmbr0", 10, "eth0"),
        )
        assertEquals(
            "name=eth1,bridge=vmbr0",
            NetworkInterfaces.create(GuestKind.container, "veth", "vmbr0", null, "eth1"),
        )
    }

    @Test
    fun refusesInterfacesProxmoxWouldReject() {
        assertFalse(NetworkInterfaces.valid("virtio", GuestKind.vm))
        assertFalse(NetworkInterfaces.valid("virtio,bridge=", GuestKind.vm))
        assertFalse(NetworkInterfaces.valid("virtio,bridge=vm br0", GuestKind.vm))
        assertFalse(NetworkInterfaces.valid("virtio,bridge=vmbr0,tag=5000", GuestKind.vm))
        assertFalse(NetworkInterfaces.valid("e1000e,bridge=vmbr0", GuestKind.vm))
        // A legacy card the add dialog does not offer stays editable.
        assertTrue(NetworkInterfaces.valid("pcnet=BC:24:11:AA:BB:CC,bridge=vmbr0", GuestKind.vm))
        assertFalse(NetworkInterfaces.valid("virtio=not-a-mac,bridge=vmbr0", GuestKind.vm))
        assertFalse(NetworkInterfaces.valid("virtio,bridge=vmbr0,firewall=2", GuestKind.vm))
        assertTrue(NetworkInterfaces.valid("virtio=BC:24:11:AA:BB:CC,bridge=vmbr0", GuestKind.vm))
        assertTrue(NetworkInterfaces.valid("name=eth0,bridge=vmbr0,ip=dhcp", GuestKind.container))
    }

    @Test
    fun runningGuestsTakeANicOnlyWhenHotplugAllowsIt() {
        assertEquals(
            HardwareEffect.live,
            NetworkInterfaces.effect(GuestKind.vm, running = true, hotplug = setOf("network", "disk")),
        )
        assertEquals(
            HardwareEffect.restart,
            NetworkInterfaces.effect(GuestKind.vm, running = true, hotplug = setOf("disk")),
        )
        assertEquals(
            HardwareEffect.restart,
            NetworkInterfaces.effect(GuestKind.container, running = true, hotplug = emptySet()),
        )
        assertEquals(
            HardwareEffect.restart,
            NetworkInterfaces.effect(GuestKind.vm, running = false, hotplug = setOf("network")),
        )
    }
}

class NetworkEditingTest {

    @Test
    fun editsCarryTheNicAndTheDetach() {
        val guest = config(
            config = mapOf(
                "name" to "web",
                "net0" to "virtio=BC:24:11:AA:BB:CC,bridge=vmbr0",
                "net1" to "virtio,bridge=vmbr0,tag=20",
            ),
        )

        val edit = guest.edits(mapOf("net0" to "virtio=BC:24:11:AA:BB:CC,bridge=vmbr1"))
        assertEquals(mapOf("net0" to "virtio=BC:24:11:AA:BB:CC,bridge=vmbr1"), edit)

        assertEquals(mapOf("delete" to "net1"), guest.edits(mapOf("delete" to "net1")))
    }

    @Test
    fun anUnchangedNicIsNotAChange() {
        val raw = "virtio=BC:24:11:AA:BB:CC,bridge=vmbr0"
        val guest = config(config = mapOf("name" to "web", "net0" to raw))
        assertTrue(guest.edits(mapOf("net0" to raw)).isEmpty())
    }

    @Test
    fun detachingAnInterfaceTheGuestDoesNotHaveIsRefused() {
        val guest = config(config = mapOf("name" to "web", "net0" to "virtio,bridge=vmbr0"))
        val failure = assertFailsWith<ConnectionFailure> {
            guest.edits(mapOf("delete" to "net3"))
        }
        assertEquals(GuestConfiguration.invalid, failure)
    }

    @Test
    fun aMalformedInterfaceIsRefusedBeforeItIsSent() {
        val guest = config(config = mapOf("name" to "web"))
        assertFailsWith<ConnectionFailure> {
            guest.edits(mapOf("net0" to "virtio,bridge="))
        }
        assertFailsWith<ConnectionFailure> {
            guest.edits(mapOf("net0" to 42))
        }
    }

    @Test
    fun theNetworkPermissionIsRequiredForNicWrites() {
        val guest = config(
            config = mapOf("name" to "web", "net0" to "virtio,bridge=vmbr0"),
            permissions = mapOf("VM.Config.Options" to 1),
        )
        val failure = assertFailsWith<ConnectionFailure> {
            guest.authorize(
                GuestChangeKind.edit,
                mapOf("digest" to DIGEST, "net0" to "virtio,bridge=vmbr1"),
            )
        }
        assertEquals(ConnectionProblem.permission, failure.problem)
    }

    @Test
    fun theParserAcceptsNicKeysAndDetachOnlyWhenTheyAreWellFormed() {
        val wire = "virtio=BC:24:11:AA:BB:CC,bridge=vmbr0,tag=20"
        ChangeParser.validateBody(
            VM,
            GuestChangeKind.edit,
            mapOf("digest" to DIGEST, "net0" to wire, "delete" to "net1"),
        )
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(
                VM,
                GuestChangeKind.edit,
                mapOf("digest" to DIGEST, "net0" to "bridge=vmbr0"),
            )
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(
                VM,
                GuestChangeKind.edit,
                mapOf("digest" to DIGEST, "delete" to "eth0"),
            )
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(
                VM,
                GuestChangeKind.edit,
                mapOf("digest" to DIGEST, "net0" to wire, "delete" to "net1,net1"),
            )
        }
    }

    @Test
    fun anLxcReadsItsInterfacesByName() {
        val guest = config(
            target = LXC,
            config = mapOf(
                "hostname" to "dns",
                "net0" to "name=eth0,bridge=vmbr0,hwaddr=BC:24:11:AA:BB:CC,ip=dhcp",
            ),
        )
        val nic = guest.network.single()
        assertEquals("eth0", nic.name)
        assertEquals("eth0 · vmbr0", nic.summary)
        assertEquals("net1", guest.freeNetworkSlot)
    }
}
