package com.prady.proxmie.domain.changes

import com.prady.proxmie.data.changes.ChangeParser
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val DIGEST = "c".repeat(40)
private val VM = GuestTarget("conn-1", "pve1", GuestKind.vm, 130)
private val LXC = GuestTarget("conn-1", "pve1", GuestKind.container, 131)

private fun guest(
    target: GuestTarget = LXC,
    config: Map<String, Any?>,
): GuestConfiguration = GuestConfiguration.parse(
    target,
    mapOf(
        "configuration" to (mapOf("digest" to DIGEST) + config),
        "current" to mapOf("vmid" to target.id, "status" to "running"),
        "pending" to emptyList<Any>(),
        "permissions" to mapOf("/vms/${target.id}" to mapOf("VM.Config.Options" to 1)),
    ),
)

class DnsOptionsTest {

    @Test
    fun acceptsIpv4AndIpv6ResolverLists() {
        assertTrue(DnsOptions.validServers("1.1.1.1"))
        assertTrue(DnsOptions.validServers("1.1.1.1 9.9.9.9"))
        assertTrue(DnsOptions.validServers("1.1.1.1,9.9.9.9"))
        assertTrue(DnsOptions.validServers("2606:4700:4700::1111"))
        assertTrue(DnsOptions.validServers("::1"))
        assertEquals("1.1.1.1 9.9.9.9", DnsOptions.normaliseServers("  1.1.1.1 ,  9.9.9.9 "))
    }

    @Test
    fun refusesAddressesProxmoxWouldReject() {
        assertFalse(DnsOptions.validServers(""))
        assertFalse(DnsOptions.validServers("1.1.1"))
        assertFalse(DnsOptions.validServers("999.1.1.1"))
        assertFalse(DnsOptions.validServers("dns.local"))
        assertFalse(DnsOptions.validServers("1.1.1.1\n2.2.2.2;rm"))
        assertFalse(DnsOptions.validServers((1..9).joinToString(" ") { "10.0.0.$it" }))
    }

    @Test
    fun oneBoxHoldsOneAddress() {
        assertTrue(DnsOptions.validAddress("1.1.1.1"))
        assertTrue(DnsOptions.validAddress("2606:4700:4700::1111"))
        assertFalse(DnsOptions.validAddress("1.1.1.1 8.8.8.8"))
        assertFalse(DnsOptions.validAddress(""))
    }

    @Test
    fun composesTheFieldsIntoTheStoredString() {
        assertEquals("1.1.1.1 8.8.8.8", DnsOptions.compose("1.1.1.1", " 8.8.8.8 ", ""))
        assertEquals("8.8.8.8", DnsOptions.compose("", "8.8.8.8"))
        assertEquals("", DnsOptions.compose("", ""))
        // Resolvers the guest already held beyond the two fields survive a write.
        assertEquals("1.1.1.1 9.9.9.9 149.112.112.112", DnsOptions.compose("1.1.1.1", "9.9.9.9", "149.112.112.112"))
    }

    @Test
    fun acceptsASingleDomainAndNormalisesItsRootDot() {
        assertTrue(DnsOptions.validSearchDomain("lan"))
        assertTrue(DnsOptions.validSearchDomain("corp.example.com"))
        assertTrue(DnsOptions.validSearchDomain("host-1.lan."))
        assertEquals("corp.example.com", DnsOptions.normaliseSearchDomain(" corp.example.com. "))
    }

    @Test
    fun refusesMalformedDomains() {
        assertFalse(DnsOptions.validSearchDomain(""))
        assertFalse(DnsOptions.validSearchDomain("bad_domain.lan"))
        assertFalse(DnsOptions.validSearchDomain("-lead.lan"))
        assertFalse(DnsOptions.validSearchDomain("a".repeat(254)))
    }
}

class DnsEditingTest {

    @Test
    fun writesAndClearsBothKeys() {
        val guest = guest(config = mapOf("hostname" to "dns", "nameserver" to "1.1.1.1"))

        assertEquals(
            mapOf("searchdomain" to "corp.example.com"),
            guest.edits(mapOf("searchdomain" to "corp.example.com")),
        )
        assertEquals(
            mapOf("delete" to "nameserver"),
            guest.edits(mapOf("delete" to "nameserver")),
        )
    }

    @Test
    fun anUnchangedResolverListIsNotAChange() {
        val guest = guest(config = mapOf("hostname" to "dns", "nameserver" to "1.1.1.1 9.9.9.9"))
        assertTrue(guest.edits(mapOf("nameserver" to "1.1.1.1 9.9.9.9")).isEmpty())
    }

    @Test
    fun aKeyTheGuestDoesNotHoldCannotBeDeleted() {
        val guest = guest(config = mapOf("hostname" to "dns"))
        assertFailsWith<ConnectionFailure> { guest.edits(mapOf("delete" to "nameserver")) }
    }

    @Test
    fun malformedDnsValuesNeverLeaveTheDevice() {
        val guest = guest(config = mapOf("hostname" to "dns"))
        assertFailsWith<ConnectionFailure> { guest.edits(mapOf("nameserver" to "dns.local")) }
        assertFailsWith<ConnectionFailure> { guest.edits(mapOf("searchdomain" to "bad_domain")) }
    }

    @Test
    fun theParserAcceptsDnsAndItsDetach() {
        ChangeParser.validateBody(
            LXC,
            GuestChangeKind.edit,
            mapOf(
                "digest" to DIGEST,
                "nameserver" to "1.1.1.1 9.9.9.9",
                "searchdomain" to "corp.example.com",
                "delete" to "searchdomain",
            ),
        )
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(
                LXC,
                GuestChangeKind.edit,
                mapOf("digest" to DIGEST, "nameserver" to "not-an-address"),
            )
        }
        assertFailsWith<ConnectionFailure> {
            ChangeParser.validateBody(
                LXC,
                GuestChangeKind.edit,
                mapOf("digest" to DIGEST, "delete" to "cipassword"),
            )
        }
    }

    @Test
    fun aVmOffersDnsOnlyWithACloudInitDrive() {
        val plain = guest(
            target = VM,
            config = mapOf(
                "name" to "web",
                "scsi0" to "local-lvm:vm-130-disk-0,size=8G",
            ),
        )
        assertFalse(plain.cloudInit)

        val cloud = guest(
            target = VM,
            config = mapOf(
                "name" to "web",
                "scsi0" to "local-lvm:vm-130-disk-0,size=8G",
                "ide2" to "local-lvm:vm-130-cloudinit,media=cdrom",
                "nameserver" to "1.1.1.1",
            ),
        )
        assertTrue(cloud.cloudInit)
        assertEquals("1.1.1.1", cloud.nameserver)
    }

    @Test
    fun anLxcReadsItsDns() {
        val guest = guest(
            config = mapOf(
                "hostname" to "dns",
                "nameserver" to "1.1.1.1 9.9.9.9",
                "searchdomain" to "lan",
            ),
        )
        assertEquals("1.1.1.1 9.9.9.9", guest.nameserver)
        assertEquals("lan", guest.searchdomain)
    }
}
