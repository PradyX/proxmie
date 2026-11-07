package com.prady.proxmie.domain.notifications

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val T0 = Instant.parse("2026-11-05T12:00:00Z")
private val evaluator = AlertEvaluator()

private fun preferences(
    samples: Int = 2,
    cooldown: Int = 15,
    storage: Boolean = true,
    storagePercent: Int = 90,
    retention: Int = 30,
    muted: Set<NotificationCategory> = emptySet(),
    minimum: NotificationSeverity = NotificationSeverity.Warning,
    quiet: Boolean = false,
    criticalBypass: Boolean = false,
    snoozedUntil: Instant? = null,
    maintenanceUntil: Instant? = null,
): NotificationPreferences = NotificationPreferences(
    mutedCategories = muted,
    minimumSeverity = minimum,
    snoozedUntil = snoozedUntil,
    maintenanceUntil = maintenanceUntil,
    quietHours = quiet,
    quietStartMinutes = 22 * 60,
    quietEndMinutes = 7 * 60,
    criticalBypass = criticalBypass,
    retentionDays = retention,
    health = HealthPolicy(
        storagePressure = storage,
        storagePercent = storagePercent,
        samples = samples,
        cooldownMinutes = cooldown,
    ),
)

private fun storage(
    value: Double,
    at: Instant,
    key: String = "storage:a",
): AlertObservation.Threshold = AlertObservation.Threshold(
    key = key,
    code = AlertCode.StoragePressure,
    subject = "local on pve1",
    detail = "local is ${value.roundInt()}% full",
    observedAt = at,
    valuePercent = value,
    thresholdPercent = 90,
)

private fun condition(
    key: String,
    code: AlertCode,
    at: Instant,
    active: Boolean = true,
): AlertObservation.Condition = AlertObservation.Condition(
    key = key,
    code = code,
    subject = key,
    detail = key,
    observedAt = at,
    active = active,
)

private fun health(
    code: AlertCode,
    at: Instant,
    key: String = "guest:a",
    initialCode: AlertCode? = null,
    initialEvent: Boolean = false,
    confirmations: Int = 2,
    silent: Boolean = false,
): AlertObservation.Health = AlertObservation.Health(
    key = key,
    code = code,
    subject = key,
    detail = key,
    observedAt = at,
    initialCode = initialCode,
    initialEvent = initialEvent,
    confirmations = confirmations,
    silent = silent,
)

private fun pressure(
    value: Double,
    at: Instant,
    key: String = "storage:a",
): AlertObservation.Threshold = AlertObservation.Threshold(
    key = key,
    code = AlertCode.StoragePressure,
    subject = key,
    detail = key,
    observedAt = at,
    valuePercent = value,
    thresholdPercent = 90,
    normalCode = AlertCode.StorageNormal,
)

private fun evaluate(
    state: AlertState,
    observations: List<AlertObservation>,
    now: Instant,
    preferences: NotificationPreferences = preferences(),
    minuteOfDay: Int = 12 * 60,
    resolveMissing: Boolean = true,
): AlertEvaluation = evaluator.evaluate(
    preferences = preferences,
    observations = observations,
    previous = state,
    now = now,
    minuteOfDay = minuteOfDay,
    resolveMissing = resolveMissing,
)

private fun Double.roundInt(): Int = roundToInt()

class AlertEvaluatorTest {

    @Test
    fun thresholdEqualityConfirmsOnTheConfiguredConsecutiveSample() {
        val prefs = preferences(samples = 3)
        var state = AlertState()

        listOf(T0, T0 + 1.minutes, T0 + 2.minutes).forEachIndexed { index, at ->
            val result = evaluate(
                state,
                listOf(storage(90.0, at)),
                now = at,
                preferences = prefs,
            )
            state = result.state
            assertEquals(if (index < 2) 0 else 1, result.alerts.size)
        }

        val alert = state.alerts.single()
        assertEquals(AlertCode.StoragePressure, alert.code)
        assertTrue(alert.active)
        assertEquals(90, prefs.health.storagePercent)

        // Re-reading the same sample must not duplicate or re-confirm it.
        val repeated = evaluate(state, listOf(storage(90.0, T0 + 2.minutes)), T0 + 2.minutes, prefs)
        assertEquals(1, repeated.alerts.size)
        assertEquals(alert.id, repeated.alerts.single().id)
    }

