package com.prady.proxmie.domain.notifications

import kotlin.test.Test
import kotlin.test.assertEquals

class NotificationPreferencesTest {

    @Test
    fun defaultsMatchFlutter() {
        val defaults = NotificationPreferences.Default.normalised()
        assertEquals(emptySet(), defaults.mutedCategories)
        assertEquals(NotificationSeverity.Warning, defaults.minimumSeverity)
        assertEquals(false, defaults.backupResults)
        assertEquals(22 * 60, defaults.quietStartMinutes)
        assertEquals(7 * 60, defaults.quietEndMinutes)
        assertEquals(30, defaults.retentionDays)
        assertEquals(HealthPolicy.DefaultPercent, defaults.health.storagePercent)
        assertEquals(HealthPolicy.DefaultSamples, defaults.health.samples)
        assertEquals(HealthPolicy.DefaultCooldown, defaults.health.cooldownMinutes)
    }

    @Test
    fun invalidChoicesFallBackInsteadOfReachingThePage() {
        val normalised = NotificationPreferences(
            quietStartMinutes = -5,
            quietEndMinutes = 5000,
            retentionDays = 9,
            health = HealthPolicy(
                storagePercent = 50,
                cpuPercent = 99,
                memoryPercent = 80,
                samples = 4,
                cooldownMinutes = 20,
            ),
        ).normalised()

        assertEquals(0, normalised.quietStartMinutes)
        assertEquals(NotificationPreferences.LastMinuteOfDay, normalised.quietEndMinutes)
        assertEquals(30, normalised.retentionDays)
        assertEquals(HealthPolicy.DefaultPercent, normalised.health.storagePercent)
        assertEquals(HealthPolicy.DefaultPercent, normalised.health.cpuPercent)
        assertEquals(80, normalised.health.memoryPercent)
        assertEquals(HealthPolicy.DefaultSamples, normalised.health.samples)
        assertEquals(HealthPolicy.DefaultCooldown, normalised.health.cooldownMinutes)
    }

    @Test
    fun everySupportedChoiceSurvivesNormalisation() {
        val normalised = NotificationPreferences(
            quietStartMinutes = 23 * 60 + 59,
            quietEndMinutes = 0,
            retentionDays = 90,
            health = HealthPolicy(
                storagePercent = 95,
                cpuPercent = 80,
                memoryPercent = 95,
                samples = 5,
                cooldownMinutes = 60,
            ),
        ).normalised()

        assertEquals(23 * 60 + 59, normalised.quietStartMinutes)
        assertEquals(0, normalised.quietEndMinutes)
        assertEquals(90, normalised.retentionDays)
        assertEquals(95, normalised.health.storagePercent)
        assertEquals(80, normalised.health.cpuPercent)
        assertEquals(95, normalised.health.memoryPercent)
        assertEquals(5, normalised.health.samples)
        assertEquals(60, normalised.health.cooldownMinutes)
    }
}
