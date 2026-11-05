package com.prady.proxmie.presentation.screens.monitoring

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.monitoring.ObserverClient
import com.prady.proxmie.data.monitoring.ObserverFailure
import com.prady.proxmie.data.monitoring.ObserverFailureKind
import com.prady.proxmie.data.monitoring.ObserverStore
import com.prady.proxmie.data.monitoring.ObserverTransport
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.SavedConnection
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val OBSERVER_TOKEN = "status-token-0123456789"
private const val OBSERVER_URL = "http://192.168.1.7:8791"
private val SERVER_A = "server-${"a".repeat(32)}"
private val SERVER_B = "server-${"b".repeat(32)}"

private val SAVED = SavedConnection(
    id = SERVER_A,
    name = "Home lab",
    primary = ServerAddress.parse("https://pve.lab:8006"),
    kind = AddressKind.local,
    tokenId = "root@pam!proxmie",
    primaryFingerprint = "d".repeat(64),
)

private fun savedObserverStatus(healthy: Boolean = true): JsonObject = buildJsonObject {
    put("version", "1.0.0")
    put("healthy", healthy)
    put("last_poll_at", "2026-10-05T09:13:00Z")
    put("last_success_at", "2026-10-05T09:13:00Z")
    put("last_error", if (healthy) kotlinx.serialization.json.JsonNull else kotlinx.serialization.json.JsonPrimitive("upstream timeout"))
    put("consecutive_failures", if (healthy) 0 else 3)
    putJsonArray("nodes") { add(kotlinx.serialization.json.JsonPrimitive("pve1")) }
    putJsonArray("uncovered_nodes") {}
    put("pending_deliveries", 0)
    putJsonArray("recent_events") {
        add(
            buildJsonObject {
                put("at", "2026-10-05T09:12:00Z")
                put("message", "Backup finished OK · vzdump 100")
            },
        )
    }
}