    @Test
    fun consecutiveSamplesMustArriveInsideTheSampleWindow() {
        val prefs = preferences(samples = 2)
        var state = evaluate(
            AlertState(),
            listOf(storage(91.0, T0)),
            T0,
            prefs,
        ).state
        assertEquals(0, state.alerts.size)

        val tooLate = evaluate(
            state,
            listOf(storage(91.0, T0 + 4.minutes)),
            T0 + 4.minutes,
            prefs,
        ).state
        assertEquals(0, tooLate.alerts.size)

        val fresh = evaluate(
            tooLate,
            listOf(storage(91.0, T0 + 5.minutes)),
            T0 + 5.minutes,
            prefs,
        )
        assertEquals(1, fresh.alerts.size)
    }

    @Test
    fun hysteresisKeepsPressureActiveAtThresholdMinusTenAndRecoversBelowIt() {
        val prefs = preferences(samples = 2)
        var state = evaluate(AlertState(), listOf(storage(90.0, T0)), T0, prefs).state
        state = evaluate(state, listOf(storage(91.0, T0 + 1.minutes)), T0 + 1.minutes, prefs).state
        val alert = state.alerts.single()
        assertNull(alert.resolvedAt)

        val atBoundary = evaluate(
            state,
            listOf(storage(80.0, T0 + 2.minutes)),
            T0 + 2.minutes,
            prefs,
        )
        assertEquals(1, atBoundary.alerts.size)
        assertNull(atBoundary.alerts.single().resolvedAt)

        val recovered = evaluate(
            atBoundary.state,
            listOf(storage(79.9, T0 + 3.minutes)),
            T0 + 3.minutes,
            prefs,
        )
        assertNotNull(recovered.alerts.single().resolvedAt)
        assertTrue(recovered.state.watches.getValue("storage:a").active.not())
    }

    @Test
    fun cooldownBlocksANewEpisodeUntilItsExactExpiry() {
        val prefs = preferences(samples = 2, cooldown = 15)
        var state = evaluate(AlertState(), listOf(storage(90.0, T0)), T0, prefs).state
        val first = evaluate(state, listOf(storage(90.0, T0 + 1.minutes)), T0 + 1.minutes, prefs)
        assertEquals(1, first.alerts.size)
        state = evaluate(
            first.state,
            listOf(storage(79.0, T0 + 5.minutes)),
            T0 + 5.minutes,
            prefs,
        ).state
        assertNotNull(state.alerts.single().resolvedAt)

        state = evaluate(state, listOf(storage(90.0, T0 + 6.minutes)), T0 + 6.minutes, prefs).state
        state = evaluate(state, listOf(storage(90.0, T0 + 7.minutes)), T0 + 7.minutes, prefs).state
        assertEquals(1, state.alerts.size)
        assertTrue(state.watches.getValue("storage:a").active)
        assertEquals(false, state.watches.getValue("storage:a").announced)

        val atExpiry = evaluate(
            state,
            listOf(storage(90.0, T0 + 16.minutes)),
            T0 + 16.minutes,
            prefs,
        )
        assertEquals(2, atExpiry.alerts.size)
        assertNotEquals(atExpiry.alerts[0].id, atExpiry.alerts[1].id)
    }

    @Test
    fun snoozeSuppressesThenAdmitsTheStillActiveConditionAtExpiry() {
        val prefs = preferences(samples = 2, snoozedUntil = T0 + 10.minutes)
        var state = evaluate(AlertState(), listOf(storage(90.0, T0)), T0, prefs).state
        state = evaluate(state, listOf(storage(90.0, T0 + 1.minutes)), T0 + 1.minutes, prefs).state
        assertEquals(0, state.alerts.size)
        assertTrue(state.watches.getValue("storage:a").active)

        val after = evaluate(
            state,
            listOf(storage(90.0, T0 + 10.minutes)),
            T0 + 10.minutes,
            prefs,
        )
        assertEquals(1, after.alerts.size)
    }

