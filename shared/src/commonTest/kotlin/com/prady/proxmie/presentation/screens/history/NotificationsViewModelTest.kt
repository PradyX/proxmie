package com.prady.proxmie.presentation.screens.history

import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.data.notifications.AlertStore
import com.prady.proxmie.data.notifications.NotificationPreferencesStore
import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.notifications.AlertCode
import com.prady.proxmie.domain.notifications.HealthPolicy
import com.prady.proxmie.domain.notifications.NotificationCategory
import com.prady.proxmie.domain.notifications.NotificationPreferences
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.domain.storage.StorageTarget
import com.prady.proxmie.presentation.screens.inventory.InventoryUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-05T12:05:00Z")
private val T0 = Instant.parse("2026-11-05T12:00:00Z")
private val T1 = Instant.parse("2026-11-05T12:01:00Z")
private val SAVED = SavedConnection(
    id = "server-dddddddddddddddddddddddddddddddd",
    name = "Home lab",
    primary = ServerAddress.parse("https://pve.lab:8006"),
    kind = AddressKind.local,
    tokenId = "root@pam!proxmie",
    primaryFingerprint = "a".repeat(64),
)

private class NotificationsMemoryPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

private fun preferences(
    muted: Set<NotificationCategory> = emptySet(),
    backupResults: Boolean = false,
) = NotificationPreferences(
    mutedCategories = muted,
    backupResults = backupResults,
    health = HealthPolicy(
        storagePressure = true,
        storagePercent = 90,
        samples = 2,
    ),
)

private fun inventory(at: Instant) = LiveInventory(
    connectionId = SAVED.id,
    sourceUrl = "https://pve.lab:8006",
    checkedAt = at,
    nodes = listOf(LiveNode("pve1", NodeStatus.online, ResourceMetrics())),
    guests = emptyList(),
    storages = listOf(
        StorageMount(
            target = StorageTarget(SAVED.id, "pve1", "local"),
            status = StorageStatus.available,
            used = 95,
            total = 100,
        ),
    ),
)

private fun fresh(at: Instant) = InventoryUiState(snapshot = inventory(at), fresh = true)

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(
        preferencesStore: NotificationPreferencesStore,
        alertStore: AlertStore,
        history: OperationHistoryStore,
    ) = NotificationsViewModel(
        preferencesStore = preferencesStore,
        alertStore = alertStore,
        historyStore = history,
        now = { NOW },
        minuteOfDay = { 12 * 60 },
    )

    @Test
    fun storedPreferencesDecideTheAlertAndTheLedgerSurvivesReopening() = runTest(dispatcher) {
        val memory = NotificationsMemoryPreferences()
        val preferenceStore = NotificationPreferencesStore(memory)
        val alertStore = AlertStore(memory)
        val history = OperationHistoryStore()
        preferenceStore.save(
            SAVED.id,
            preferences(muted = setOf(NotificationCategory.Resources)),
        )

        val viewModel = viewModel(preferenceStore, alertStore, history)
        viewModel.bind(SAVED)
        advanceUntilIdle()
        viewModel.observeInventory(fresh(T0))
        advanceUntilIdle()
        viewModel.observeInventory(fresh(T1))
        advanceUntilIdle()

        assertTrue(
            viewModel.state.value.alerts.isEmpty(),
            "a muted Resources category must suppress pressure alerts",
        )

        preferenceStore.save(SAVED.id, preferences())
        viewModel.reloadPreferences()
        advanceUntilIdle()

        val alert = viewModel.state.value.alerts.single()
        assertEquals(AlertCode.StoragePressure, alert.code)
        assertTrue(alert.active)

        val reopened = viewModel(preferenceStore, alertStore, history)
        reopened.bind(SAVED)
        advanceUntilIdle()
        assertEquals(1, reopened.state.value.alerts.size)
        assertTrue(reopened.state.value.alerts.single().active)
    }

    @Test
    fun missingOrCorruptPreferencesFallBackWithoutEnablingOptInAlerts() = runTest(dispatcher) {
        listOf(null, "{not json").forEach { raw ->
            val memory = NotificationsMemoryPreferences()
            if (raw != null) {
                memory.values[NotificationPreferencesStore.key(SAVED.id)] = raw
            }
            val viewModel = viewModel(
                NotificationPreferencesStore(memory),
                AlertStore(memory),
                OperationHistoryStore(),
            )
            viewModel.bind(SAVED)
            advanceUntilIdle()
            viewModel.observeInventory(fresh(T0))
            viewModel.observeInventory(fresh(T1))
            advanceUntilIdle()

            assertTrue(viewModel.state.value.alerts.isEmpty())
        }
    }

    @Test
    fun aSuccessfulBackupOnlyAppearsWhenBackupResultsIsEnabled() = runTest(dispatcher) {
        val memory = NotificationsMemoryPreferences()
        val preferenceStore = NotificationPreferencesStore(memory)
        val history = OperationHistoryStore()
        preferenceStore.save(SAVED.id, preferences(backupResults = false))

        val viewModel = viewModel(preferenceStore, AlertStore(memory), history)
        viewModel.bind(SAVED)
        advanceUntilIdle()

        history.record(
            HistoryEntry.change(
                id = "backup-1",
                at = T0,
                serverName = SAVED.name,
                guestName = "web",
                kind = GuestChangeKind.backup,
                phase = OperationPhase.succeeded,
            ),
        )
        advanceUntilIdle()
        assertTrue(viewModel.state.value.alerts.isEmpty())

        preferenceStore.save(SAVED.id, preferences(backupResults = true))
        viewModel.reloadPreferences()
        advanceUntilIdle()

        assertEquals(
            listOf(AlertCode.BackupSucceeded),
            viewModel.state.value.alerts.map { it.code },
        )
    }
}
