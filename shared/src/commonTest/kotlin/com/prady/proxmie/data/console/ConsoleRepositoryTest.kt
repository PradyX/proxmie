package com.prady.proxmie.data.console

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.console.ConsoleMode
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.testing.FAKE_CERT
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private val TOKEN = ApiToken("root@pve!companion", "synthetic-not-a-real-token")
private val NOW = Instant.parse("2026-11-03T12:00:00Z")
private val VM = GuestTarget("conn-1", "pve1", GuestKind.vm, 100)
private val LXC = GuestTarget("conn-1", "pve1", GuestKind.container, 101)

private fun payload() = mapOf("ticket" to "pve-root@pam-0-abc123", "port" to 5900, "user" to "root@pam")

class ConsoleRepositoryTest {

    @Test
    fun aTerminalTicketOpensForAVm() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = payload() }
        val session = ConsoleRepository(transport) { NOW }.openGuest(ADDRESS, TOKEN, FAKE_CERT, VM, ConsoleMode.terminal)
        assertEquals(5900, session.port)
        assertEquals(ConsoleMode.terminal, session.mode)
        assertFalse(session.nodeShell)
        assertEquals(listOf(ConsoleMode.terminal), transport.consoleModes)
    }

    @Test
    fun aGraphicalTicketOpensForAVm() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = payload() }
        val session = ConsoleRepository(transport) { NOW }.openGuest(ADDRESS, TOKEN, FAKE_CERT, VM, ConsoleMode.graphical)
        assertEquals(ConsoleMode.graphical, session.mode)
    }

    @Test
    fun aGraphicalConsoleIsRefusedForALxcBeforeAnyRequest() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = payload() }
        val failure = assertFailsWith<ConnectionFailure> {
            ConsoleRepository(transport) { NOW }.openGuest(ADDRESS, TOKEN, FAKE_CERT, LXC, ConsoleMode.graphical)
        }
        assertEquals(ConnectionProblem.unsupported, failure.problem)
        assertEquals(0, transport.consoleCalls)
    }

    @Test
    fun aNodeShellTicketIsMarkedAsOne() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = payload() }
        val session = ConsoleRepository(transport) { NOW }.openNodeShell(ADDRESS, TOKEN, FAKE_CERT, "pve1", "conn-1")
        assertTrue(session.nodeShell)
        assertEquals(ConsoleMode.terminal, session.mode)
        assertEquals(1, transport.consoleCalls)
    }

    @Test
    fun anUnusableTicketSurfacesAsAResponseFailure() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = mapOf("port" to 1) }
        val failure = assertFailsWith<ConnectionFailure> {
            ConsoleRepository(transport) { NOW }.openGuest(ADDRESS, TOKEN, FAKE_CERT, VM, ConsoleMode.terminal)
        }
        assertEquals(ConnectionProblem.response, failure.problem)
    }
}
