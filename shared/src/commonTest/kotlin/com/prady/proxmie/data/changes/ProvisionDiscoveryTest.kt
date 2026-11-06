package com.prady.proxmie.data.changes

import com.prady.proxmie.domain.changes.NodeDiscovery
import com.prady.proxmie.domain.changes.ProvisionPickerChoices
import com.prady.proxmie.domain.changes.deduceProvisionChoices
import com.prady.proxmie.domain.changes.provisionStorageMounts
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.domain.storage.StorageTarget
import com.prady.proxmie.testing.FAKE_CERT
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val NODE = "pve1"
private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private val TOKEN = ApiToken("root@pve!companion", "synthetic-not-a-real-token")
private val CHECKED_AT = Instant.parse("2026-11-06T12:00:00Z")

private fun mount(storage: String, vararg content: String) = StorageMount(
    target = StorageTarget("conn-1", NODE, storage),
    status = StorageStatus.available,
    content = content.toSet(),
)

class ProvisionDiscoveryTest {
    @Test
    fun nextIdAcceptsOnlyAPlausibleClusterId() {
        assertEquals(100L, ProvisionDiscoveryParser.nextId("100"))
        assertEquals(101L, ProvisionDiscoveryParser.nextId(101))
        for (bad in listOf<Any?>("", "99", null, -1, 1_000_000_000, "twelve", 100.5)) {
            assertFailsWith<ConnectionFailure>("$bad should not be a cluster id") {
                ProvisionDiscoveryParser.nextId(bad)
            }
        }
    }

    @Test
    fun onlyActiveBridgesAndVnetsAreOfferedWhileInactiveLinksStayFacts() {
        val links = ProvisionDiscoveryParser.networks(
            listOf(
                mapOf("iface" to "vmbr0", "type" to "bridge", "active" to 1),
                mapOf("iface" to "vmbr1", "type" to "bridge", "active" to 0),
                mapOf("iface" to "vnet7", "type" to "vnet", "active" to true),
                mapOf("iface" to "eth0", "type" to "eth", "active" to 1),
                mapOf("iface" to "bad iface", "type" to "bridge", "active" to 1),
                mapOf("iface" to "vmbr0", "type" to "bridge", "active" to 1),
                mapOf("iface" to "vmbr2", "type" to "bond", "active" to 1),
            ),
            node = NODE,
        )
        assertEquals(listOf("vmbr0", "vmbr1", "vnet7"), links.map { it.iface })
        assertFalse(links.single { it.iface == "vmbr1" }.active)
        assertEquals(listOf("vmbr0", "vnet7"), NodeDiscovery(
            node = NODE,
            templates = emptyList(),
            isos = emptyList(),
            links = links,
            checkedAt = CHECKED_AT,
        ).bridges)
        assertFailsWith<ConnectionFailure> {
            ProvisionDiscoveryParser.networks("nope", node = NODE)
        }
    }

    @Test
    fun mediaIsScopedToItsOwnMountDeduplicatedAndSorted() {
        val volumes = ProvisionDiscoveryParser.media(
            listOf(
                mapOf("volid" to "local:vztmpl/ubuntu-24.04.tar.zst", "content" to "vztmpl"),
                mapOf("volid" to "local:vztmpl/debian-12.tar.zst", "content" to "vztmpl"),
                mapOf("volid" to "local:vztmpl/debian-12.tar.zst", "content" to "vztmpl"),
                mapOf("volid" to "other:vztmpl/ignored.tar.zst", "content" to "vztmpl"),
                mapOf("volid" to "local:iso/ignored.iso", "content" to "iso"),
                mapOf("volid" to "local:"),
                mapOf("volid" to 42),
                "row",
            ),
            node = NODE,
            storage = "local",
            content = "vztmpl",
        )
        assertEquals(
            listOf("debian-12.tar.zst", "ubuntu-24.04.tar.zst"),
            volumes.map { it.label },
        )
        assertTrue(volumes.all { it.storage == "local" && it.content == "vztmpl" })
        assertFailsWith<ConnectionFailure> {
            ProvisionDiscoveryParser.media(emptyList<Any?>(), NODE, "local", "rootdir")
        }
    }

