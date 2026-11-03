package com.prady.proxmie.data.history

import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.OperationPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-03T12:00:00Z")

private fun change(id: String, phase: OperationPhase) = HistoryEntry.change(
    id = id, at = NOW, serverName = "Home lab", guestName = "web",
    kind = GuestChangeKind.snapshot, phase = phase,
)

class OperationHistoryStoreTest {

    @Test
    fun newestEntriesComeFirst() {
        val store = OperationHistoryStore()
        store.record(change("first", OperationPhase.succeeded))
        store.record(change("second", OperationPhase.succeeded))
        assertEquals(listOf("second", "first"), store.entries.value.map { it.id })
    }

    @Test
    fun reRecordingAnIdMovesItToTheFrontWithoutDuplicating() {
        val store = OperationHistoryStore()
        store.record(change("a", OperationPhase.running))
        store.record(change("b", OperationPhase.succeeded))
        store.record(change("a", OperationPhase.succeeded))
        assertEquals(listOf("a", "b"), store.entries.value.map { it.id })
        assertEquals(OperationPhase.succeeded, store.entries.value.first().phase)
    }

    @Test
    fun theStoreIsCapped() {
        val store = OperationHistoryStore(maxEntries = 3)
        repeat(5) { store.record(change("id-$it", OperationPhase.succeeded)) }
        assertEquals(3, store.entries.value.size)
        assertEquals("id-4", store.entries.value.first().id)
    }

    @Test
    fun powerActionsKeepTheirLabels() {
        val entry = HistoryEntry.power(
            id = "op", at = NOW, serverName = "Home lab", guestName = "web",
            action = GuestAction.shutdown, phase = OperationPhase.uncertain,
            message = "Lost contact.",
        )
        assertEquals("Graceful shutdown", entry.summary)
        assertEquals(OperationPhase.uncertain, entry.phase)
    }

    @Test
    fun theLedgerSurvivesARestart() = kotlinx.coroutines.test.runTest {
        val backing = mutableMapOf<String, String>()
        val memory = object : com.prady.proxmie.data.preferences.PreferenceStore {
            override suspend fun read(key: String): String? = backing[key]
            override suspend fun write(key: String, value: String) { backing[key] = value }
            override suspend fun remove(key: String) { backing.remove(key) }
        }
        val first = OperationHistoryStore(store = memory)
        first.record(change("a", OperationPhase.uncertain))
        first.record(change("b", OperationPhase.succeeded))
        first.persist()
        val second = OperationHistoryStore(store = memory)
        second.load()
        assertEquals(listOf("b", "a"), second.entries.value.map { it.id })
        assertEquals(OperationPhase.uncertain, second.entries.value.last().phase)
    }

    @Test
    fun aCorruptLedgerStartsEmpty() = kotlinx.coroutines.test.runTest {
        val memory = object : com.prady.proxmie.data.preferences.PreferenceStore {
            override suspend fun read(key: String): String? = "{broken"
            override suspend fun write(key: String, value: String) = Unit
            override suspend fun remove(key: String) = Unit
        }
        val store = OperationHistoryStore(store = memory)
        store.load()
        assertEquals(emptyList(), store.entries.value)
    }

    @Test
    fun clearEmptiesTheTimeline() {
        val store = OperationHistoryStore()
        store.record(change("a", OperationPhase.succeeded))
        store.clear()
        assertEquals(emptyList(), store.entries.value)
    }
}
