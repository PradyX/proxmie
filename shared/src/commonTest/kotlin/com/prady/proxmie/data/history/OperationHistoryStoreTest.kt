package com.prady.proxmie.data.history

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.history.ChangeCheckVerdict
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.history.HistorySection
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.OperationPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-03T12:00:00Z")

private fun change(id: String, phase: OperationPhase) = HistoryEntry.change(
    id = id, at = NOW, serverName = "Home lab", guestName = "web",
    kind = GuestChangeKind.snapshot, phase = phase,
)

private fun receipt(id: String, section: HistorySection, phase: OperationPhase) =
    HistoryEntry.custom(
        id = id, at = NOW, serverName = "Home lab", guestName = "web",
        summary = "Fixture $id", section = section, phase = phase,
    )

private class MemoryPreferences(initial: Map<String, String> = emptyMap()) : PreferenceStore {
    private val values = initial.toMutableMap()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) { values[key] = value }
    override suspend fun remove(key: String) { values.remove(key) }
}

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
    fun receiptFactoriesCarryTheirSection() {
        assertEquals(
            HistorySection.power,
            HistoryEntry.power(
                id = "power", at = NOW, serverName = "Home lab", guestName = "web",
                action = GuestAction.start, phase = OperationPhase.succeeded,
            ).section,
        )
        assertEquals(HistorySection.changes, change("change", OperationPhase.succeeded).section)
        assertEquals(
            HistorySection.copies,
            receipt("copy", HistorySection.copies, OperationPhase.succeeded).section,
        )
        assertEquals(
            HistorySection.creation,
            receipt("create", HistorySection.creation, OperationPhase.succeeded).section,
        )
        val cancelled = HistoryEntry.cancelledClone(
            id = "cancel", at = NOW, serverName = "Home lab", guestName = "web",
        )
        assertEquals(HistorySection.copies, cancelled.section)
        assertEquals(OperationPhase.rejected, cancelled.phase)
        assertEquals("Clone guest", cancelled.summary)
        assertEquals(
            "Cancelled locally before submission; no server request was sent.",
            cancelled.message,
        )
    }

    @Test
    fun changeRecordsKeepTheirGuestIdAndNullMessage() = kotlinx.coroutines.test.runTest {
        val memory = MemoryPreferences()
        val first = OperationHistoryStore(store = memory)
        first.record(
            HistoryEntry.change(
                id = "change", at = NOW, serverName = "Home lab", guestName = "web",
                guestId = 101, kind = GuestChangeKind.edit,
                phase = OperationPhase.succeeded,
            ),
        )
        first.persist()

        val second = OperationHistoryStore(store = memory)
        second.load()
        val entry = second.entries.value.single()
        assertEquals(101L, entry.guestId)
        assertEquals(null, entry.message)
    }

    @Test
    fun aLiveChangeHandleSurvivesARestartAndUpdatesInPlace() = kotlinx.coroutines.test.runTest {
        val memory = MemoryPreferences()
        val first = OperationHistoryStore(store = memory)
        val live = HistoryEntry.change(
            id = "live",
            at = NOW,
            serverName = "Home lab",
            guestName = "web",
            guestId = 101,
            guestKind = GuestKind.vm,
            connectionId = "conn-1",
            targetNode = "pve1",
            taskId = "UPID:pve1:0000ABCD:00000001:00000002:resize:101:root@pam:",
            kind = GuestChangeKind.grow,
            phase = OperationPhase.running,
            expected = mapOf("disk" to "scsi0", "size" to "64G"),
        )
        first.record(live)
        first.record(change("later", OperationPhase.succeeded))
        first.persist()

        val second = OperationHistoryStore(store = memory)
        second.load()
        val loaded = second.entries.value.single { it.id == "live" }
        assertEquals(live.taskId, loaded.taskId)
        assertEquals(101L, loaded.guestId)
        assertEquals(GuestKind.vm, loaded.guestKind)
        assertEquals("pve1", loaded.targetNode)
        assertEquals("conn-1", loaded.connectionId)
        assertEquals(GuestChangeKind.grow, loaded.changeKind)
        assertEquals(mapOf("disk" to "scsi0", "size" to "64G"), loaded.expected)
        assertTrue(loaded.canCheck)

        second.update(
            loaded.copy(
                phase = OperationPhase.succeeded,
                message = null,
                checkVerdict = ChangeCheckVerdict.applied,
            ),
        )
        assertEquals(listOf("later", "live"), second.entries.value.map { it.id })
        second.persist()

        val third = OperationHistoryStore(store = memory)
        third.load()
        val checked = third.entries.value.single { it.id == "live" }
        assertEquals(OperationPhase.succeeded, checked.phase)
        assertEquals(null, checked.message)
        assertEquals(ChangeCheckVerdict.applied, checked.checkVerdict)
        assertEquals(mapOf("disk" to "scsi0", "size" to "64G"), checked.expected)
        assertTrue(!checked.canCheck)
    }

    @Test
    fun everySectionSurvivesARestart() = kotlinx.coroutines.test.runTest {
        val memory = MemoryPreferences()
        val first = OperationHistoryStore(store = memory)
        first.record(change("change", OperationPhase.succeeded))
        first.record(
            HistoryEntry.power(
                id = "power", at = NOW, serverName = "Home lab", guestName = "web",
                action = GuestAction.reboot, phase = OperationPhase.failed,
            ),
        )
        first.record(receipt("copy", HistorySection.copies, OperationPhase.uncertain))
        first.record(receipt("create", HistorySection.creation, OperationPhase.succeeded))
        first.persist()

        val second = OperationHistoryStore(store = memory)
        second.load()
        assertEquals(4, second.entries.value.size)
        assertEquals(
            HistorySection.entries.toSet(),
            second.entries.value.map { it.section }.toSet(),
        )
        assertEquals(
            OperationPhase.uncertain,
            second.entries.value.single { it.section == HistorySection.copies }.phase,
        )
    }

    @Test
    fun legacyReceiptsInferTheirSectionFromTheSummary() = kotlinx.coroutines.test.runTest {
        val legacy = """
            {"entries":[{
              "id":"old-copy",
              "at":"2026-11-03T12:00:00Z",
              "serverName":"Home lab",
              "guestName":"web",
              "summary":"Clone guest",
              "phase":"succeeded",
              "message":""
            }]}
        """.trimIndent()
        val store = OperationHistoryStore(store = MemoryPreferences(mapOf(OperationHistoryStore.Key to legacy)))
        store.load()
        assertEquals(HistorySection.copies, store.entries.value.single().section)
    }

    @Test
    fun theLedgerSurvivesARestart() = kotlinx.coroutines.test.runTest {
        val memory = MemoryPreferences()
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
        val store = OperationHistoryStore(
            store = MemoryPreferences(mapOf(OperationHistoryStore.Key to "{broken")),
        )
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
