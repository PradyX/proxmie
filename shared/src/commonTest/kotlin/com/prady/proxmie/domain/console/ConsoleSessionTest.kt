package com.prady.proxmie.domain.console

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-03T12:00:00Z")
private val TARGET = GuestTarget("conn-1", "pve1", GuestKind.vm, 100)

private fun payload(ticket: Any? = "pve-root@pam-0-abc123", port: Any? = 5900, user: Any? = "root@pam") =
    mapOf("ticket" to ticket, "port" to port, "user" to user)

class ConsoleSessionTest {

    @Test
    fun aWellFormedTicketParsesAndExpiresAfterTwoMinutes() {
        val session = parseConsoleSession(payload(), TARGET, ConsoleMode.terminal, NOW)
        assertEquals(5900, session.port)
        assertEquals("root@pam", session.user)
        assertEquals(TARGET, session.target)
        assertTrue(session.usableAt(NOW))
        assertFalse(session.usableAt(NOW + 121.seconds))
    }

    @Test
    fun aNonMapPayloadIsRefused() {
        assertFailsWith<ConnectionFailure> {
            parseConsoleSession("ticket", TARGET, ConsoleMode.terminal, NOW)
        }
    }

    @Test
    fun aMissingTicketIsRefused() {
        assertFailsWith<ConnectionFailure> {
            parseConsoleSession(payload(ticket = null), TARGET, ConsoleMode.terminal, NOW)
        }
    }

    @Test
    fun aWhitespaceTicketIsRefused() {
        assertFailsWith<ConnectionFailure> {
            parseConsoleSession(payload(ticket = "abc def"), TARGET, ConsoleMode.terminal, NOW)
        }
    }

    @Test
    fun anOutOfRangePortIsRefused() {
        assertFailsWith<ConnectionFailure> {
            parseConsoleSession(payload(port = 70000), TARGET, ConsoleMode.terminal, NOW)
        }
        assertFailsWith<ConnectionFailure> {
            parseConsoleSession(payload(port = "5900"), TARGET, ConsoleMode.terminal, NOW)
        }
    }

    @Test
    fun anUnnamedUserIsRefused() {
        assertFailsWith<ConnectionFailure> {
            parseConsoleSession(payload(user = ""), TARGET, ConsoleMode.terminal, NOW)
        }
    }

    @Test
    fun modesHaveDistinctLabels() {
        assertEquals("Terminal", ConsoleMode.terminal.label)
        assertEquals("Graphical console", ConsoleMode.graphical.label)
    }
}
