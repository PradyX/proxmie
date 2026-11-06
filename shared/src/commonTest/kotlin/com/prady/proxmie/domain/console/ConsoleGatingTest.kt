package com.prady.proxmie.domain.console

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.testing.FAKE_CERT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-03T12:00:00Z")

private fun guest(
    kind: GuestKind = GuestKind.container,
    status: GuestStatus = GuestStatus.running,
    template: Boolean = false,
) = LiveGuest(
    connectionId = "conn-1",
    id = 101,
    kind = kind,
    node = "pve1",
    name = "adguard",
    status = status,
    template = template,
    metrics = ResourceMetrics(),
)

private fun verification(vararg grants: String) = ConnectionVerification(
    version = "9.1.2",
    release = "9.1",
    permissions = mapOf("/" to grants.toSet()),
    checkedAt = NOW,
    activeUrl = "https://pve.lab:8006",
    certificate = FAKE_CERT,
)

class ConsoleGatingTest {

    @Test
    fun aContainerOffersATerminalAndAVmOnlyItsDisplay() {
        assertEquals(ConsoleMode.terminal, consoleModeFor(guest()))
        assertEquals(ConsoleMode.graphical, consoleModeFor(guest(kind = GuestKind.vm)))
    }

    @Test
    fun aRunningContainerWithTheGrantAndFreshInventoryIsOpenable() {
        assertNull(
            consoleBlockedReason(
                guest = guest(),
                fresh = true,
                ownedConnectionId = "conn-1",
                connected = true,
                verification = verification("VM.Console"),
                mode = ConsoleMode.terminal,
            ),
        )
    }

    @Test
    fun aStoppedGuestIsReportedBeforeAnyNetworkReason() {
        val reason = consoleBlockedReason(
            guest = guest(status = GuestStatus.stopped),
            fresh = true,
            ownedConnectionId = "conn-1",
            connected = false,
            verification = null,
            mode = ConsoleMode.terminal,
        )
        assertNotNull(reason)
        assertTrue(reason.contains("not running"))
        assertTrue(reason.contains("never starts"))
    }

    @Test
    fun aTemplateHasNoConsole() {
        val reason = consoleBlockedReason(
            guest = guest(template = true),
            fresh = true,
            ownedConnectionId = "conn-1",
            connected = true,
            verification = verification("VM.Console"),
            mode = ConsoleMode.terminal,
        )
        assertTrue(reason!!.contains("Templates"))
    }

    @Test
    fun staleInventoryBlocksBeforeACredentialIsUsed() {
        val reason = consoleBlockedReason(
            guest = guest(),
            fresh = false,
            ownedConnectionId = "conn-1",
            connected = true,
            verification = verification("VM.Console"),
            mode = ConsoleMode.terminal,
        )
        assertTrue(reason!!.contains("Refresh the inventory"))
    }

    @Test
    fun aDifferentServerOwnsTheGuest() {
        val reason = consoleBlockedReason(
            guest = guest(),
            fresh = true,
            ownedConnectionId = "server-other",
            connected = true,
            verification = verification("VM.Console"),
            mode = ConsoleMode.terminal,
        )
        assertTrue(reason!!.contains("Select the server"))
    }

    @Test
    fun aMissingConsoleGrantIsNamed() {
        val reason = consoleBlockedReason(
            guest = guest(),
            fresh = true,
            ownedConnectionId = "conn-1",
            connected = true,
            verification = verification("Sys.Audit"),
            mode = ConsoleMode.terminal,
        )
        assertTrue(reason!!.contains("VM.Console"))
    }

    @Test
    fun aVmDisplayIsUnavailableUntilTheRfbRendererExists() {
        val reason = consoleBlockedReason(
            guest = guest(kind = GuestKind.vm),
            fresh = true,
            ownedConnectionId = "conn-1",
            connected = true,
            verification = verification("VM.Console"),
            mode = ConsoleMode.graphical,
        )
        assertTrue(reason!!.contains("RFB"))
    }

    @Test
    fun grantLookupsCoverThePathHierarchy() {
        assertTrue(hasConsoleGrant(verification("VM.Console"), 101))
        assertTrue(
            hasConsoleGrant(
                verification("VM.Console").copy(
                    permissions = mapOf("/vms/101" to setOf("VM.Console")),
                ),
                101,
            ),
        )
        assertTrue(
            !hasConsoleGrant(
                verification("VM.Console").copy(
                    permissions = mapOf("/vms/999" to setOf("VM.Console")),
                ),
                101,
            ),
        )
    }
}
