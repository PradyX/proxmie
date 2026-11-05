package com.prady.proxmie.presentation.screens.notifications

import com.prady.proxmie.data.notifications.AlertMonitorState
import com.prady.proxmie.data.notifications.AlertStream
import com.prady.proxmie.data.notifications.NotificationPreferencesStore
import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.notifications.NotificationCategory
import com.prady.proxmie.domain.notifications.NotificationPreferences
import com.prady.proxmie.domain.notifications.NotificationSeverity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

private class PreferencesAlertStream : AlertStream {
    override val state: StateFlow<AlertMonitorState> = MutableStateFlow(AlertMonitorState())
    var reloads = 0
    override fun setVisible(visible: Boolean) = Unit
    override fun reloadPreferences() {
        reloads++
    }
}

private val SAVED = SavedConnection(
    id = "server-cccccccccccccccccccccccccccccccc",
    name = "Home lab",
    primary = ServerAddress.parse("https://pve.lab:8006"),
    kind = AddressKind.local,
    tokenId = "root@pam!proxmie",
    primaryFingerprint = "d".repeat(64),
)

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationPreferencesViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadsTheSavedServerAndPersistsEveryUpdate() = runTest(dispatcher) {
        val memory = MemoryPreferences()
        val store = NotificationPreferencesStore(memory)
        store.save(
            SAVED.id,
            NotificationPreferences(
                mutedCategories = setOf(NotificationCategory.Backups),
                minimumSeverity = NotificationSeverity.Critical,
            ),
        )

        val alerts = PreferencesAlertStream()
        val viewModel = NotificationPreferencesViewModel(store, alerts)
        viewModel.bind(SAVED)
        advanceUntilIdle()

        assertTrue(viewModel.state.value.ready)
        assertEquals(setOf(NotificationCategory.Backups), viewModel.state.value.preferences.mutedCategories)
        assertEquals(NotificationSeverity.Critical, viewModel.state.value.preferences.minimumSeverity)

        viewModel.update(
            viewModel.state.value.preferences.copy(
                quietHours = true,
                quietStartMinutes = 60,
                quietEndMinutes = 120,
                retentionDays = 7,
            ),
        )
        advanceUntilIdle()

        val stored = store.load(SAVED.id)
        assertTrue(stored.quietHours)
        assertEquals(60, stored.quietStartMinutes)
        assertEquals(120, stored.quietEndMinutes)
        assertEquals(7, stored.retentionDays)
    }

    @Test
    fun noConnectionLeavesThePageDisabledAndWritesNothing() = runTest(dispatcher) {
        val memory = MemoryPreferences()
        val viewModel = NotificationPreferencesViewModel(
            NotificationPreferencesStore(memory),
            PreferencesAlertStream(),
        )
        viewModel.bind(null)
        advanceUntilIdle()

        assertFalse(viewModel.state.value.ready)
        viewModel.update(NotificationPreferences(quietHours = true))
        advanceUntilIdle()

        assertTrue(memory.values.isEmpty())
    }

    @Test
    fun bindingAnotherServerDoesNotCarryTheFirstServersChoices() = runTest(dispatcher) {
        val memory = MemoryPreferences()
        val store = NotificationPreferencesStore(memory)
        store.save(SAVED.id, NotificationPreferences(quietHours = true))
        val other = SAVED.copy(
            id = "server-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee",
            name = "Other lab",
        )

        val viewModel = NotificationPreferencesViewModel(store, PreferencesAlertStream())
        viewModel.bind(SAVED)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.preferences.quietHours)

        viewModel.bind(other)
        advanceUntilIdle()

        assertEquals(other, viewModel.state.value.saved)
        assertFalse(viewModel.state.value.preferences.quietHours)
    }
}