    @Test
    fun maintenanceSuppressesThenAdmitsAtExpiry() {
        val prefs = preferences(samples = 2, maintenanceUntil = T0 + 10.minutes)
        var state = evaluate(AlertState(), listOf(storage(90.0, T0)), T0, prefs).state
        state = evaluate(state, listOf(storage(90.0, T0 + 1.minutes)), T0 + 1.minutes, prefs).state
        assertEquals(0, state.alerts.size)

        val after = evaluate(
            state,
            listOf(storage(90.0, T0 + 10.minutes)),
            T0 + 10.minutes,
            prefs,
        )
        assertEquals(1, after.alerts.size)
    }

    @Test
    fun quietHoursSuppressWarningsWhileCriticalBypassAdmitsCritical() {
        val prefs = preferences(quiet = true, criticalBypass = true)
        val atNight = T0 + 11.hours // 23:00
        val first = evaluate(
            AlertState(),
            listOf(
                condition("node:pve1", AlertCode.NodeOffline, atNight),
                condition("cert:pve1", AlertCode.CertificateReview, atNight),
            ),
            atNight,
            prefs,
            minuteOfDay = 23 * 60,
        )
        assertEquals(listOf(AlertCode.CertificateReview), first.alerts.map { it.code })

        val morning = atNight + 8.hours // 07:00, quiet end boundary
        val after = evaluate(
            first.state,
            listOf(
                condition("node:pve1", AlertCode.NodeOffline, morning),
                condition("cert:pve1", AlertCode.CertificateReview, morning),
            ),
            morning,
            prefs,
            minuteOfDay = 7 * 60,
        )
        assertEquals(
            setOf(AlertCode.NodeOffline, AlertCode.CertificateReview),
            after.alerts.map { it.code }.toSet(),
        )
    }

    @Test
    fun retentionRemovesResolvedAlertsBeforeTheWindowButKeepsTheBoundary() {
        val prefs = preferences(samples = 2, retention = 7)
        var state = evaluate(AlertState(), listOf(storage(90.0, T0)), T0, prefs).state
        state = evaluate(state, listOf(storage(90.0, T0 + 1.minutes)), T0 + 1.minutes, prefs).state
        state = evaluate(state, listOf(storage(79.0, T0 + 1.hours)), T0 + 1.hours, prefs).state
        val resolvedAt = state.alerts.single().resolvedAt
        assertNotNull(resolvedAt)

        val atBoundary = evaluate(
            state,
            listOf(storage(79.0, resolvedAt + 7.days)),
            resolvedAt + 7.days,
            prefs,
        )
        assertEquals(1, atBoundary.alerts.size)

        val pastBoundary = evaluate(
            atBoundary.state,
            listOf(storage(79.0, resolvedAt + 7.days + 1.minutes)),
            resolvedAt + 7.days + 1.minutes,
            prefs,
        )
        assertEquals(0, pastBoundary.alerts.size)
    }

    @Test
    fun activeAlertsSortFirstAndOccurrencesDeduplicate() {
        val prefs = preferences(samples = 2, minimum = NotificationSeverity.Information)
        var state = evaluate(AlertState(), listOf(storage(90.0, T0)), T0, prefs).state
        val at = T0 + 1.minutes
        val observations = listOf(
            storage(90.0, at),
            AlertObservation.Occurrence(
                key = "b",
                code = AlertCode.BackupFailed,
                subject = "web",
                detail = "backup failed",
                observedAt = at,
            ),
            AlertObservation.Occurrence(
                key = "a",
                code = AlertCode.BackupFailed,
                subject = "db",
                detail = "backup failed",
                observedAt = at,
            ),
        )
        val step = evaluate(state, observations, at, prefs)
        assertEquals(3, step.alerts.size)
        assertTrue(step.alerts[0].active)
        assertEquals("event:a", step.alerts[1].id)
        assertEquals("event:b", step.alerts[2].id)

        val repeated = evaluate(step.state, observations, at, prefs)
        assertEquals(3, repeated.alerts.size)
        assertEquals(step.alerts.map { it.id }, repeated.alerts.map { it.id })
    }

