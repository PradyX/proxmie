package com.prady.proxmie.presentation.screens.console

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.data.console.ConsoleRepository
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.console.ConsoleMode
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private class MemoryStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) { values[key] = value }
    override suspend fun delete(key: String) { values.remove(key) }
}

private val TARGET = GuestTarget("conn-1", "pve1", GuestKind.vm, 100)

@OptIn(ExperimentalCoroutinesApi::class)
class ConsoleViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun connected(transport: FakeProxmoxTransport): LiveConnectionController {
        val live = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(MemoryStorage(), Json),
        )
        live.connectAndSave(
            name = "Home lab",
            primary = ServerAddress.parse("https://pve.lab:8006"),
            kind = AddressKind.local,
            localBackup = null,
            credential = ApiToken("root@pve!companion", "synthetic-not-a-real-token"),
            approvedFingerprint = null,
        )
        return live
    }

    @Test
    fun openingWithoutAConnectionFailsClosed() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = LiveConnectionController(ProxmoxClient(transport), SecureConnectionStore(MemoryStorage(), Json))
        val vm = ConsoleViewModel(ConsoleRepository(transport), live)
        vm.open(TARGET)
        advanceUntilIdle()
        assertNull(vm.state.value.session)
        assertNotNull(vm.state.value.failure)
        assertEquals(0, transport.consoleCalls)
    }

    @Test
    fun aTicketBecomesAReadySession() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            consolePayload = mapOf("ticket" to "t", "port" to 5900, "user" to "root@pam")
        }
        val vm = ConsoleViewModel(ConsoleRepository(transport), connected(transport))
        vm.open(TARGET)
        advanceUntilIdle()
        assertTrue(vm.state.value.ready)
        assertEquals(5900, vm.state.value.session?.port)
        assertNull(vm.state.value.failure)
    }

    @Test
    fun aContainerGraphicalRequestExplainsItself() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            consolePayload = mapOf("ticket" to "t", "port" to 5900, "user" to "root@pam")
        }
        val vm = ConsoleViewModel(ConsoleRepository(transport), connected(transport))
        vm.chooseMode(ConsoleMode.graphical)
        vm.open(GuestTarget("conn-1", "pve1", GuestKind.container, 101))
        advanceUntilIdle()
        assertNull(vm.state.value.session)
        assertTrue(vm.state.value.failure?.contains("terminal") == true)
    }

    @Test
    fun closingClearsTheSession() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            consolePayload = mapOf("ticket" to "t", "port" to 5900, "user" to "root@pam")
        }
        val vm = ConsoleViewModel(ConsoleRepository(transport), connected(transport))
        vm.open(TARGET)
        advanceUntilIdle()
        vm.close()
        assertNull(vm.state.value.session)
        assertNull(vm.state.value.failure)
    }
}
