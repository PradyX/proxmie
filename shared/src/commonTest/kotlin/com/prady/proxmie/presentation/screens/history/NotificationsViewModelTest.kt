package com.prady.proxmie.presentation.screens.history

import com.prady.proxmie.data.notifications.AlertMonitorState
import com.prady.proxmie.data.notifications.AlertStream
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.notifications.Alert
import com.prady.proxmie.domain.notifications.AlertCode
import com.prady.proxmie.domain.operations.OperationPhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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

private val AT = Instant.parse("2026-11-05T12:00:00Z")
private val SAVED = SavedConnection(
    id = "server-dddddddddddddddddddddddddddddddd",
    name = "Home lab",
    primary = ServerAddress.parse("https://pve.lab:8006"),
    kind = AddressKind.local,
    tokenId = "root@pam!proxmie",
    primaryFingerprint = "a".repeat(64),
)

private class FakeAlertStream(state: AlertMonitorState) : AlertStream {
    override val state: StateFlow<AlertMonitorState> = MutableStateFlow(state)
    var visible: Boolean? = null
    var reloads = 0

    override fun setVisible(visible: Boolean) {
        this.visible = visible
    }

    override fun reloadPreferences() {
        reloads++
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun theSurfaceConsumesTheSharedLedgerAndFiltersReceipts() = runTest(dispatcher) {
        val alert = Alert(
            id = "storage:a@1",
            key = "storage:a",
            code = AlertCode.StoragePressure,
            subject = "local",
            detail = "95% full",
            at = AT,
        )
        val stream = FakeAlertStream(
            AlertMonitorState(
                saved = SAVED,
                alerts = listOf(alert),
                evaluatedAt = AT,
            ),
        )
        val viewModel = NotificationsViewModel(stream)
        val collection = launch { viewModel.state.collect { } }
        advanceUntilIdle()

        assertEquals(listOf(alert), viewModel.state.value.alerts)
        assertEquals(SAVED, viewModel.state.value.saved)
        viewModel.filter(OperationPhase.failed)
        advanceUntilIdle()
        assertEquals(OperationPhase.failed, viewModel.state.value.phase)

        viewModel.setVisible(true)
        viewModel.reloadPreferences()
        assertTrue(stream.visible == true)
        assertEquals(1, stream.reloads)
        collection.cancel()
    }
}