private class MemorySecureStorage : SecureStorage {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

private class FakeObserverTransport(
    var payload: JsonElement = savedObserverStatus(),
) : ObserverTransport {
    var failure: ObserverFailure? = null
    var calls = 0
    var lastUrl: String? = null
    var lastToken: String? = null

    override suspend fun readStatus(url: String, token: String): JsonElement {
        calls++
        lastUrl = url
        lastToken = token
        failure?.let { throw it }
        return payload
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ObserverSetupViewModelTest {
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
        storage: MemorySecureStorage,
        transport: FakeObserverTransport,
    ) = ObserverSetupViewModel(
        ObserverStore(storage),
        ObserverClient(transport),
    )

    @Test
    fun loadsOnlyTheActiveConnectionsConfigWithoutReadingStatus() = runTest(dispatcher) {
        val storage = MemorySecureStorage()
        ObserverStore(storage).save(
            SERVER_A,
            com.prady.proxmie.domain.monitoring.ObserverConfig.parse(OBSERVER_URL, OBSERVER_TOKEN)!!,
        )
        val transport = FakeObserverTransport()
        val model = viewModel(storage, transport)

        model.bind(SAVED)
        advanceUntilIdle()

        assertTrue(model.state.value.configReady)
        assertFalse(model.state.value.configLoading)
        assertEquals(OBSERVER_URL, model.state.value.config?.url)
        assertEquals(0, transport.calls)
        assertNull(model.state.value.status)
    }

    @Test
    fun aValidSavePersistsAndChecksTheObserver() = runTest(dispatcher) {
        val storage = MemorySecureStorage()
        val transport = FakeObserverTransport()
        val model = viewModel(storage, transport)
        model.bind(SAVED)
        advanceUntilIdle()

        model.save(OBSERVER_URL, OBSERVER_TOKEN)
        advanceUntilIdle()

        assertEquals(OBSERVER_URL, model.state.value.config?.url)
        assertNull(model.state.value.formError)
        assertNotNull(model.state.value.status)
        assertTrue(model.state.value.status!!.healthy)
        assertNull(model.state.value.failure)
        assertEquals(1, model.state.value.saveRevision)
        assertEquals("$OBSERVER_URL/status", transport.lastUrl)
        assertEquals(OBSERVER_TOKEN, transport.lastToken)
        assertNotNull(storage.values[ObserverStore.key(SERVER_A)])
        assertEquals(OBSERVER_URL, ObserverStore(storage).load(SERVER_A)?.url)
    }

    @Test
    fun anInvalidSaveChangesNothingAndRunsNoNetworkRead() = runTest(dispatcher) {
        val storage = MemorySecureStorage()
        val transport = FakeObserverTransport()
        val model = viewModel(storage, transport)
        model.bind(SAVED)
        advanceUntilIdle()

        model.save("http://localhost", "short")
        advanceUntilIdle()

        assertNull(model.state.value.config)
        assertNotNull(model.state.value.formError)
        assertEquals(0, model.state.value.saveRevision)
        assertEquals(0, transport.calls)
        assertTrue(storage.values.isEmpty())
    }

    @Test
    fun refreshReportsSuccessUnhealthyAndReadFailureHonestly() = runTest(dispatcher) {
        val storage = MemorySecureStorage()
        val transport = FakeObserverTransport()
        val model = viewModel(storage, transport)
        model.bind(SAVED)
        advanceUntilIdle()

        model.refresh()
        advanceUntilIdle()
        assertTrue(model.state.value.failure!!.contains("No observer is configured"))

        model.save(OBSERVER_URL, OBSERVER_TOKEN)
        advanceUntilIdle()
        assertTrue(model.state.value.status!!.healthy)

        transport.payload = savedObserverStatus(healthy = false)
        model.refresh()
        advanceUntilIdle()
        assertFalse(model.state.value.status!!.healthy)
        assertNull(model.state.value.failure, "an unhealthy observer is a result, not a read failure")

        transport.failure = ObserverFailure(ObserverFailureKind.unreachable, "connection refused")
        model.refresh()
        advanceUntilIdle()
        assertTrue(model.state.value.failure!!.contains("Could not reach the observer"))
        assertNull(model.state.value.status)
        assertFalse(model.state.value.statusLoading)
    }

    @Test
    fun anotherServerNeverSeesTheFirstServersObserverOrStatus() = runTest(dispatcher) {
        val storage = MemorySecureStorage()
        val transport = FakeObserverTransport()
        val model = viewModel(storage, transport)
        model.bind(SAVED)
        advanceUntilIdle()
        model.save(OBSERVER_URL, OBSERVER_TOKEN)
        advanceUntilIdle()
        assertNotNull(model.state.value.status)

        model.bind(SAVED.copy(id = SERVER_B, name = "Other lab"))
        advanceUntilIdle()

        assertEquals(SERVER_B, model.state.value.saved?.id)
        assertNull(model.state.value.config)
        assertNull(model.state.value.status)
        assertNull(model.state.value.failure)
    }

    @Test
    fun clearForgetsTheLocalConfigAndStatus() = runTest(dispatcher) {
        val storage = MemorySecureStorage()
        val model = viewModel(storage, FakeObserverTransport())
        model.bind(SAVED)
        advanceUntilIdle()
        model.save(OBSERVER_URL, OBSERVER_TOKEN)
        advanceUntilIdle()

        model.clear()
        advanceUntilIdle()

        assertNull(model.state.value.config)
        assertNull(model.state.value.status)
        assertNull(model.state.value.failure)
        assertNull(storage.values[ObserverStore.key(SERVER_A)])
    }

    @Test
    fun refreshMapsUnexpectedKeysAndTransportErrorsToFixedMessages() = runTest(dispatcher) {
        val storage = MemorySecureStorage()
        val transport = object : ObserverTransport {
            override suspend fun readStatus(url: String, token: String): JsonElement {
                throw IllegalArgumentException("synthetic")
            }
        }
        val model = ObserverSetupViewModel(ObserverStore(storage), ObserverClient(transport))
        model.bind(SAVED)
        advanceUntilIdle()
        model.save(OBSERVER_URL, OBSERVER_TOKEN)
        advanceUntilIdle()

        assertEquals(
            "Reading the observer failed for an unknown reason.",
            model.state.value.failure,
        )
        assertFalse(model.state.value.failure!!.contains(OBSERVER_TOKEN))
    }
}
