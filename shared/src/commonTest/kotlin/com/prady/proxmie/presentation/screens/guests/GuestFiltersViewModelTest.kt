package com.prady.proxmie.presentation.screens.guests

import com.prady.proxmie.data.companion.GuestFilterStore
import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.inventory.GuestStateFilter
import com.prady.proxmie.domain.inventory.SavedGuestFilter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val OTHER = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

private class FilterPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    var readGate: CompletableDeferred<Unit>? = null
    var failWrites = false
    override suspend fun read(key: String): String? {
        readGate?.await()
        return values[key]
    }
    override suspend fun write(key: String, value: String) {
        if (failWrites) error("no room")
        values[key] = value
    }
    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

private fun saved(
    name: String,
    kind: GuestKind? = null,
    state: GuestStateFilter = GuestStateFilter.all,
): SavedGuestFilter = assertNotNull(SavedGuestFilter.parse(name, kind, state))

class GuestFiltersViewModelTest {
    @Test
    fun bindingLoadsOnlyTheActiveConnectionsPresets() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val preferences = FilterPreferences()
            val store = GuestFilterStore(preferences)
            store.save(CONNECTION, listOf(saved("Running VMs", GuestKind.vm, GuestStateFilter.running)))
            store.save(OTHER, listOf(saved("All containers", GuestKind.container)))
            val viewModel = GuestFiltersViewModel(store)

            viewModel.bind(CONNECTION)
            advanceUntilIdle()
            assertEquals(listOf("Running VMs"), viewModel.state.value.filters.map { it.name })
            assertTrue(viewModel.state.value.ready)

            viewModel.bind(OTHER)
            advanceUntilIdle()
            assertEquals(listOf("All containers"), viewModel.state.value.filters.map { it.name })

            viewModel.bind(null)
            assertEquals(GuestFiltersUiState(), viewModel.state.value)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun aSaveMadeDuringTheReadIsNotClobberedByTheOlderStoredList() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val preferences = FilterPreferences()
            preferences.values[GuestFilterStore.key(CONNECTION)] =
                """{"schemaVersion":1,"values":["${saved("Stored").toJson()}"]}"""
            preferences.readGate = CompletableDeferred()
            val viewModel = GuestFiltersViewModel(GuestFilterStore(preferences))

            viewModel.bind(CONNECTION)
            runCurrent()
            viewModel.add("Brand new", GuestKind.vm, GuestStateFilter.running)
            preferences.readGate?.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf("Brand new"), viewModel.state.value.filters.map { it.name })
            assertTrue(viewModel.state.value.ready)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun invalidNamesAreRejectedAndTheShortlistStopsAtTwenty() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val preferences = FilterPreferences()
            val viewModel = GuestFiltersViewModel(GuestFilterStore(preferences))
            viewModel.bind(CONNECTION)
            advanceUntilIdle()

            viewModel.add("", null, GuestStateFilter.all)
            viewModel.add("n".repeat(41), null, GuestStateFilter.all)
            assertTrue(viewModel.state.value.filters.isEmpty())

            repeat(GuestFiltersViewModel.MaxFilters) { index ->
                viewModel.add("Filter $index", GuestKind.container, GuestStateFilter.stopped)
            }
            viewModel.add("Over the cap", null, GuestStateFilter.all)
            advanceUntilIdle()

            assertEquals(GuestFiltersViewModel.MaxFilters, viewModel.state.value.filters.size)
            val stored = GuestFilterStore(preferences).load(CONNECTION)
            assertEquals(GuestFiltersViewModel.MaxFilters, stored.size)
            assertTrue(stored.none { it.name == "Over the cap" })
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun removingDeletesThePresetByIdAndPersistsTheRest() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val preferences = FilterPreferences()
            val viewModel = GuestFiltersViewModel(GuestFilterStore(preferences))
            viewModel.bind(CONNECTION)
            viewModel.add("Keep", GuestKind.vm, GuestStateFilter.running)
            viewModel.add("Delete", GuestKind.container, GuestStateFilter.stopped)
            advanceUntilIdle()

            val removed = viewModel.state.value.filters.first { it.name == "Delete" }
            viewModel.remove(removed.id)
            advanceUntilIdle()

            assertEquals(listOf("Keep"), viewModel.state.value.filters.map { it.name })
            assertEquals(listOf("Keep"), GuestFilterStore(preferences).load(CONNECTION).map { it.name })
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun aFailedWriteLeavesThePresetInMemory() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val preferences = FilterPreferences().apply { failWrites = true }
            val viewModel = GuestFiltersViewModel(GuestFilterStore(preferences))
            viewModel.bind(CONNECTION)
            viewModel.add("Only in memory", null, GuestStateFilter.templates)
            advanceUntilIdle()

            assertEquals(listOf("Only in memory"), viewModel.state.value.filters.map { it.name })
            assertTrue(GuestFilterStore(preferences).load(CONNECTION).isEmpty())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun aCorruptDocumentReadsAsReadyAndEmpty() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val preferences = FilterPreferences()
            preferences.values[GuestFilterStore.key(CONNECTION)] = "{not json"
            val viewModel = GuestFiltersViewModel(GuestFilterStore(preferences))
            viewModel.bind(CONNECTION)
            advanceUntilIdle()

            assertTrue(viewModel.state.value.filters.isEmpty())
            assertTrue(viewModel.state.value.ready)
            assertEquals("{not json", preferences.values[GuestFilterStore.key(CONNECTION)])
        } finally {
            Dispatchers.resetMain()
        }
    }
}
