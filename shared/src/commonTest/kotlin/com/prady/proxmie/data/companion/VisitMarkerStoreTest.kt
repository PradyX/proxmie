package com.prady.proxmie.data.companion

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.companion.VisitSnapshot
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val OTHER = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
private val NOW = Instant.parse("2026-11-06T12:00:00Z")

private class MarkerPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

private fun visit() = VisitSnapshot(
    checkedAt = NOW,
    running = 3,
    stopped = 1,
    offlineNodes = 2,
    backupOutcome = "succeeded",
    backupAt = NOW - 1.hours,
    monitoredNodes = 4,
    journalFindings = 5,
)

private fun document(payload: String) =
    """{"schemaVersion":1,"values":["$payload"]}"""

class VisitMarkerStoreTest {

    @Test
    fun theMarkerRoundTripsFluttersFieldNames() = runTest {
        val memory = MarkerPreferences()
        val store = VisitMarkerStore(memory)
        store.save(CONNECTION, visit())

        val restored = assertNotNull(store.load(CONNECTION))
        assertEquals(visit(), restored)

        val raw = assertNotNull(memory.values[VisitMarkerStore.key(CONNECTION)])
        assertTrue(raw.startsWith("""{"schemaVersion":1,"values":["{"""))
        assertTrue(raw.contains("""\"checkedAt\":\"2026-11-06T12:00:00Z\""""))
        assertTrue(raw.contains("""\"backupOutcome\":\"succeeded\""""))
        assertTrue(raw.contains("""\"journalFindings\":5"""))
        assertNull(store.load(OTHER))
    }

    @Test
    fun aCorruptOrNewerDocumentLoadsAsNoPreviousVisitAndIsLeftUntouched() = runTest {
        val memory = MarkerPreferences()
        val store = VisitMarkerStore(memory)
        memory.values[VisitMarkerStore.key(CONNECTION)] = "{not json"
        assertNull(store.load(CONNECTION))
        assertEquals("{not json", memory.values[VisitMarkerStore.key(CONNECTION)])

        memory.values[VisitMarkerStore.key(CONNECTION)] = """{"schemaVersion":2,"values":[]}"""
        assertNull(store.load(CONNECTION))
        assertEquals(
            """{"schemaVersion":2,"values":[]}""",
            memory.values[VisitMarkerStore.key(CONNECTION)],
        )

        memory.values[VisitMarkerStore.key(CONNECTION)] = """{"schemaVersion":1,"values":[]}"""
        assertNull(store.load(CONNECTION))
    }

    @Test
    fun aSnapshotThatFailsValidationIsAnAbsentMarker() = runTest {
        val memory = MarkerPreferences()
        val store = VisitMarkerStore(memory)
        memory.values[VisitMarkerStore.key(CONNECTION)] = document(
            """{\"checkedAt\":\"not-a-time\",\"running\":1,\"stopped\":0,\"offlineNodes\":0}""",
        )
        assertNull(store.load(CONNECTION))

        memory.values[VisitMarkerStore.key(CONNECTION)] = document(
            """{\"checkedAt\":\"2026-11-06T12:00:00Z\",\"running\":-1,\"stopped\":0,\"offlineNodes\":0}""",
        )
        assertNull(store.load(CONNECTION))

        memory.values[VisitMarkerStore.key(CONNECTION)] = document(
            """{\"checkedAt\":\"2026-11-06T12:00:00Z\",\"running\":1,\"stopped\":0,\"offlineNodes\":0,\"backupOutcome\":\"exploded\"}""",
        )
        assertNull(store.load(CONNECTION))
    }

    @Test
    fun clearRemovesOnlyThisConnectionsMarker() = runTest {
        val memory = MarkerPreferences()
        val store = VisitMarkerStore(memory)
        store.save(CONNECTION, visit())
        store.save(OTHER, visit())
        store.clear(CONNECTION)
        assertNull(store.load(CONNECTION))
        assertEquals(visit(), store.load(OTHER))
    }

    @Test
    fun emptyConnectionIdsAndNullStoresAreInert() = runTest {
        val memory = MarkerPreferences()
        val store = VisitMarkerStore(memory)
        assertNull(store.load(""))
        store.save("", visit())
        store.clear("")
        assertTrue(memory.values.isEmpty())

        val nullStore = VisitMarkerStore(null)
        assertNull(nullStore.load(CONNECTION))
        nullStore.save(CONNECTION, visit())
        nullStore.clear(CONNECTION)
        assertNull(nullStore.load(CONNECTION))
    }
}
