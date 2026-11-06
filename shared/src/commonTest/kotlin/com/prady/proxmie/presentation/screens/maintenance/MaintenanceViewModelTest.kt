package com.prady.proxmie.presentation.screens.maintenance

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.companion.MaintenanceStore
import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.SavedConnection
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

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

private val FIRST = SavedConnection(
    id = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
    name = "Home lab",
    primary = ServerAddress.parse("https://pve.lab:8006"),
    kind = AddressKind.local,
    tokenId = "root@pam!proxmie",
    primaryFingerprint = "d".repeat(64),
)

private val SECOND = FIRST.copy(
    id = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
    name = "Cabin lab",
)

private fun expiry(hours: Int = 4): Instant = nowInstant() + hours.hours

@OptIn(ExperimentalCoroutinesApi::class)
class MaintenanceViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(memory: MemoryPreferences) =
        MaintenanceViewModel(MaintenanceStore(memory))

    @Test
    fun aWindowIsPlannedAndSurvivesANewViewModel() = runTest(dispatcher) {
        val memory = MemoryPreferences()
        val first = viewModel(memory)
        first.bind(FIRST)
        advanceUntilIdle()
        assertTrue(first.state.value.ready)
        assertTrue(first.state.value.windows.isEmpty())

        val planned = first.plan(
            title = "  Upgrade pve1  ",
            note = "Watch the Ceph rebalance",
            expiresAt = expiry(),
            steps = listOf("Confirm backups ran", "Drain guests"),
        )
        advanceUntilIdle()
        assertTrue(planned)
        assertEquals(1, first.state.value.windows.size)
        assertEquals("Upgrade pve1", first.state.value.windows.single().title)
        assertNull(first.state.value.problem)

        val second = viewModel(memory)
        second.bind(FIRST)
        advanceUntilIdle()
        assertEquals(1, second.state.value.windows.size)
        assertEquals(2, second.state.value.windows.single().steps.size)
    }

    @Test
    fun stepsToggleAndWindowsRemoveThroughTheStore() = runTest(dispatcher) {
        val memory = MemoryPreferences()
        val model = viewModel(memory)
        model.bind(FIRST)
        advanceUntilIdle()
        model.plan("Upgrade pve1", null, expiry(), listOf("Backups", "Drain"))
        advanceUntilIdle()

        val window = model.state.value.windows.single()
        model.toggleStep(window.id, window.steps.first().id)
        advanceUntilIdle()
        assertEquals(1, model.state.value.windows.single().doneSteps)
        assertEquals(1, viewModel(memory).also { it.bind(FIRST) }.also { advanceUntilIdle() }
            .state.value.windows.single().doneSteps)

        val restored = viewModel(memory)
        restored.bind(FIRST)
        advanceUntilIdle()
        val restoredWindow = restored.state.value.windows.single()
        restored.remove(restoredWindow.id)
        advanceUntilIdle()
        assertTrue(restored.state.value.windows.isEmpty())
        assertTrue(viewModel(memory).also { it.bind(FIRST); advanceUntilIdle() }.state.value.windows.isEmpty())
    }

    @Test
    fun aSixthWindowAndAnExpiredExpiryAreRefusedWithAReason() = runTest(dispatcher) {
        val model = viewModel(MemoryPreferences())
        model.bind(FIRST)
        advanceUntilIdle()
        repeat(5) { index ->
            assertTrue(model.plan("Window $index", null, expiry(), emptyList()))
            advanceUntilIdle()
        }
        assertEquals(5, model.state.value.windows.size)

        assertFalse(model.plan("Window 6", null, expiry(), emptyList()))
        assertNotNull(model.state.value.problem)
        assertEquals(5, model.state.value.windows.size)

        val fresh = viewModel(MemoryPreferences())
        fresh.bind(FIRST)
        advanceUntilIdle()
        assertFalse(fresh.plan("Already over", null, nowInstant() - 1.minutes, emptyList()))
        assertTrue(fresh.state.value.windows.isEmpty())

        assertFalse(fresh.plan("A title " + "x".repeat(80), null, expiry(), emptyList()))
        assertTrue(fresh.state.value.windows.isEmpty())
    }

    @Test
    fun switchingConnectionsNeverLeaksWindows() = runTest(dispatcher) {
        val memory = MemoryPreferences()
        val model = viewModel(memory)
        model.bind(FIRST)
        advanceUntilIdle()
        model.plan("Home upgrade", null, expiry(), emptyList())
        advanceUntilIdle()
        assertEquals(1, model.state.value.windows.size)

        model.bind(SECOND)
        advanceUntilIdle()
        assertEquals(SECOND.id, model.state.value.connectionId)
        assertTrue(model.state.value.windows.isEmpty())

        model.bind(null)
        advanceUntilIdle()
        assertNull(model.state.value.connectionId)
        assertTrue(model.state.value.windows.isEmpty())
    }

    @Test
    fun aWindowCannotBePlannedWithoutAConnection() = runTest(dispatcher) {
        val model = viewModel(MemoryPreferences())
        assertFalse(model.plan("Upgrade", null, expiry(), emptyList()))
        assertEquals("Connect to a server first.", model.state.value.problem)
    }
}
