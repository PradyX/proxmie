package com.prady.proxmie.presentation.screens.brief

import com.prady.proxmie.data.companion.GuestPinStore
import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.companion.GuestPinKey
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

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val OTHER = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

private class PinMemoryPreferences(var failWrites: Boolean = false) : PreferenceStore {
    val values = mutableMapOf<String, String>()
    var writes = 0
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        if (failWrites) throw IllegalStateException("disk full")
        writes++
        values[key] = value
    }
    override suspend fun remove(key: String) {
        if (failWrites) throw IllegalStateException("disk full")
        values.remove(key)
    }
}

private class PinGatedPreferences : PreferenceStore {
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

@OptIn(ExperimentalCoroutinesApi::class)
class GuestPinsViewModelTest {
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
    fun bindLoadsAndToggleRoundTripsThroughTheSharedStore() = runTest(dispatcher) {
        val memory = PinMemoryPreferences()
        val model = GuestPinsViewModel(GuestPinStore(memory))
        model.bind(CONNECTION)
        advanceUntilIdle()
        assertTrue(model.state.value.ready)
        assertTrue(model.state.value.pins.isEmpty())

        model.toggle(CONNECTION, "vm-100")
        advanceUntilIdle()
        assertEquals(setOf(GuestPinKey(CONNECTION, "vm-100").key), model.state.value.pins)
        assertNull(model.state.value.problem)
        assertEquals(setOf(GuestPinKey(CONNECTION, "vm-100").key), GuestPinStore(memory).load(CONNECTION))

        val second = GuestPinsViewModel(GuestPinStore(memory))
        second.bind(CONNECTION)
        advanceUntilIdle()
        assertEquals(model.state.value.pins, second.state.value.pins)

        model.toggle(CONNECTION, "vm-100")
        advanceUntilIdle()
        assertTrue(model.state.value.pins.isEmpty())
        assertTrue(GuestPinStore(memory).load(CONNECTION).isEmpty())
    }

    @Test
    fun aFailedWriteKeepsThePinAndReportsIt() = runTest(dispatcher) {
        val memory = PinMemoryPreferences()
        val model = GuestPinsViewModel(GuestPinStore(memory))
        model.bind(CONNECTION)
        advanceUntilIdle()

        memory.failWrites = true
        model.toggle(CONNECTION, "vm-100")
        advanceUntilIdle()

        assertTrue(GuestPinKey(CONNECTION, "vm-100").key in model.state.value.pins)
        assertNotNull(model.state.value.problem)
        assertTrue("only in memory" in model.state.value.problem.orEmpty())
        assertTrue(memory.values.isEmpty())

        memory.failWrites = false
        model.toggle(CONNECTION, "vm-100")
        advanceUntilIdle()
        assertTrue(model.state.value.pins.isEmpty())
        assertNull(model.state.value.problem)
    }

    @Test
    fun aChangeMadeDuringTheInitialReadWins() = runTest(dispatcher) {
        val memory = PinGatedPreferences()
        val model = GuestPinsViewModel(GuestPinStore(memory))
        model.bind(CONNECTION)
        runCurrent()
        assertEquals(CONNECTION, model.state.value.connectionId)
        assertTrue(model.state.value.loading)

        model.bind(OTHER)
        runCurrent()
        assertEquals(OTHER, model.state.value.connectionId)

        memory.gate.complete(Unit)
        advanceUntilIdle()

        val state = model.state.value
        assertEquals(OTHER, state.connectionId)
        assertTrue(state.ready)
        assertFalse(state.loading)
        assertTrue(state.pins.isEmpty())
    }

    @Test
    fun bindingAnotherConnectionNeverLeaksPins() = runTest(dispatcher) {
        val memory = PinMemoryPreferences()
        GuestPinStore(memory).save(CONNECTION, setOf(GuestPinKey(CONNECTION, "vm-100").key))
        val model = GuestPinsViewModel(GuestPinStore(memory))
        model.bind(CONNECTION)
        advanceUntilIdle()
        assertEquals(1, model.state.value.pins.size)

        model.bind(OTHER)
        advanceUntilIdle()
        assertEquals(OTHER, model.state.value.connectionId)
        assertTrue(model.state.value.pins.isEmpty())

        model.bind(null)
        advanceUntilIdle()
        assertNull(model.state.value.connectionId)
        assertTrue(model.state.value.pins.isEmpty())
    }

    @Test
    fun aMalformedRouteIsIgnored() = runTest(dispatcher) {
        val memory = PinMemoryPreferences()
        val model = GuestPinsViewModel(GuestPinStore(memory))
        model.bind(CONNECTION)
        advanceUntilIdle()

        model.toggle(CONNECTION, "")
        advanceUntilIdle()

        assertTrue(model.state.value.pins.isEmpty())
        assertEquals(0, memory.writes)
    }
}