    @Test
    fun changingStoredPreferencesAdmitsAnAlreadyActiveCondition() {
        val muted = preferences(samples = 2, muted = setOf(NotificationCategory.Resources))
        var state = evaluate(AlertState(), listOf(storage(90.0, T0)), T0, muted).state
        state = evaluate(state, listOf(storage(90.0, T0 + 1.minutes)), T0 + 1.minutes, muted).state
        assertEquals(0, state.alerts.size)
        assertTrue(state.watches.getValue("storage:a").active)

        val unmuted = preferences(samples = 2)
        val result = evaluate(
            state,
            listOf(storage(90.0, T0 + 1.minutes)),
            T0 + 1.minutes,
            unmuted,
        )
        assertEquals(1, result.alerts.size)
        assertEquals(AlertCode.StoragePressure, result.alerts.single().code)
    }

    @Test
    fun aHealthCheckpointOnlyAnnouncesAChangeAwayFromItsInitialState() {
        val prefs = preferences(samples = 2, minimum = NotificationSeverity.Information)
        var state = evaluate(
            AlertState(),
            listOf(
                health(
                    AlertCode.StorageAvailable,
                    T0,
                    key = "storage:a:availability",
                    initialCode = AlertCode.StorageAvailable,
                    initialEvent = true,
                ),
            ),
            T0,
            prefs,
        ).state
        assertEquals(0, state.alerts.size, "the initial state is a checkpoint, not an event")

        state = evaluate(
            state,
            listOf(
                health(
                    AlertCode.StorageAvailable,
                    T0 + 1.minutes,
                    key = "storage:a:availability",
                    initialCode = AlertCode.StorageAvailable,
                    initialEvent = true,
                ),
            ),
            T0 + 1.minutes,
            prefs,
        ).state
        assertEquals(0, state.alerts.size)

        // A first reading that already differs from the initial state still
        // has to repeat before it is admitted.
        var unavailable = evaluate(
            AlertState(),
            listOf(
                health(
                    AlertCode.StorageUnavailable,
                    T0,
                    key = "storage:a:availability",
                    initialCode = AlertCode.StorageAvailable,
                    initialEvent = true,
                ),
            ),
            T0,
            prefs,
        )
        assertEquals(0, unavailable.alerts.size)
        unavailable = evaluate(
            unavailable.state,
            listOf(
                health(
                    AlertCode.StorageUnavailable,
                    T0 + 1.minutes,
                    key = "storage:a:availability",
                    initialCode = AlertCode.StorageAvailable,
                    initialEvent = true,
                ),
            ),
            T0 + 1.minutes,
            prefs,
        )
        assertEquals(AlertCode.StorageUnavailable, unavailable.alerts.single().code)
    }

    @Test
    fun aGuestStateCheckpointsFirstSightAndRequiresSamplesForTheChange() {
        val prefs = preferences(samples = 2, minimum = NotificationSeverity.Information)
        var state = evaluate(AlertState(), listOf(health(AlertCode.GuestRunning, T0)), T0, prefs)
        assertEquals(0, state.alerts.size, "no initial state: the first sight seeds only")

        state = evaluate(
            state.state,
            listOf(health(AlertCode.GuestStopped, T0 + 1.minutes)),
            T0 + 1.minutes,
            prefs,
        )
        assertEquals(0, state.alerts.size)

        state = evaluate(
            state.state,
            listOf(health(AlertCode.GuestStopped, T0 + 2.minutes)),
            T0 + 2.minutes,
            prefs,
        )
        assertEquals(AlertCode.GuestStopped, state.alerts.single().code)
        assertTrue(state.alerts.single().active)
    }

