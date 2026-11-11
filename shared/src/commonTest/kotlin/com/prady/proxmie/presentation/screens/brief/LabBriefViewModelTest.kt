package com.prady.proxmie.presentation.screens.brief

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.companion.BackupEvidenceSource
import com.prady.proxmie.data.companion.GuestPinStore
import com.prady.proxmie.data.companion.JournalEvidenceStore
import com.prady.proxmie.data.companion.VisitMarkerStore
import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.BackupEvidence
import com.prady.proxmie.domain.companion.BriefBackupCoverage
import com.prady.proxmie.domain.companion.BriefBackupTask
import com.prady.proxmie.domain.companion.BriefKind
import com.prady.proxmie.domain.companion.BriefTarget
import com.prady.proxmie.domain.companion.JournalEvidence
import com.prady.proxmie.domain.companion.GuestPinKey
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.companion.VisitSnapshot
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.inventory.ResourceMetrics
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val OTHER = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
private val NOW = Instant.parse("2026-11-06T12:00:00Z")

private class BriefMemoryPreferences(var failWrites: Boolean = false) : PreferenceStore {
    val values = mutableMapOf<String, String>()
    val removed = mutableListOf<String>()
    var writes = 0
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        if (failWrites) throw IllegalStateException("disk full")
        writes++
        values[key] = value
    }
    override suspend fun remove(key: String) {
        if (failWrites) throw IllegalStateException("disk full")
        removed += key
        values.remove(key)
    }
}

private class BriefGatedPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    val gate = CompletableDeferred<Unit>()
    override suspend fun read(key: String): String? {
        gate.await()
        return values[key]
    }
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

private val FIRST = SavedConnection(
    id = CONNECTION,
    name = "Home lab",
    primary = ServerAddress.parse("https://pve.lab:8006"),
    kind = AddressKind.local,
    tokenId = "root@pam!proxmie",
    primaryFingerprint = "d".repeat(64),
)

private val SECOND = FIRST.copy(id = OTHER, name = "Cabin lab")

private fun inventory(
    connectionId: String = CONNECTION,
    checkedAt: Instant = NOW,
) = LiveInventory(
    connectionId = connectionId,
    sourceUrl = "https://pve.lab:8006",
    checkedAt = checkedAt,
    nodes = listOf(LiveNode("pve1", NodeStatus.online, ResourceMetrics())),
    guests = emptyList(),
)

private class FakeBackupSource : BackupEvidenceSource {
    var evidence: BackupEvidence? = null
    var error: Exception? = null
    var calls = 0

    override suspend fun read(connectionId: String): BackupEvidence? {
        calls++
        error?.let { throw it }
        return evidence
    }
}

private fun visit() = VisitSnapshot(
    checkedAt = NOW - 1.hours,
    running = 1,
    stopped = 0,
    offlineNodes = 0,
)

