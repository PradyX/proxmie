package com.prady.proxmie.data.demo

import com.prady.proxmie.data.connections.ConnectionStore
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.connections.LivePhase
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.presentation.screens.connections.ConnectionsViewModel
import com.prady.proxmie.testing.FakeProxmoxTransport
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
import kotlin.time.Instant

private class DemoStore(var saved: SavedConnection? = null) : ConnectionStore {
    override suspend fun load(): SavedConnection? = saved

    override suspend fun credentialFor(profile: SavedConnection): ConnectionCredential =
        DemoMode.credential()

    override suspend fun save(profile: SavedConnection, credential: ConnectionCredential) {
        saved = profile
    }

    override suspend fun saveMetadata(profile: SavedConnection) {
        saved = profile
    }

    override suspend fun remove(id: String) {
        saved = null
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DemoModeTest {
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
    fun theReviewerAddressIsReservedCaseInsensitively() {
        assertTrue(DemoMode.matches("demo@playstore"))
        assertTrue(DemoMode.matches("  DEMO@PLAYSTORE/ "))
        assertTrue(DemoMode.matches("https://demo.playstore"))
        assertFalse(DemoMode.matches("demo@playstore.example"))
        assertFalse(DemoMode.matches("https://pve.lab:8006"))
    }

    @Test
    fun theDemoProfilePassesSavedConnectionValidation() {
        val decoded = SavedConnection.fromMap(DemoMode.profile.toMap())
        assertEquals(DemoMode.CONNECTION_ID, decoded.id)
        assertEquals(DemoMode.URL, decoded.primary.url)
        assertEquals(DemoMode.TOKEN_ID, decoded.tokenId)
        assertTrue(decoded.autoConnect)
    }

    @Test
    fun theSampleClusterHasEnoughDataForEveryHomeCard() {
        val inventory = DemoMode.inventory(
            DemoMode.CONNECTION_ID,
            DemoMode.URL,
            Instant.parse("2026-11-13T12:00:00Z"),
        )
        assertEquals(2, inventory.nodes.size)
        assertEquals(7, inventory.guests.size)
        assertEquals(5, inventory.running)
        assertEquals(2, inventory.stopped)
        assertEquals(4, inventory.storages.size)
        assertTrue(inventory.nodes.all { it.status == NodeStatus.online })
        assertFalse(inventory.partial)
    }

    @Test
    fun openingTheDemoNeverCallsTheTransportOrSavesARealCredential() = runTest {
        val transport = FakeProxmoxTransport()
        val store = DemoStore()
        val controller = LiveConnectionController(ProxmoxClient(transport), store)

        assertTrue(controller.connectDemo())

        val state = controller.state.value
        assertEquals(LivePhase.connected, state.phase)
        assertTrue(state.connected)
        assertEquals(DemoMode.NAME, state.saved?.name)
        assertEquals(DemoMode.URL, state.verification?.activeUrl)
        assertNotNull(controller.activeSession)
        assertNotNull(controller.activeCertificate)
        assertEquals(DemoMode.CONNECTION_ID, store.saved?.id)
        assertTrue(transport.inspectAddresses.isEmpty())
        assertEquals(0, transport.loginCalls)
    }

    @Test
    fun theDemoRestoresLocallyWithoutANetworkProbe() = runTest {
        val transport = FakeProxmoxTransport()
        val store = DemoStore(DemoMode.profile)
        val controller = LiveConnectionController(ProxmoxClient(transport), store)

        assertTrue(controller.restore())

        assertTrue(controller.state.value.connected)
        assertEquals(DemoMode.CONNECTION_ID, controller.state.value.saved?.id)
        assertTrue(transport.inspectAddresses.isEmpty())
        assertEquals(0, transport.loginCalls)
    }

    @Test
    fun leavingTheDemoClearsTheProfileAndDoesNotProbe() = runTest {
        val transport = FakeProxmoxTransport()
        val store = DemoStore(DemoMode.profile)
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertTrue(controller.restore())

        assertTrue(controller.disconnect())
        assertEquals(LivePhase.disconnected, controller.state.value.phase)
        assertNull(controller.activeSession)
        assertNull(controller.activeCertificate)
        assertFalse(assertNotNull(store.saved).autoConnect)

        assertTrue(controller.remove())
        assertNull(store.saved)
        assertNull(controller.state.value.saved)
        assertEquals(0, transport.loginCalls)
    }

    @Test
    fun enteringTheAddressInSetupOpensTheDemoAndNavigatesHome() = runTest {
        val transport = FakeProxmoxTransport()
        val controller = LiveConnectionController(ProxmoxClient(transport), DemoStore())
        val viewModel = ConnectionsViewModel(controller)

        viewModel.onAddressChange(DemoMode.ADDRESS)
        viewModel.next()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.connected)
        assertEquals(DemoMode.NAME, viewModel.uiState.value.name)
        assertEquals(DemoMode.URL, viewModel.uiState.value.normalizedAddress)
        assertEquals(LivePhase.connected, controller.state.value.phase)
        assertTrue(transport.inspectAddresses.isEmpty())
    }
}