    @Test
    fun aSilentTombstoneResolvesWithoutAnnouncingAndForgetsTheStaleRecovery() {
        val prefs = preferences(samples = 2, minimum = NotificationSeverity.Information)
        var state = evaluate(AlertState(), listOf(health(AlertCode.GuestRunning, T0)), T0, prefs).state
        state = evaluate(
            state,
            listOf(health(AlertCode.GuestStopped, T0 + 1.minutes)),
            T0 + 1.minutes,
            prefs,
        ).state
        state = evaluate(
            state,
            listOf(health(AlertCode.GuestStopped, T0 + 2.minutes)),
            T0 + 2.minutes,
            prefs,
        ).state
        assertTrue(state.alerts.single().active)

        val tombstone = evaluate(
            state,
            listOf(health(AlertCode.GuestUnknown, T0 + 3.minutes, silent = true)),
            T0 + 3.minutes,
            prefs,
        )
        assertNotNull(tombstone.alerts.single().resolvedAt)
        assertEquals(1, tombstone.alerts.size, "a tombstone never creates an event")
        assertEquals(AlertCode.GuestUnknown, tombstone.state.watches.getValue("guest:a").code)

        val returning = evaluate(
            tombstone.state,
            listOf(health(AlertCode.GuestRunning, T0 + 4.minutes)),
            T0 + 4.minutes,
            prefs,
        )
        assertEquals(1, returning.alerts.size, "no new episode may be admitted yet")
        assertTrue(
            returning.alerts.none { it.active },
            "the stale checkpoint is gone, so the recovery must confirm again",
        )
    }

    @Test
    fun anUnobservedHealthSourceIsNotTreatedAsRecovered() {
        val prefs = preferences(samples = 2)
        var state = evaluate(
            AlertState(),
            listOf(
                health(
                    AlertCode.CpuPressure,
                    T0,
                    key = "cpu:node:pve1",
                    initialCode = AlertCode.CpuNormal,
                    initialEvent = true,
                ),
            ),
            T0,
            prefs,
        ).state
        state = evaluate(
            state,
            listOf(
                health(
                    AlertCode.CpuPressure,
                    T0 + 1.minutes,
                    key = "cpu:node:pve1",
                    initialCode = AlertCode.CpuNormal,
                    initialEvent = true,
                ),
            ),
            T0 + 1.minutes,
            prefs,
        ).state
        assertTrue(state.alerts.single().active)

        val missing = evaluate(state, emptyList(), T0 + 2.minutes, prefs, resolveMissing = true)
        assertTrue(
            missing.alerts.single().active,
            "an unread tick is unknown, not a recovery",
        )
        assertEquals(AlertCode.CpuPressure, missing.state.watches.getValue("cpu:node:pve1").code)
    }

    @Test
    fun aHealthThresholdRecoversOnlyAfterSamplesBelowThresholdMinusTen() {
        val prefs = preferences(samples = 2, minimum = NotificationSeverity.Information)
        var state = evaluate(AlertState(), listOf(pressure(95.0, T0)), T0, prefs).state
        state = evaluate(state, listOf(pressure(95.0, T0 + 1.minutes)), T0 + 1.minutes, prefs).state
        assertTrue(state.alerts.single().active)
        assertNull(state.watches.getValue("storage:a").candidate)

        // 80 is the hysteresis floor: it keeps the episode but is not a recovery.
        state = evaluate(state, listOf(pressure(80.0, T0 + 2.minutes)), T0 + 2.minutes, prefs).state
        assertNull(state.alerts.single().resolvedAt)

        var at = T0 + 20.minutes
        state = evaluate(state, listOf(pressure(79.0, at)), at, prefs).state
        assertNull(state.alerts.single().resolvedAt, "the first normal reading confirms only")
        assertEquals(AlertCode.StorageNormal, state.watches.getValue("storage:a").candidate)

        at = T0 + 21.minutes
        val recovered = evaluate(state, listOf(pressure(79.0, at)), at, prefs)
        assertNotNull(recovered.alerts.first { it.code == AlertCode.StoragePressure }.resolvedAt)
        assertEquals(
            AlertCode.StorageNormal,
            recovered.alerts.first { it.active }.code,
        )
    }

    @Test
    fun aClearedConditionResolvesItsAlertWithoutRemovingItFromRetention() {
        val prefs = preferences(samples = 2)
        var state = evaluate(AlertState(), listOf(storage(90.0, T0)), T0, prefs).state
        state = evaluate(state, listOf(storage(90.0, T0 + 1.minutes)), T0 + 1.minutes, prefs).state
        assertTrue(state.alerts.single().active)

        val cleared = evaluate(
            state,
            listOf(condition("storage:a", AlertCode.StoragePressure, T0 + 2.minutes, active = false)),
            T0 + 2.minutes,
            prefs,
        )
        assertNotNull(cleared.alerts.single().resolvedAt)
    }
}
