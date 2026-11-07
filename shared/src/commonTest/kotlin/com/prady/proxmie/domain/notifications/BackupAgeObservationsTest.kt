package com.prady.proxmie.domain.notifications

import com.prady.proxmie.domain.companion.BackupEvidence
import com.prady.proxmie.domain.companion.BriefBackupCoverage
import com.prady.proxmie.domain.companion.BriefBackupTask
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.inventory.ResourceMetrics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-07T12:00:00Z")
private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

private fun guest(
    id: Long = 101,
    node: String = "pve1",
    status: GuestStatus = GuestStatus.running,
    template: Boolean = false,
) = LiveGuest(
    connectionId = CONNECTION,
    id = id,
    kind = GuestKind.vm,
    node = node,
    name = "guest-$id",
    status = status,
    template = template,
    metrics = ResourceMetrics(),
)

private fun inventory(
    vararg guests: LiveGuest,
    nodes: List<String> = listOf("pve1"),
    partial: Boolean = false,
) = LiveInventory(
    connectionId = CONNECTION,
    sourceUrl = "https://pve.lab:8006",
    checkedAt = NOW,
    nodes = nodes.map { LiveNode(it, NodeStatus.online, ResourceMetrics()) },
    guests = guests.toList(),
    skippedRows = if (partial) 1 else 0,
)

private fun evidence(
    tasks: List<BriefBackupTask> = emptyList(),
    coverage: List<BriefBackupCoverage> = listOf(
        BriefBackupCoverage(
            complete = true,
            node = "pve1",
            from = NOW - 8.days,
            through = NOW,
        ),
    ),
) = BackupEvidence(
    connectionId = CONNECTION,
    checkedAt = NOW,
    tasks = tasks,
    coverage = coverage,
)

private fun preferences(
    protected: Set<String> = setOf("vm-101"),
    days: Int = 1,
    samples: Int = 2,
) = NotificationPreferences(
    health = HealthPolicy(
        protectedGuests = protected,
        backupAgeDays = days,
        samples = samples,
    ),
)

private fun observation(
    inventory: LiveInventory,
    evidence: BackupEvidence,
    preferences: NotificationPreferences = preferences(),
): AlertObservation.Health =
    backupAgeObservations(CONNECTION, inventory, preferences, evidence, NOW).single() as AlertObservation.Health

class BackupAgeObservationsTest {

    @Test
    fun aCleanReadableWindowWithNoMatchingTaskIsOverdue() {
        val result = observation(inventory(guest()), evidence())

        assertEquals(AlertCode.BackupOverdue, result.code)
        assertEquals("age:$CONNECTION:vm-101", result.key)
        assertEquals(AlertCode.BackupAgeUnknown, result.initialCode)
        assertTrue(result.initialEvent)
        assertEquals(2, result.confirmations)
        assertTrue("guidance" in result.detail)
    }

    @Test
    fun aSuccessfulTaskNamingTheGuestIsRecentEvidence() {
        val result = observation(
            inventory(guest()),
            evidence(
                tasks = listOf(
                    BriefBackupTask(
                        startedAt = NOW - 2.hours,
                        node = "pve1",
                        result = "succeeded",
                        durationSeconds = 600,
                        guestId = 101,
                    ),
                ),
            ),
        )

        assertEquals(AlertCode.BackupRecent, result.code)
        assertTrue("not a restore check" in result.detail)
    }

    @Test
    fun aTaskForAnotherGuestOrNodeDoesNotCountAsEvidence() {
        val otherGuest = observation(
            inventory(guest()),
            evidence(
                tasks = listOf(
                    BriefBackupTask(
                        startedAt = NOW - 1.hours,
                        node = "pve1",
                        result = "succeeded",
                        durationSeconds = 60,
                        guestId = 999,
                    ),
                ),
            ),
        )
        assertEquals(AlertCode.BackupOverdue, otherGuest.code)

        val otherNode = observation(
            inventory(guest()),
            evidence(
                tasks = listOf(
                    BriefBackupTask(
                        startedAt = NOW - 1.hours,
                        node = "pve2",
                        result = "succeeded",
                        durationSeconds = 60,
                        guestId = 101,
                    ),
                ),
            ),
        )
        assertEquals(AlertCode.BackupOverdue, otherNode.code)
    }