    @Test
    fun storageOptionsFollowTheGuestKindAndUserChoiceAlwaysWins() {
        val mounts = listOf(
            mount("local", "vztmpl", "iso"),
            mount("local-lvm", "rootdir", "images"),
            mount("cold", "rootdir", "images").copy(status = StorageStatus.unavailable),
        )
        assertEquals(
            listOf("local-lvm"),
            provisionStorageMounts(GuestKind.container, mounts).map { it.target.storage },
        )
        assertEquals(
            listOf("local-lvm"),
            provisionStorageMounts(GuestKind.vm, mounts).map { it.target.storage },
        )

        val deduced = deduceProvisionChoices(
            ProvisionPickerChoices(),
            suggestedId = 151,
            mediaOptions = listOf("local:vztmpl/debian-12.tar.zst"),
            storageOptions = listOf("local-lvm"),
            bridgeOptions = listOf("vmbr0"),
        )
        assertEquals(
            ProvisionPickerChoices(
                vmid = "151",
                media = "local:vztmpl/debian-12.tar.zst",
                storage = "local-lvm",
                bridge = "vmbr0",
            ),
            deduced,
        )
        val explicit = deduced.copy(
            vmid = "900",
            media = "local:vztmpl/ubuntu-24.04.tar.zst",
            storage = "fast",
            bridge = "vnet7",
        )
        assertEquals(
            explicit,
            deduceProvisionChoices(
                explicit,
                suggestedId = 152,
                mediaOptions = listOf("local:vztmpl/debian-12.tar.zst"),
                storageOptions = listOf("local-lvm"),
                bridgeOptions = listOf("vmbr0"),
            ),
        )
    }

    @Test
    fun repositoryReadsNextIdNetworksAndOnlyMediaMounts() = runTest {
        val transport = FakeProxmoxTransport().apply {
            nextIdPayload = "151"
            nodeNetworksPayload = listOf(
                mapOf("iface" to "vmbr0", "type" to "bridge", "active" to 1),
                mapOf("iface" to "vmbr1", "type" to "bridge", "active" to 0),
            )
            storageContentPayload = listOf(
                mapOf("volid" to "local:vztmpl/debian-12.tar.zst", "content" to "vztmpl"),
                mapOf("volid" to "local:iso/netboot.iso", "content" to "iso"),
            )
        }
        val repository = GuestChangesRepository(transport) { CHECKED_AT }
        val result = repository.discoverNode(
            ADDRESS,
            TOKEN,
            FAKE_CERT,
            NODE,
            listOf(
                mount("local", "vztmpl", "iso"),
                mount("local-lvm", "rootdir"),
            ),
            checkedAt = CHECKED_AT,
        )

        assertEquals(151L, result.nextId.suggested)
        assertFalse(result.nextId.confirmedFree)
        assertEquals(ADDRESS.url, result.nextId.sourceUrl)
        assertEquals(listOf("vmbr0"), result.discovery.bridges)
        assertEquals(listOf("debian-12.tar.zst"), result.discovery.templates.map { it.label })
        assertEquals(listOf("netboot.iso"), result.discovery.isos.map { it.label })
        assertEquals(1, transport.nodeNetworksCalls)
        assertEquals(
            listOf("pve1" to "local", "pve1" to "local"),
            transport.storageContentRequests,
        )
        assertFalse(result.discovery.partial)
    }

    @Test
    fun aDeniedMediaMountIsCountedAndDoesNotHideOtherMounts() = runTest {
        val transport = FakeProxmoxTransport().apply {
            nextIdPayload = "151"
            nodeNetworksPayload = listOf(
                mapOf("iface" to "vmbr0", "type" to "bridge", "active" to 1),
            )
            storageContentFailures["denied"] = ConnectionFailure(
                ConnectionProblem.permission,
                "Synthetic storage permission refusal.",
            )
            storageContentPayload = listOf(
                mapOf("volid" to "local:vztmpl/debian-12.tar.zst", "content" to "vztmpl"),
            )
        }
        val repository = GuestChangesRepository(transport) { CHECKED_AT }
        val result = repository.discoverNode(
            ADDRESS, TOKEN, FAKE_CERT, NODE,
            listOf(mount("denied", "vztmpl"), mount("local", "vztmpl")),
            checkedAt = CHECKED_AT,
        )

        assertTrue(result.discovery.partial)
        assertEquals(1, result.discovery.failedReads)
        assertEquals(
            listOf("debian-12.tar.zst"),
            result.discovery.templates.map { it.label },
        )
        assertEquals(listOf("vmbr0"), result.discovery.bridges)
        assertEquals(151L, result.nextId.suggested)
    }

    @Test
    fun anEmptyNodeStillReturnsAnHonestEmptyDiscovery() = runTest {
        val transport = FakeProxmoxTransport().apply {
            nextIdPayload = "151"
            nodeNetworksPayload = emptyList<Any?>()
        }
        val result = GuestChangesRepository(transport) { CHECKED_AT }.discoverNode(
            ADDRESS, TOKEN, FAKE_CERT, NODE, emptyList(), checkedAt = CHECKED_AT,
        )
        assertTrue(result.discovery.templates.isEmpty())
        assertTrue(result.discovery.isos.isEmpty())
        assertTrue(result.discovery.bridges.isEmpty())
        assertFalse(result.discovery.partial)
        assertNull(result.discovery.links.firstOrNull())
    }
}
