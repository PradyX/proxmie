package com.prady.proxmie.domain.companion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-06T12:00:00Z")

private fun window(
    title: String = "Upgrade pve1",
    note: String? = null,
    startsAt: Instant? = null,
    expiresAt: Instant = NOW + 4.hours,
    steps: List<String> = listOf("Confirm backups ran", "Drain guests"),
) = MaintenanceWindow.parse(
    id = "m1",
    title = title,
    note = note,
    startsAt = startsAt,
    expiresAt = expiresAt,
    now = NOW,
    steps = steps,
)

class MaintenanceWindowTest {

    @Test
    fun aTypedWindowIsCleanedAndKeepsItsSteps() {
        val parsed = assertNotNull(window(title = "  Upgrade pve1  ", steps = listOf("  step one ", "", "step two")))
        assertEquals("Upgrade pve1", parsed.title)
        assertEquals(2, parsed.steps.size)
        assertEquals("step one", parsed.steps.first().text)
        assertEquals(0, parsed.doneSteps)
        assertEquals(MaintenanceStatus.Active, parsed.statusAt(NOW))
    }

    @Test
    fun anExpiredWindowIsRefusedButALoadedOneStays() {
        assertNull(window(expiresAt = NOW))
        assertNull(window(expiresAt = NOW - 1.minutes))

        val stored = assertNotNull(window(expiresAt = NOW + 2.hours))
        val loaded = MaintenanceWindow.fromStored(stored.toStored())
        assertNotNull(loaded)
        assertEquals(MaintenanceStatus.Active, loaded.statusAt(NOW))
        assertEquals(MaintenanceStatus.Expired, loaded.statusAt(NOW + 2.hours))
    }

    @Test
    fun statusChangesExactlyAtItsBoundaries() {
        val scheduled = assertNotNull(window(startsAt = NOW + 1.hours, expiresAt = NOW + 3.hours))
        assertEquals(MaintenanceStatus.Scheduled, scheduled.statusAt(NOW))
        assertEquals(MaintenanceStatus.Scheduled, scheduled.statusAt(NOW + 59.minutes))
        assertEquals(MaintenanceStatus.Active, scheduled.statusAt(NOW + 1.hours))
        assertEquals(MaintenanceStatus.Active, scheduled.statusAt(NOW + 3.hours - 1.minutes))
        assertEquals(MaintenanceStatus.Expired, scheduled.statusAt(NOW + 3.hours))
    }

    @Test
    fun invalidInputIsRefusedRatherThanGuessed() {
        assertNull(window(title = "   "))
        assertNull(window(title = "x".repeat(81)))
        assertNull(window(note = "   "))
        assertNull(window(note = "x".repeat(401)))
        assertNull(window(startsAt = NOW + 4.hours, expiresAt = NOW + 4.hours))
        assertNull(window(startsAt = NOW + 5.hours, expiresAt = NOW + 4.hours))
        assertNull(window(steps = List(11) { "step $it" }))
        assertNull(window(steps = listOf("x".repeat(121))))
        assertNull(
            MaintenanceWindow.parse(
                id = "",
                title = "Upgrade",
                note = null,
                startsAt = null,
                expiresAt = NOW + 1.hours,
                now = NOW,
                steps = emptyList(),
            ),
        )
    }

    @Test
    fun aWindowWithATenStepNoteAndFullChecklistSurvivesAStoredRoundTrip() {
        val full = assertNotNull(
            window(
                title = "Upgrade the cluster",
                note = "n".repeat(400),
                steps = List(10) { "s".repeat(120) },
            ),
        )
        val restored = assertNotNull(MaintenanceWindow.fromStored(full.toStored()))
        assertEquals(full.title, restored.title)
        assertEquals(full.note, restored.note)
        assertEquals(10, restored.steps.size)
        assertEquals(full.expiresAt, restored.expiresAt)
        assertEquals(full.id, restored.id)
    }

    @Test
    fun aStoredRowWithABadFieldIsDropped() {
        val stored = assertNotNull(window()).toStored()
        assertNull(MaintenanceWindow.fromStored(stored.copy(title = " ")))
        assertNull(MaintenanceWindow.fromStored(stored.copy(steps = List(11) { StoredMaintenanceStep("s$it", "step") })))
        assertNull(
            MaintenanceWindow.fromStored(
                stored.copy(
                    startsAt = stored.expiresAt,
                ),
            ),
        )
    }

    @Test
    fun theExpirySentenceNamesTheStateAndAClock() {
        val active = assertNotNull(window(expiresAt = NOW + 3.hours + 10.minutes))
        assertEquals("Expires in 3 h 10 min (at 15:10 UTC)", maintenanceExpiryLabel(active, NOW))

        val scheduled = assertNotNull(window(startsAt = NOW + 1.hours, expiresAt = NOW + 5.hours))
        assertTrue(maintenanceExpiryLabel(scheduled, NOW).startsWith("Starts in 1 h 0 min"))

        val expired = assertNotNull(window(expiresAt = NOW + 2.hours))
        assertEquals(
            "Expired 2 h 0 min ago (was due 14:00 UTC)",
            maintenanceExpiryLabel(expired, NOW + 4.hours),
        )
    }

    @Test
    fun togglingAStepChangesOnlyThatStep() {
        val parsed = assertNotNull(window())
        val toggled = parsed.withSteps(
            parsed.steps.mapIndexed { index, step ->
                if (index == 0) step.toggled() else step
            },
        )
        assertEquals(1, toggled.doneSteps)
        assertEquals(false, toggled.steps[1].done)
        assertEquals(parsed.title, toggled.title)
    }
}
