package com.prady.proxmie.domain.operations

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.testing.FAKE_CERT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-03T12:00:00Z")

private fun guest(
    status: GuestStatus = GuestStatus.running,
    template: Boolean = false,
    lock: String? = null,
    id: Long = 100,
) = LiveGuest(
    connectionId = "conn-1",
    id = id,
    kind = GuestKind.vm,
    node = "pve1",
    name = "web",
    status = status,
    template = template,
    metrics = ResourceMetrics(),
    lock = lock,
)

private fun verification(permissions: Map<String, Set<String>>) = ConnectionVerification(
    version = "9.1.2",
    release = "9.1",
    permissions = permissions,
    checkedAt = NOW,
    activeUrl = "https://pve.lab:8006",
    certificate = FAKE_CERT,
)

private fun availability(
    guest: LiveGuest,
    action: GuestAction,
    fresh: Boolean = true,
    hasPower: Boolean = true,
    busy: Boolean = false,
    blocked: Boolean = false,
) = GuestActionRules.availability(guest, action, fresh, hasPower, busy, blocked)

class GuestActionAvailabilityTest {

    @Test
    fun aRunningGuestOffersShutdownAndRebootOnly() {
        val running = guest(GuestStatus.running)

        assertFalse(availability(running, GuestAction.start).enabled)
        assertEquals("Start · Already running.", availability(running, GuestAction.start).hint)
        assertTrue(availability(running, GuestAction.shutdown).enabled)
        assertTrue(availability(running, GuestAction.reboot).enabled)
    }

    @Test
    fun aStoppedGuestOffersStartOnly() {
        val stopped = guest(GuestStatus.stopped)

        assertTrue(availability(stopped, GuestAction.start).enabled)
        assertFalse(availability(stopped, GuestAction.shutdown).enabled)
        assertFalse(availability(stopped, GuestAction.reboot).enabled)
        assertEquals(
            "Graceful shutdown · Already stopped.",
            availability(stopped, GuestAction.shutdown).hint,
        )
    }

    @Test
    fun rebootUsesTheReferenceLabelAndWarning() {
        assertEquals("Reboot", GuestAction.reboot.label)
        assertEquals(
            "This asks the guest to reboot and can apply pending configuration changes. " +
                "Its services will be interrupted while it restarts. Proxmie tracks the " +
                "server task and refreshes its status; if it does not respond, no forced " +
                "reset is sent.",
            GuestAction.reboot.consequence,
        )
    }

    @Test
    fun everyActionIsBlockedWhileTheActionJournalIsBusy() {
        val running = guest()

        assertEquals(
            "Start · Wait for the current check or review Activity.",
            availability(running, GuestAction.start, busy = true).hint,
        )
        assertEquals(
            "Reboot · Wait for the current check or review Activity.",
            availability(running, GuestAction.reboot, blocked = true).hint,
        )
    }

    @Test
    fun aMissingPowerGrantWinsOverThePowerStateHint() {
        val running = guest()

        val result = availability(running, GuestAction.start, hasPower = false)
        assertFalse(result.enabled)
        assertEquals("Start · VM.PowerMgmt is required for this VM or LXC.", result.hint)
    }

    @Test
    fun aStaleGuestIsGuardedBeforeAnythingElse() {
        val stopped = guest(GuestStatus.stopped)

        assertEquals(
            "Start · Refresh the VM or LXC first.",
            availability(stopped, GuestAction.start, fresh = false, hasPower = false).hint,
        )
    }

    @Test
    fun templatesLocksAndUnknownStatesStayExplainable() {
        assertEquals(
            "Start · Templates cannot use power actions.",
            availability(guest(template = true), GuestAction.start).hint,
        )
        assertEquals(
            "Start · Locked by the server.",
            availability(guest(lock = "backup"), GuestAction.start).hint,
        )
        assertEquals(
            "Start · Current state is unknown.",
            availability(guest(GuestStatus.unknown), GuestAction.start).hint,
        )
    }

    @Test
    fun theDetailIssueUsesTheFullReadOnlyGuidance() {
        val issue = GuestActionRules.detailIssue(guest(), fresh = true, hasPower = false)
        assertTrue(issue!!.startsWith("Your sign-in is read-only."))
        assertEquals(
            "Refresh the VM or LXC before a power action.",
            GuestActionRules.detailIssue(guest(), fresh = false, hasPower = true),
        )
    }

    @Test
    fun powerGrantFallsBackFromTheGuestPathToTheClusterRoot() {
        assertEquals(
            true,
            GuestActionRules.powerGranted(
                verification(mapOf("/vms/100" to setOf("VM.PowerMgmt"))),
                100,
            ),
        )
        assertEquals(
            true,
            GuestActionRules.powerGranted(
                verification(mapOf("/vms" to setOf("VM.PowerMgmt"))),
                100,
            ),
        )
        assertEquals(
            true,
            GuestActionRules.powerGranted(
                verification(mapOf("/" to setOf("VM.PowerMgmt"))),
                100,
            ),
        )
        assertEquals(
            false,
            GuestActionRules.powerGranted(
                verification(mapOf("/vms/101" to setOf("VM.PowerMgmt"))),
                100,
            ),
        )
        assertEquals(false, GuestActionRules.powerGranted(null, 100))
    }
}