    @Test
    fun anOldSuccessOutsideTheSelectedIntervalIsNotRecent() {
        val result = observation(
            inventory(guest()),
            evidence(
                tasks = listOf(
                    BriefBackupTask(
                        startedAt = NOW - 3.days,
                        node = "pve1",
                        result = "succeeded",
                        durationSeconds = 60,
                        guestId = 101,
                    ),
                ),
            ),
            preferences(days = 1),
        )

        assertEquals(AlertCode.BackupOverdue, result.code)
    }

    @Test
    fun incompleteCoverageOrAPartialInventoryLeavesAgeUnknown() {
        val incomplete = observation(
            inventory(guest()),
            evidence(
                coverage = listOf(
                    BriefBackupCoverage(
                        complete = false,
                        node = "pve1",
                        from = NOW - 8.days,
                        through = NOW,
                    ),
                ),
            ),
        )
        assertEquals(AlertCode.BackupAgeUnknown, incomplete.code)

        val partial = observation(inventory(guest(), partial = true), evidence())
        assertEquals(AlertCode.BackupAgeUnknown, partial.code)

        val stale = observation(
            inventory(guest()),
            evidence(
                coverage = listOf(
                    BriefBackupCoverage(
                        complete = true,
                        node = "pve1",
                        from = NOW - 8.days,
                        through = NOW - 10.minutes,
                    ),
                ),
            ),
        )
        assertEquals(AlertCode.BackupAgeUnknown, stale.code)
    }

    @Test
    fun aCoverageWindowThatDoesNotReachTheCutoffIsNotEnough() {
        val result = observation(
            inventory(guest()),
            evidence(
                coverage = listOf(
                    BriefBackupCoverage(
                        complete = true,
                        node = "pve1",
                        from = NOW - 12.hours,
                        through = NOW,
                    ),
                ),
            ),
            preferences(days = 1),
        )

        assertEquals(AlertCode.BackupAgeUnknown, result.code)
    }

    @Test
    fun anAmbiguousTaskMakesOverdueUnprovableEvenWhenCoverageIsComplete() {
        val unattributed = observation(
            inventory(guest()),
            evidence(
                tasks = listOf(
                    BriefBackupTask(
                        startedAt = NOW - 1.hours,
                        node = "pve1",
                        result = "succeeded",
                        durationSeconds = 60,
                        guestId = null,
                    ),
                ),
            ),
        )
        assertEquals(AlertCode.BackupAgeUnknown, unattributed.code)

        val unknownResult = observation(
            inventory(guest()),
            evidence(
                tasks = listOf(
                    BriefBackupTask(
                        startedAt = NOW - 1.hours,
                        node = "pve1",
                        result = "unknown",
                        guestId = 101,
                    ),
                ),
            ),
        )
        assertEquals(AlertCode.BackupAgeUnknown, unknownResult.code)

        val successWithoutEnd = observation(
            inventory(guest()),
            evidence(
                tasks = listOf(
                    BriefBackupTask(
                        startedAt = NOW - 1.hours,
                        node = "pve1",
                        result = "succeeded",
                        durationSeconds = null,
                        guestId = 101,
                    ),
                ),
            ),
        )
        assertEquals(AlertCode.BackupAgeUnknown, successWithoutEnd.code)
    }

    @Test
    fun onlySelectedNonTemplateGuestsAreObserved() {
        val result = backupAgeObservations(
            CONNECTION,
            inventory(
                guest(id = 101),
                guest(id = 102),
                guest(id = 103, template = true),
            ),
            preferences(protected = setOf("vm-101", "vm-102", "vm-103")),
            evidence(),
            NOW,
        )

        assertEquals(setOf("vm-101", "vm-102"), result.map { it.key.substringAfterLast(':') }.toSet())
    }

    @Test
    fun noSelectionMeansNoObservationsAndNoWork() {
        assertTrue(
            backupAgeObservations(
                CONNECTION,
                inventory(guest()),
                preferences(protected = emptySet()),
                evidence(),
                NOW,
            ).isEmpty(),
        )
    }
}
