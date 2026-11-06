package com.prady.proxmie.domain.console

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.TicketAuthentication
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-03T12:00:00Z")
private val SERVER = "https://pve.lab:8006"

private fun session(
    target: GuestTarget,
    ticket: String = "PVE:root@pam:abc::sig+=",
    port: Int = 5900,
    nodeShell: Boolean = false,
) = ConsoleSession(
    target = target,
    mode = ConsoleMode.terminal,
    port = port,
    user = "root@pam",
    ticket = ticket,
    password = null,
    issuedAt = NOW,
    nodeShell = nodeShell,
)

class ConsoleProtocolTest {

    @Test
    fun aContainerSocketUsesTheDocumentedPathAndEncodedTicket() {
        val target = GuestTarget("conn-1", "pve1", GuestKind.container, 101)
        assertEquals(
            "wss://pve.lab:8006/api2/json/nodes/pve1/lxc/101/vncwebsocket" +
                "?port=5900&vncticket=PVE%3Aroot%40pam%3Aabc%3A%3Asig%2B%3D",
            ConsoleProtocol.socketUrl(SERVER, session(target)),
        )
    }

    @Test
    fun aVmSocketUsesTheQemuKind() {
        val target = GuestTarget("conn-1", "pve1", GuestKind.vm, 100)
        assertTrue(
            ConsoleProtocol.socketUrl(SERVER, session(target))
                .contains("/nodes/pve1/qemu/100/vncwebsocket?port=5900"),
        )
    }

    @Test
    fun aNodeShellSocketHasNoGuestSegment() {
        val target = GuestTarget("conn-1", "pve1", GuestKind.container, 0)
        assertEquals(
            "wss://pve.lab:8006/api2/json/nodes/pve1/vncwebsocket" +
                "?port=5900&vncticket=PVE%3Aroot%40pam%3Aabc%3A%3Asig%2B%3D",
            ConsoleProtocol.socketUrl(SERVER, session(target, nodeShell = true)),
        )
    }

    @Test
    fun aPlainHttpServerDowngradesToWsRatherThanClaimingWss() {
        val target = GuestTarget("conn-1", "pve1", GuestKind.container, 101)
        assertTrue(
            ConsoleProtocol.socketUrl("http://pve.lab:8006", session(target))
                .startsWith("ws://pve.lab:8006/"),
        )
    }

    @Test
    fun aTicketProfileSendsItsCookieAndOriginButNoCsrfOnAnUpgrade() {
        val issuedHex = NOW.epochSeconds.toString(16)
        val ticket = TicketAuthentication.parse(
            mapOf(
                "ticket" to "PVE:root@pam:$issuedHex::syntheticSignature",
                "CSRFPreventionToken" to "abcdef01:syntheticToken",
                "username" to "root@pam",
            ),
            "root@pam",
            NOW,
        )
        val headers = ConsoleProtocol.handshakeHeaders(ticket, "https://pve.lab:8006")
        assertTrue(headers.getValue("Cookie").startsWith("PVEAuthCookie=PVE"))
        assertNull(headers["CSRFPreventionToken"])
        assertEquals("https://pve.lab:8006", headers.getValue("Origin"))
    }

    @Test
    fun aTokenProfileSendsItsAuthorizationAndOrigin() {
        val headers = ConsoleProtocol.handshakeHeaders(
            ApiToken("root@pve!app", "synthetic-not-a-real-secret"),
            "https://pve.lab:8006",
        )
        assertEquals(
            "PVEAPIToken=root@pve!app=synthetic-not-a-real-secret",
            headers.getValue("Authorization"),
        )
        assertEquals("https://pve.lab:8006", headers.getValue("Origin"))
    }

    @Test
    fun percentEncodingIsRfc3986AndUtf8Aware() {
        assertEquals("a-b._~", ConsoleProtocol.encode("a-b._~"))
        assertEquals("%3A%40%2B%3D%26", ConsoleProtocol.encode(":@+=&"))
        assertEquals("%C3%A9", ConsoleProtocol.encode("é"))
    }

    @Test
    fun ctrlMapsToControlCharactersAndReleasesAsAWholeChord() {
        assertEquals("\u0003", applyConsoleModifiers("c", ctrl = true, alt = false))
        assertEquals("\u007f", applyConsoleModifiers("?", ctrl = true, alt = false))
        assertEquals("\u0000", applyConsoleModifiers("@", ctrl = true, alt = false))
        assertEquals("\u001bx", applyConsoleModifiers("x", ctrl = false, alt = true))
        assertEquals("\u0001", applyConsoleModifiers("A", ctrl = true, alt = false))
        assertEquals("plain", applyConsoleModifiers("plain", ctrl = false, alt = false))
    }

    @Test
    fun aSocketUrlWithoutAHostIsRefused() {
        val target = GuestTarget("conn-1", "pve1", GuestKind.container, 101)
        assertFailsWith<IllegalArgumentException> {
            ConsoleProtocol.socketUrl("https://", session(target))
        }
    }
}