@OptIn(ExperimentalCoroutinesApi::class)
class LabBriefViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun model(
        memory: PreferenceStore,
        backup: FakeBackupSource = FakeBackupSource(),
        journal: JournalEvidenceStore = JournalEvidenceStore(),
    ) = LabBriefViewModel(
        GuestPinStore(memory),
        VisitMarkerStore(memory),
        backup,
        journal,
    )

    @Test
    fun bindLoadsThisConnectionsPinsAndVisitMarker() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        val pin = GuestPinKey(CONNECTION, "vm-100").key
        GuestPinStore(memory).save(CONNECTION, setOf(pin))
        VisitMarkerStore(memory).save(CONNECTION, visit())

        val model = model(memory)
        model.bind(FIRST)
        advanceUntilIdle()

        val state = model.state.value
        assertTrue(state.ready)
        assertFalse(state.loading)
        assertEquals(CONNECTION, state.connectionId)
        assertEquals("Home lab", state.connectionName)
        assertEquals(setOf(pin), state.pins)
        assertEquals(visit(), state.previousVisit)
        assertNotNull(state.brief)
        assertNull(state.problem)
    }

    @Test
    fun theVisitMarkerIsRecordedOncePerConnectionSession() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        val model = model(memory)
        model.bind(FIRST)
        advanceUntilIdle()

        model.updateInventory(inventory(), fresh = true)
        advanceUntilIdle()
        assertEquals(1, memory.writes)
        val recorded = assertNotNull(VisitMarkerStore(memory).load(CONNECTION))
        assertEquals(NOW, recorded.checkedAt)
        assertEquals(0, recorded.running)

        model.updateInventory(inventory(), fresh = true)
        advanceUntilIdle()
        assertEquals(1, memory.writes)

        model.bind(SECOND)
        advanceUntilIdle()
        model.updateInventory(inventory(OTHER), fresh = true)
        advanceUntilIdle()
        assertEquals(2, memory.writes)
        assertNotNull(VisitMarkerStore(memory).load(OTHER))
    }

    @Test
    fun theFirstBackupAppearsInTheNextVisitChangeLine() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        VisitMarkerStore(memory).save(CONNECTION, visit().copy(running = 0, stopped = 0))
        val now = nowInstant()
        val startedAt = now - 1.hours
        val backup = FakeBackupSource().apply {
            evidence = BackupEvidence(
                connectionId = CONNECTION,
                checkedAt = now,
                tasks = listOf(BriefBackupTask(startedAt, "pve1", "succeeded", 95)),
                coverage = listOf(BriefBackupCoverage(complete = true)),
            )
        }
        val model = model(memory, backup = backup)
        model.bind(FIRST)
        advanceUntilIdle()
        model.updateInventory(inventory(checkedAt = now), fresh = true)
        advanceUntilIdle()

        val changes = assertNotNull(
            model.state.value.brief?.entries?.firstOrNull { it.kind == BriefKind.changes },
        )
        assertEquals("First backup evidence appeared (finished OK)", changes.detail)
        val recorded = assertNotNull(VisitMarkerStore(memory).load(CONNECTION))
        assertEquals("succeeded", recorded.backupOutcome)
        assertEquals(startedAt, recorded.backupAt)
    }

    @Test
    fun aChangeMadeDuringTheInitialReadWins() = runTest(dispatcher) {
        val memory = BriefGatedPreferences()
        val model = model(memory)
        model.bind(FIRST)
        runCurrent()
        assertEquals(CONNECTION, model.state.value.connectionId)
        assertTrue(model.state.value.loading)

        model.bind(SECOND)
        runCurrent()
        assertEquals(OTHER, model.state.value.connectionId)

        memory.gate.complete(Unit)
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(OTHER, state.connectionId)
        assertEquals("Cabin lab", state.connectionName)
        assertTrue(state.ready)
        assertFalse(state.loading)
        assertTrue(state.pins.isEmpty())
        assertNull(state.previousVisit)
    }

    @Test
    fun aFailedPinWriteKeepsThePinAndSaysItIsOnlyInMemory() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        val model = model(memory)
        model.bind(FIRST)
        advanceUntilIdle()
        val pin = GuestPinKey(CONNECTION, "vm-100").key

        memory.failWrites = true
        model.togglePin(pin)
        advanceUntilIdle()

        assertTrue(pin in model.state.value.pins)
        assertNotNull(model.state.value.problem)
        assertTrue("only in memory" in model.state.value.problem.orEmpty())
        assertTrue(memory.values.values.none { pin in it })

        memory.failWrites = false
        model.togglePin(pin)
        advanceUntilIdle()
        assertTrue(model.state.value.pins.isEmpty())
        assertNull(model.state.value.problem)
        assertTrue(GuestPinStore(memory).load(CONNECTION).isEmpty())
    }

    @Test
    fun aFailedClearRestoresThePreviousMarker() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        VisitMarkerStore(memory).save(CONNECTION, visit())
        val model = model(memory)
        model.bind(FIRST)
        advanceUntilIdle()
        assertEquals(visit(), model.state.value.previousVisit)

        memory.failWrites = true
        model.clearVisitMarker()
        advanceUntilIdle()

        assertEquals(visit(), model.state.value.previousVisit)
        assertNotNull(model.state.value.problem)
        assertTrue("clear" in model.state.value.problem.orEmpty())
        assertEquals(visit(), VisitMarkerStore(memory).load(CONNECTION))

        memory.failWrites = false
        model.clearVisitMarker()
        advanceUntilIdle()
        assertNull(model.state.value.previousVisit)
        assertNull(model.state.value.problem)
        assertNull(VisitMarkerStore(memory).load(CONNECTION))
    }

    @Test
    fun aFailedVisitWriteLeavesThePreviousMarkerAndExplains() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        VisitMarkerStore(memory).save(CONNECTION, visit())
        val model = model(memory)
        model.bind(FIRST)
        advanceUntilIdle()

        memory.failWrites = true
        model.updateInventory(inventory(), fresh = true)
        advanceUntilIdle()

        assertNotNull(model.state.value.problem)
        assertTrue("visit" in model.state.value.problem.orEmpty())
        assertEquals(visit(), VisitMarkerStore(memory).load(CONNECTION))
        val changes = assertNotNull(
            model.state.value.brief?.entries?.firstOrNull { it.kind == BriefKind.changes },
        )
        assertEquals("1 fewer guest running", changes.detail)
    }

    @Test
    fun switchingConnectionsNeverLeaksPinsOrTheMarker() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        val pin = GuestPinKey(CONNECTION, "vm-100").key
        GuestPinStore(memory).save(CONNECTION, setOf(pin))
        VisitMarkerStore(memory).save(CONNECTION, visit())
        val model = model(memory)
        model.bind(FIRST)
        advanceUntilIdle()
        assertEquals(setOf(pin), model.state.value.pins)

        model.bind(SECOND)
        advanceUntilIdle()
        assertEquals(OTHER, model.state.value.connectionId)
        assertTrue(model.state.value.pins.isEmpty())
        assertNull(model.state.value.previousVisit)

        model.bind(null)
        advanceUntilIdle()
        assertNull(model.state.value.connectionId)
        assertTrue(model.state.value.pins.isEmpty())
        assertEquals("", model.state.value.connectionName)
    }

    @Test
    fun aPinSavedOnGuestDetailReachesAnAlreadyBoundHome() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        val store = GuestPinStore(memory)
        val home = LabBriefViewModel(
            store,
            VisitMarkerStore(memory),
            FakeBackupSource(),
            JournalEvidenceStore(),
        )
        home.bind(FIRST)
        advanceUntilIdle()

        val detail = GuestPinsViewModel(store)
        detail.bind(CONNECTION)
        advanceUntilIdle()
        detail.toggle(CONNECTION, "vm-100")
        advanceUntilIdle()

        assertEquals(setOf(GuestPinKey(CONNECTION, "vm-100").key), home.state.value.pins)
        assertEquals(home.state.value.pins, detail.state.value.pins)

        detail.toggle(CONNECTION, "vm-100")
        advanceUntilIdle()
        assertTrue(home.state.value.pins.isEmpty())
    }

    @Test
    fun aPinFromAnotherConnectionIsIgnored() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        val model = model(memory)
        model.bind(FIRST)
        advanceUntilIdle()

        model.togglePin(GuestPinKey(OTHER, "vm-100").key)
        advanceUntilIdle()

        assertTrue(model.state.value.pins.isEmpty())
        assertEquals(0, memory.writes)
    }

    @Test
    fun theBriefRecomputesWhenTheInventoryArrives() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        val model = model(memory)
        model.bind(FIRST)
        advanceUntilIdle()
        assertEquals(
            listOf("Node journals are not monitored yet"),
            model.state.value.brief?.entries?.map { it.headline },
        )

        model.updateInventory(inventory(), fresh = true)
        advanceUntilIdle()
        assertTrue(
            model.state.value.brief?.entries.orEmpty().any {
                it.headline == "All visible nodes online, no flagged guests"
            },
        )
    }

    @Test
    fun aRealBackupReadDrivesTheBriefBackupLine() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        val now = nowInstant()
        val task = BriefBackupTask(now - 1.hours, "pve1", "succeeded", 95)
        val backup = FakeBackupSource().apply {
            evidence = BackupEvidence(
                connectionId = CONNECTION,
                checkedAt = now,
                tasks = listOf(task),
                coverage = listOf(BriefBackupCoverage(complete = true)),
            )
        }
        val model = model(memory, backup = backup)
        model.bind(FIRST)
        advanceUntilIdle()
        model.updateInventory(inventory(), fresh = true)
        advanceUntilIdle()

        assertEquals(1, backup.calls)
        val entry = assertNotNull(
            model.state.value.brief?.entries?.firstOrNull { it.kind == BriefKind.backup },
        )
        assertEquals("Backup finished OK", entry.headline)
        assertEquals("node pve1 · 1m35s", entry.detail)
        assertFalse(entry.lastKnown)
        assertEquals(listOf(task), model.state.value.backupTasks)
    }

    @Test
    fun aConnectionWithoutBackupEvidenceHasNoBackupLine() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        val model = model(memory)
        model.bind(FIRST)
        advanceUntilIdle()
        model.updateInventory(inventory(), fresh = true)
        advanceUntilIdle()

        assertNull(
            model.state.value.brief?.entries?.firstOrNull { it.kind == BriefKind.backup },
        )
    }

    @Test
    fun backupEvidenceFromAnotherConnectionIsNeverShown() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        val now = nowInstant()
        val backup = FakeBackupSource().apply {
            evidence = BackupEvidence(
                connectionId = OTHER,
                checkedAt = now,
                tasks = listOf(BriefBackupTask(now - 1.hours, "pve2", "failed")),
                coverage = listOf(BriefBackupCoverage(complete = true)),
            )
        }
        val model = model(memory, backup = backup)
        model.bind(FIRST)
        advanceUntilIdle()
        model.updateInventory(inventory(), fresh = true)
        advanceUntilIdle()

        assertNull(
            model.state.value.brief?.entries?.firstOrNull { it.kind == BriefKind.backup },
        )
        assertTrue(model.state.value.backupTasks.isEmpty())
    }

    @Test
    fun aFailedBackupReadKeepsPriorEvidenceAsLastKnown() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        val now = nowInstant()
        val backup = FakeBackupSource().apply {
            evidence = BackupEvidence(
                connectionId = CONNECTION,
                checkedAt = now,
                tasks = listOf(BriefBackupTask(now - 1.hours, "pve1", "succeeded")),
                coverage = listOf(BriefBackupCoverage(complete = true)),
            )
        }
        val model = model(memory, backup = backup)
        model.bind(FIRST)
        advanceUntilIdle()
        model.updateInventory(inventory(checkedAt = now), fresh = true)
        advanceUntilIdle()
        val first = assertNotNull(
            model.state.value.brief?.entries?.firstOrNull { it.kind == BriefKind.backup },
        )
        assertFalse(first.lastKnown)

        backup.error = IllegalStateException("offline")
        model.updateInventory(inventory(checkedAt = now + 1.minutes), fresh = true)
        advanceUntilIdle()

        val second = assertNotNull(
            model.state.value.brief?.entries?.firstOrNull { it.kind == BriefKind.backup },
        )
        assertEquals(first.headline, second.headline)
        assertTrue(second.lastKnown)
    }

    @Test
    fun journalEvidenceDrivesTheJournalLineForItsConnection() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        val journal = JournalEvidenceStore()
        journal.record(
            JournalEvidence(
                connectionId = CONNECTION,
                node = "pve1",
                monitored = true,
                permissionChecked = true,
                findings = 2,
                checkedAt = nowInstant(),
            ),
        )
        val model = model(memory, journal = journal)
        model.bind(FIRST)
        advanceUntilIdle()

        val entry = assertNotNull(
            model.state.value.brief?.entries?.firstOrNull { it.kind == BriefKind.journal },
        )
        assertEquals("2 journal findings on 1 node", entry.headline)
        assertEquals(BriefTarget.nodes, entry.target)
    }

    @Test
    fun journalEvidenceForAnotherConnectionKeepsThePlaceholder() = runTest(dispatcher) {
        val memory = BriefMemoryPreferences()
        val journal = JournalEvidenceStore()
        journal.record(
            JournalEvidence(
                connectionId = OTHER,
                node = "pve2",
                monitored = true,
                permissionChecked = true,
                findings = 4,
                checkedAt = nowInstant(),
            ),
        )
        val model = model(memory, journal = journal)
        model.bind(FIRST)
        advanceUntilIdle()

        assertEquals(
            "Node journals are not monitored yet",
            model.state.value.brief?.entries?.firstOrNull { it.kind == BriefKind.journal }?.headline,
        )

        journal.record(
            JournalEvidence(
                connectionId = CONNECTION,
                node = "pve1",
                monitored = true,
                permissionChecked = true,
                findings = 1,
                checkedAt = nowInstant(),
            ),
        )
        advanceUntilIdle()
        assertEquals(
            "1 journal finding on 1 node",
            model.state.value.brief?.entries?.firstOrNull { it.kind == BriefKind.journal }?.headline,
        )
    }
}
