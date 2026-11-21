package com.prady.proxmie.presentation.screens.operations

import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.common.UiText
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.data.inventory.GuestLiveSource
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.connections.TicketAuthentication
import com.prady.proxmie.domain.inventory.GuestLiveStatus
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private class LiveMemoryStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

private fun ticket(issuedAgo: Duration = Duration.ZERO, username: String = "root@pve"): TicketAuthentication {
    val issued = nowInstant() - issuedAgo
    val stamp = (issued.toEpochMilliseconds() / 1000).toString(16).padStart(8, '0')
    return TicketAuthentication.parse(
        mapOf(
            "ticket" to "PVE:$username:$stamp::c3ludGhldGlj",
            "CSRFPreventionToken" to "ABCDEF12:c3ludGhldGlj",
            "username" to username,
        ),
        username,
        issued,
    )
}

private class FakeGuestLiveSource : GuestLiveSource {
    var calls = 0
    var failure: UiText? = null
    val targets = mutableListOf<GuestTarget>()

    override suspend fun read(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Result<GuestLiveStatus> {
        calls++
        targets += target
        failure?.let { return Result.Error(it) }
        return Result.Success(
            GuestLiveStatus(
                target = target,
                status = GuestStatus.running,
                metrics = ResourceMetrics(cpu = 0.3, memory = 512, maxMemory = 1_024),
                readAt = Instant.fromEpochMilliseconds(1_000),
            ),
        )
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class GuestLiveViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun connected(): LiveConnectionController {
        val live = LiveConnectionController(
            ProxmoxClient(FakeProxmoxTransport()),
            SecureConnectionStore(LiveMemoryStorage(), Json),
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

    private fun target(live: LiveConnectionController) =
        GuestTarget(live.state.value.saved?.id ?: "conn", "pve1", GuestKind.container, 200)

    @Test
    fun itPollsEveryTwoSecondsAndStopsWithThePage() = runTest(dispatcher) {
        val live = connected()
        val source = FakeGuestLiveSource()
        val viewModel = GuestLiveViewModel(live, source)

        viewModel.start(target(live))
        runCurrent()
        assertEquals(1, source.calls)
        assertTrue(viewModel.state.value.live)
        assertEquals(0.3, viewModel.state.value.metrics?.cpu)

        advanceTimeBy(1_999)
        runCurrent()
        assertEquals(1, source.calls, "the cadence is two seconds, not near-continuous")

        advanceTimeBy(2)
        runCurrent()
        assertEquals(2, source.calls)

        viewModel.stop()
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(2, source.calls, "leaving the page stops the read")
        assertFalse(viewModel.state.value.live)
    }

    @Test
    fun aFailedReadKeepsTheLastValuesAndDropsTheLiveLabel() = runTest(dispatcher) {
        val live = connected()
        val source = FakeGuestLiveSource()
        val viewModel = GuestLiveViewModel(live, source)

        viewModel.start(target(live))
        runCurrent()
        assertTrue(viewModel.state.value.live)

        source.failure = UiText.Dynamic("Synthetic offline")
        advanceTimeBy(2_001)
        runCurrent()

        assertFalse(viewModel.state.value.live)
        assertEquals("Synthetic offline", viewModel.state.value.failure)
        assertEquals(0.3, viewModel.state.value.metrics?.cpu, "the last reading stays visible")
        viewModel.stop()
    }

    /**
     * The page must keep going after the machine sleeps past its ticket: the
     * next tick renews and reads, instead of parking on "session expired"
     * until the user goes to Settings.
     */
    @Test
    fun aLapsedTicketIsRenewedInsideThePoll() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            loginSession = ticket(issuedAgo = 117.minutes)
            renewSession = ticket()
        }
        val live = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(LiveMemoryStorage(), Json),
        )
        live.connectAndSave(
            name = "Home lab",
            primary = ServerAddress.parse("https://pve.lab:8006"),
            kind = AddressKind.local,
            localBackup = null,
            credential = PasswordCredential("root@pve", "synthetic-password"),
            approvedFingerprint = null,
        )
        val source = FakeGuestLiveSource()
        val viewModel = GuestLiveViewModel(live, source)

        viewModel.start(target(live))
        runCurrent()

        assertTrue(viewModel.state.value.live)
        assertEquals(1, transport.renewCalls)

        advanceTimeBy(2_001)
        runCurrent()

        assertTrue(viewModel.state.value.live)
        assertEquals(1, transport.renewCalls, "a renewed ticket stays good for the next reads")
        assertEquals(1, transport.loginCalls)
        viewModel.stop()
    }

    @Test
    fun aReconnectClearsTheFailureOnTheNextRead() = runTest(dispatcher) {
        val live = connected()
        val source = FakeGuestLiveSource().apply { failure = UiText.Dynamic("Synthetic offline") }
        val viewModel = GuestLiveViewModel(live, source)

        viewModel.start(target(live))
        runCurrent()
        assertFalse(viewModel.state.value.live)

        source.failure = null
        advanceTimeBy(2_001)
        runCurrent()

        assertTrue(viewModel.state.value.live)
        assertNull(viewModel.state.value.failure)
        viewModel.stop()
    }
}
