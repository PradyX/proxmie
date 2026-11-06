package com.prady.proxmie.data.storage

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.storage.RestoreKind
import com.prady.proxmie.domain.storage.RestoreRecord
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-04T12:00:00Z")
private const val TASK = "UPID:pve:0000ABCD:00000001:00000002:qmrestore:100:root@pam:"

private class MemoryStore(var value: String? = null) : PreferenceStore {
    var writes = 0
    override suspend fun read(key: String): String? = value
    override suspend fun write(key: String, value: String) {
        writes++
        this.value = value
    }

    override suspend fun remove(key: String) {
        value = null
    }
}

private fun record(
    id: String = "restore-" + "a".repeat(32),
    phase: OperationPhase = OperationPhase.accepted,
    taskId: String? = TASK,
    connectionId: String = "server-" + "b".repeat(32),
) = RestoreRecord(
    id = id,
    connectionId = connectionId,
    serverName = "Home lab",
    node = "pve",
    kind = RestoreKind.vm,
    volume = "local:backup/vzdump-qemu-100.vma.zst",
    vmid = 100,
    storage = "local-lvm",
    overwrite = true,
    phase = phase,
    submittedAt = NOW,
    fingerprint = "c".repeat(64),
    routes = listOf("https://pve.example:8006"),
    taskId = taskId,
    message = "Accepted by the server.",
)

class RestoreJournalTest {

    @Test
    fun aRecordRoundTripsWithoutReplayingTheRequestBody() = runTest {
        val store = MemoryStore()
        val journal = RestoreJournal(store)
        val original = record()
        journal.save(listOf(original))
        val loaded = journal.load().single()
        assertEquals(original.id, loaded.id)
        assertEquals(original.kind, loaded.kind)
        assertEquals(original.vmid, loaded.vmid)
        assertEquals(original.taskId, loaded.taskId)
        assertEquals(original.routes, loaded.routes)
        assertTrue(store.value!!.contains("schemaVersion"))
    }

    @Test
    fun forgettingOneConnectionKeepsAnotherConnectionsRestore() = runTest {
        val journal = RestoreJournal(MemoryStore())
        val target = record(id = "restore-" + "a".repeat(32))
        val other = record(
            id = "restore-" + "c".repeat(32),
            connectionId = "server-" + "d".repeat(32),
        )
        journal.save(listOf(target, other))

        journal.forgetConnection(target.connectionId)

        assertEquals(listOf(other.id), journal.load().map { it.id })
    }

    @Test
    fun aReservationLeftSubmittingIsRecoveredAsUncertain() = runTest {
        val store = MemoryStore()
        val journal = RestoreJournal(store)
        journal.save(listOf(record(phase = OperationPhase.submitting, taskId = null)))
        val loaded = journal.load().single()
        assertEquals(OperationPhase.uncertain, loaded.phase)
        assertEquals(null, loaded.taskId)
    }

    @Test
    fun aCorruptJournalIsRefusedRatherThanDiscarded() = runTest {
        val store = MemoryStore("{broken")
        val journal = RestoreJournal(store)
        assertFailsWith<ConnectionFailure> { journal.load() }
    }

    @Test
    fun aRecordWithAnInvalidTaskIdIsRefused() {
        val journal = RestoreJournal(MemoryStore())
        val invalid = record().copy(taskId = TASK.replace("qmrestore", "vzrestore"))
        assertFailsWith<ConnectionFailure> {
            journal.decode(journal.encode(listOf(invalid)))
        }
    }

    @Test
    fun duplicateRecordIdsAreRefused() {
        val journal = RestoreJournal(MemoryStore())
        val first = record()
        assertFailsWith<ConnectionFailure> {
            journal.decode(journal.encode(listOf(first, first)))
        }
    }

    @Test
    fun savingRequiresTheSameBytesToReadBack() = runTest {
        val store = MemoryStore()
        val journal = RestoreJournal(store)
        val original = record()
        journal.save(listOf(original))
        assertEquals(1, store.writes)
        assertEquals(1, journal.load().size)
    }
}
