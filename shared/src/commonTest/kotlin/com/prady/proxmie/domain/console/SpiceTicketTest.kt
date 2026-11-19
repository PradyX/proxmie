package com.prady.proxmie.domain.console

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-19T10:00:00Z")
private val VM = GuestTarget("conn-1", "pve1", GuestKind.vm, 150)
private val CONTAINER = GuestTarget("conn-1", "pve1", GuestKind.container, 100)

/** The `.vv` fields Proxmox returns for a VM with a SPICE display. */
private fun answer(): Map<String, Any?> = mapOf(
    "host" to "10.0.0.5",
    "tls-port" to "61000",
    "port" to "60000",
    "host-subject" to "OU=PVE Cluster Node,O=Proxmox Virtual Environment,CN=pve1",
    "password" to "synthetic-ticket",
    "type" to "spice",
    "proxy" to "http://10.0.0.5:3128",
)

class SpiceTicketTest {

    @Test
    fun theTlsPortWinsWhenTheServerOffersBoth() {
        val ticket = parseSpiceTicket(answer(), VM, NOW)

        assertEquals("10.0.0.5:61000", ticket.endpoint)
        assertTrue(ticket.tls)
        assertEquals("CN=pve1", ticket.hostSubject?.substringAfterLast(","))
    }

    @Test
    fun aPlainOnlyAnswerIsAcceptedButNotTls() {
        val ticket = parseSpiceTicket(answer() - "tls-port", VM, NOW)

        assertEquals("10.0.0.5:60000", ticket.endpoint)
        assertFalse(ticket.tls)
    }

    @Test
    fun aTicketWithoutAPasswordIsRefused() {
        assertFailsWith<ConnectionFailure> {
            parseSpiceTicket(answer() - "password", VM, NOW)
        }
    }

    @Test
    fun aPortOutsideTheSocketRangeIsRefused() {
        assertFailsWith<ConnectionFailure> {
            parseSpiceTicket(answer() + ("tls-port" to "0"), VM, NOW)
        }
        assertFailsWith<ConnectionFailure> {
            parseSpiceTicket(answer() + ("tls-port" to "70000"), VM, NOW)
        }
    }

    @Test
    fun aContainerHasNoSpiceDisplay() {
        assertFailsWith<ConnectionFailure> { parseSpiceTicket(answer(), CONTAINER, NOW) }
    }

    @Test
    fun aMissingHostSubjectStaysUnknown() {
        val ticket = parseSpiceTicket(answer() - "host-subject", VM, NOW)

        assertNull(ticket.hostSubject)
    }

    @Test
    fun thePasswordNeverAppearsInTheTicketText() {
        val ticket = parseSpiceTicket(answer(), VM, NOW)

        assertFalse(ticket.toString().contains("synthetic-ticket"))
        assertTrue(ticket.toString().contains("10.0.0.5:61000"))
    }
}
