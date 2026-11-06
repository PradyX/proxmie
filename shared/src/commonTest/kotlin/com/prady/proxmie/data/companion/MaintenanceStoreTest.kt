package com.prady.proxmie.data.companion

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.companion.MaintenanceWindow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val OTHER = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
private val NOW = Instant.parse("2026-11-06T12:00:00Z")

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

private fun window(title: String, note: String? = null, steps: List<String> = emptyList()) =
    assertNotNull(
        MaintenanceWindow.parse(
            id = "m-" + title.filter { it.isLetterOrDigit() },
            title = title,
            note = note,
            startsAt = null,
            expiresAt = NOW + 4.hours,
            now = NOW,
            steps = steps,
        ),
    )

class MaintenanceStoreTest {

    @Test
    fun everyWindowRoundTripsUnderItsOwnConnection() = runTest {
        val memory = MemoryPreferences()
        val store = MaintenanceStore(memory)
        val windows = listOf(
            window("Upgrade pve1", note = "Watch the Ceph rebalance", steps = listOf("Backups", "Drain")),
            window("Swap the UPS", steps = listOf("Order cells")),
        )
        store.save(CONNECTION, windows)

        val restored = store.load(CONNECTION)
        assertEquals(2, restored.size)
        assertEquals("Upgrade pve1", restored[0].title)
        assertEquals("Watch the Ceph rebalance", restored[0].note)
        assertEquals(listOf("Backups", "Drain"), restored[0].steps.map { it.text })
        assertEquals("Swap the UPS", restored[1].title)
        assertTrue(restored[1].note == null)

        assertEquals(emptyList(), store.load(OTHER))
        assertTrue(MaintenanceStore.key(CONNECTION).startsWith("proxmie.maintenance.v1."))
    }

    @Test
    fun aCorruptOrNewerDocumentLoadsEmptyAndIsLeftUntouched() = runTest {
        val memory = MemoryPreferences()
        val store = MaintenanceStore(memory)
        memory.values[MaintenanceStore.key(CONNECTION)] = "{not json"
        assertEquals(emptyList(), store.load(CONNECTION))
        assertEquals("{not json", memory.values[MaintenanceStore.key(CONNECTION)])

        memory.values[MaintenanceStore.key(CONNECTION)] =
            """{"schemaVersion":2,"values":[]}"""
        assertEquals(emptyList(), store.load(CONNECTION))
        assertEquals(
            """{"schemaVersion":2,"values":[]}""",
            memory.values[MaintenanceStore.key(CONNECTION)],
        )
    }

    @Test
    fun rowsThatFailValidationAreSkippedNotInvented() = runTest {
        val memory = MemoryPreferences()
        val store = MaintenanceStore(memory)
        store.save(CONNECTION, listOf(window("Upgrade pve1")))
        val raw = assertNotNull(memory.values[MaintenanceStore.key(CONNECTION)])
        // The window is stored as an escaped JSON string inside the document.
        val tampered = raw.replace("Upgrade pve1", "   ")
        memory.values[MaintenanceStore.key(CONNECTION)] = tampered
        assertEquals(emptyList(), store.load(CONNECTION))
    }

    @Test
    fun theStoreKeepsAtMostFiveWindows() = runTest {
        val memory = MemoryPreferences()
        val store = MaintenanceStore(memory)
        store.save(CONNECTION, List(7) { window("Window $it") })
        assertEquals(MaintenanceWindow.MaxWindows, store.load(CONNECTION).size)
    }

    /**
     * Flutter's StringListPref would drop this value on read because it is
     * longer than 512 characters; the port deliberately keeps it.
     */
    @Test
    fun aValidWindowLongerThanFluttersValueCapStillLoads() = runTest {
        val memory = MemoryPreferences()
        val store = MaintenanceStore(memory)
        val full = window(
            "Upgrade the cluster",
            note = "n".repeat(400),
            steps = List(10) { "s".repeat(120) },
        )
        store.save(CONNECTION, listOf(full))
        val restored = store.load(CONNECTION)
        assertEquals(1, restored.size)
        assertEquals(full.note, restored.single().note)
        assertEquals(10, restored.single().steps.size)
    }

    @Test
    fun aNullStoreIsAnEmptyButWritableOwner() = runTest {
        val store = MaintenanceStore(null)
        assertEquals(emptyList(), store.load(CONNECTION))
        store.save(CONNECTION, listOf(window("Upgrade")))
        assertEquals(emptyList(), store.load(CONNECTION))
    }
}
