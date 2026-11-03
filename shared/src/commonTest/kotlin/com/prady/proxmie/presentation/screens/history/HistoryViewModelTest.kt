package com.prady.proxmie.presentation.screens.history

import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.operations.OperationPhase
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
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-03T12:00:00Z")

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun entry(id: String, phase: OperationPhase) = HistoryEntry.change(
        id = id, at = NOW, serverName = "Home lab", guestName = "web",
        kind = GuestChangeKind.snapshot, phase = phase,
    )

    @Test
    fun theTimelineFollowsTheStore() = runTest(dispatcher) {
        val store = OperationHistoryStore()
        val vm = HistoryViewModel(store)
        advanceUntilIdle()
        store.record(entry("a", OperationPhase.uncertain))
        store.record(entry("b", OperationPhase.succeeded))
        advanceUntilIdle()
        assertEquals(listOf("b", "a"), vm.state.value.entries.map { it.id })
        vm.filter(OperationPhase.uncertain)
        assertEquals(listOf("a"), vm.state.value.visible.map { it.id })
        vm.filter(null)
        assertEquals(2, vm.state.value.visible.size)
    }
}
