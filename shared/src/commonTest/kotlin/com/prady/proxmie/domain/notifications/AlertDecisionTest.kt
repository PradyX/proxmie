package com.prady.proxmie.domain.notifications

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-05T12:00:00Z")

class AlertDecisionTest {

    @Test
    fun aMutedCategoryWinsEvenForAnAllowedCriticalAlert() {
        val preferences = NotificationPreferences(
            mutedCategories = setOf(NotificationCategory.Connection),
            criticalBypass = true,
        )

        assertEquals(
            AlertDecision.CategoryMuted,
            preferences.decide(
                NotificationCategory.Connection,
                NotificationSeverity.Critical,
                NOW,
                12 * 60,
            ),
        )
    }

    @Test
    fun theSeverityFloorIncludesItsBoundary() {
        val warningFloor = NotificationPreferences(minimumSeverity = NotificationSeverity.Warning)
        assertEquals(
            AlertDecision.BelowMinimumSeverity,
            warningFloor.decide(NotificationCategory.Resources, NotificationSeverity.Information, NOW, 0),
        )
        assertEquals(
            AlertDecision.Allowed,
            warningFloor.decide(NotificationCategory.Resources, NotificationSeverity.Warning, NOW, 0),
        )
        assertEquals(
            AlertDecision.Allowed,
            warningFloor.decide(NotificationCategory.Resources, NotificationSeverity.Critical, NOW, 0),
        )

        val criticalFloor = NotificationPreferences(minimumSeverity = NotificationSeverity.Critical)
        assertEquals(
            AlertDecision.BelowMinimumSeverity,
            criticalFloor.decide(NotificationCategory.Resources, NotificationSeverity.Warning, NOW, 0),
        )
        assertEquals(
            AlertDecision.Allowed,
            criticalFloor.decide(NotificationCategory.Resources, NotificationSeverity.Critical, NOW, 0),
        )
    }

    @Test
    fun onlyASuccessfulBackupUsesTheBackupResultsException() {
        val preferences = NotificationPreferences(
            minimumSeverity = NotificationSeverity.Warning,
            backupResults = false,
        )
        assertEquals(
            AlertDecision.BelowMinimumSeverity,
            preferences.decide(
                NotificationCategory.Backups,
                NotificationSeverity.Information,
                NOW,
                0,
                successfulBackup = true,
            ),
        )

        val allowed = preferences.copy(backupResults = true)
        assertEquals(
            AlertDecision.Allowed,
            allowed.decide(
                NotificationCategory.Backups,
                NotificationSeverity.Information,
                NOW,
                0,
                successfulBackup = true,
            ),
        )
        assertEquals(
            AlertDecision.BelowMinimumSeverity,
            allowed.decide(
                NotificationCategory.Resources,
                NotificationSeverity.Information,
                NOW,
                0,
                successfulBackup = false,
            ),
        )
    }

    @Test
    fun maintenanceAndSnoozeEndAtTheirExactBoundary() {
        val until = NOW + kotlin.time.Duration.parse("10m")
        val maintenance = NotificationPreferences(maintenanceUntil = until)
        val snoozed = NotificationPreferences(snoozedUntil = until)

        assertEquals(
            AlertDecision.Maintenance,
            maintenance.decide(NotificationCategory.Resources, NotificationSeverity.Warning, NOW, 0),
        )
        assertEquals(
            AlertDecision.Allowed,
            maintenance.decide(NotificationCategory.Resources, NotificationSeverity.Warning, until, 0),
        )
        assertEquals(
            AlertDecision.Snoozed,
            snoozed.decide(NotificationCategory.Resources, NotificationSeverity.Warning, NOW, 0),
        )
        assertEquals(
            AlertDecision.Allowed,
            snoozed.decide(NotificationCategory.Resources, NotificationSeverity.Warning, until, 0),
        )
    }

    @Test
    fun quietHoursStartInclusivelyAndEndExclusively() {
        val preferences = NotificationPreferences(
            quietHours = true,
            quietStartMinutes = 22 * 60,
            quietEndMinutes = 7 * 60,
        )

        assertEquals(
            AlertDecision.Allowed,
            preferences.decide(NotificationCategory.Resources, NotificationSeverity.Warning, NOW, 21 * 60 + 59),
        )
        assertEquals(
            AlertDecision.QuietHours,
            preferences.decide(NotificationCategory.Resources, NotificationSeverity.Warning, NOW, 22 * 60),
        )
        assertEquals(
            AlertDecision.QuietHours,
            preferences.decide(NotificationCategory.Resources, NotificationSeverity.Warning, NOW, 6 * 60 + 59),
        )
        assertEquals(
            AlertDecision.Allowed,
            preferences.decide(NotificationCategory.Resources, NotificationSeverity.Warning, NOW, 7 * 60),
        )
        assertEquals(
            AlertDecision.Allowed,
            preferences.decide(NotificationCategory.Resources, NotificationSeverity.Warning, NOW, 12 * 60),
        )
    }

    @Test
    fun criticalBypassSkipsQuietHoursButNotCategoryMuting() {
        val preferences = NotificationPreferences(
            quietHours = true,
            quietStartMinutes = 22 * 60,
            quietEndMinutes = 7 * 60,
            criticalBypass = true,
        )
        assertEquals(
            AlertDecision.Allowed,
            preferences.decide(NotificationCategory.Connection, NotificationSeverity.Critical, NOW, 23 * 60),
        )
        assertEquals(
            AlertDecision.QuietHours,
            preferences.decide(NotificationCategory.Resources, NotificationSeverity.Warning, NOW, 23 * 60),
        )
        assertEquals(
            AlertDecision.CategoryMuted,
            preferences.copy(mutedCategories = setOf(NotificationCategory.Connection))
                .decide(NotificationCategory.Connection, NotificationSeverity.Critical, NOW, 23 * 60),
        )
    }

    @Test
    fun equalQuietRangeIsAllDayLikeFlutter() {
        val preferences = NotificationPreferences(
            quietHours = true,
            quietStartMinutes = 60,
            quietEndMinutes = 60,
        )
        assertEquals(true, preferences.inQuietHours(0))
        assertEquals(true, preferences.inQuietHours(12 * 60))
        assertEquals(true, preferences.inQuietHours(NotificationPreferences.LastMinuteOfDay))
    }
}
