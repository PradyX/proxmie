package com.prady.proxmie.data.notifications

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.notifications.HealthPolicy
import com.prady.proxmie.domain.notifications.NotificationCategory
import com.prady.proxmie.domain.notifications.NotificationPreferences
import com.prady.proxmie.domain.notifications.NotificationSeverity
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val OTHER = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

private class MemoryPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

class NotificationPreferencesStoreTest {

    @Test
    fun theWholeRecordRoundTripsUnderItsConnection() = runTest {
        val memory = MemoryPreferences()
        val store = NotificationPreferencesStore(memory)
        val preferences = NotificationPreferences(
            mutedCategories = setOf(NotificationCategory.Connection, NotificationCategory.Backups),
            minimumSeverity = NotificationSeverity.Critical,
            backupResults = true,
            snoozedUntil = Instant.parse("2026-11-05T12:15:00Z"),
            maintenanceUntil = Instant.parse("2026-11-05T13:00:00Z"),
            quietHours = true,
            quietStartMinutes = 22 * 60 + 30,
            quietEndMinutes = 6 * 60 + 15,
            criticalBypass = true,
            retentionDays = 7,
            health = HealthPolicy(
                storagePressure = true,
                resourcePressure = true,
                storagePercent = 95,
                cpuPercent = 80,
                memoryPercent = 95,
                samples = 5,
                cooldownMinutes = 60,
                stateGuests = setOf("vm-101", "container-204"),
                protectedGuests = setOf("vm-101"),
                backupAgeDays = 3,
            ),
        )
        store.save(CONNECTION, preferences)

        val restored = store.load(CONNECTION)
        assertEquals(preferences, restored)
        assertEquals(
            NotificationPreferences.Default,
            store.load(OTHER),
            "preferences must not leak between saved servers",
        )
        assertTrue(NotificationPreferencesStore.key(CONNECTION) in memory.values)
        assertTrue(NotificationPreferencesStore.key(OTHER) !in memory.values)
    }

    @Test
    fun removingOneConnectionKeepsTheOthersPreferences() = runTest {
        val memory = MemoryPreferences()
        val store = NotificationPreferencesStore(memory)
        store.save(CONNECTION, NotificationPreferences.Default)
        store.save(OTHER, NotificationPreferences.Default)

        store.remove(CONNECTION)

        assertTrue(NotificationPreferencesStore.key(CONNECTION) !in memory.values)
        assertTrue(NotificationPreferencesStore.key(OTHER) in memory.values)
    }

    @Test
    fun aCorruptDocumentStartsFromDefaults() = runTest {
        val memory = MemoryPreferences()
        memory.values[NotificationPreferencesStore.key(CONNECTION)] = "{not json"
        val loaded = NotificationPreferencesStore(memory).load(CONNECTION)
        assertEquals(NotificationPreferences.Default, loaded)
    }

    @Test
    fun unknownValuesFallBackWithoutLosingTheRest() = runTest {
        val memory = MemoryPreferences()
        memory.values[NotificationPreferencesStore.key(CONNECTION)] = """
            {
              "schemaVersion": 1,
              "mutedCategories": ["Unknown", "Backups"],
              "minimumSeverity": "Unknown",
              "quietStartMinutes": -1,
              "quietEndMinutes": 2000,
              "retentionDays": 9,
              "health": {
                "storagePercent": 50,
                "cpuPercent": 99,
                "memoryPercent": 80,
                "samples": 4,
                "cooldownMinutes": 20
              }
            }
        """.trimIndent()
        val loaded = NotificationPreferencesStore(memory).load(CONNECTION)

        assertEquals(setOf(NotificationCategory.Backups), loaded.mutedCategories)
        assertEquals(NotificationSeverity.Warning, loaded.minimumSeverity)
        assertEquals(0, loaded.quietStartMinutes)
        assertEquals(NotificationPreferences.LastMinuteOfDay, loaded.quietEndMinutes)
        assertEquals(30, loaded.retentionDays)
        assertEquals(HealthPolicy.DefaultPercent, loaded.health.storagePercent)
        assertEquals(HealthPolicy.DefaultPercent, loaded.health.cpuPercent)
        assertEquals(80, loaded.health.memoryPercent)
        assertEquals(HealthPolicy.DefaultSamples, loaded.health.samples)
        assertEquals(HealthPolicy.DefaultCooldown, loaded.health.cooldownMinutes)
    }

    @Test
    fun guestSelectorsAreValidatedAndTheBackupIntervalFallsBack() = runTest {
        val memory = MemoryPreferences()
        val store = NotificationPreferencesStore(memory)
        store.save(
            CONNECTION,
            NotificationPreferences(
                health = HealthPolicy(
                    stateGuests = setOf("vm-101", "web", "vm-0", "container-999999999999"),
                    protectedGuests = setOf("container-7", "vm-101"),
                    backupAgeDays = 2,
                ),
            ),
        )

        val loaded = store.load(CONNECTION)
        assertEquals(setOf("vm-101"), loaded.health.stateGuests)
        assertEquals(setOf("container-7", "vm-101"), loaded.health.protectedGuests)
        assertEquals(HealthPolicy.DefaultBackupAgeDays, loaded.health.backupAgeDays)
    }

    @Test
    fun aNewerSchemaIsLeftAloneUntilTheUserChangesSomething() = runTest {
        val memory = MemoryPreferences()
        memory.values[NotificationPreferencesStore.key(CONNECTION)] =
            """{"schemaVersion":2,"quietHours":true}"""
        val loaded = NotificationPreferencesStore(memory).load(CONNECTION)

        assertEquals(NotificationPreferences.Default, loaded)
        assertEquals(
            """{"schemaVersion":2,"quietHours":true}""",
            memory.values[NotificationPreferencesStore.key(CONNECTION)],
        )
    }
}
