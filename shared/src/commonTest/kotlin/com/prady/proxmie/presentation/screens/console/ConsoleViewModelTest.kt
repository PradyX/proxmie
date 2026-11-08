package com.prady.proxmie.presentation.screens.console

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.data.console.ConsoleRepository
import com.prady.proxmie.data.console.ConsoleSocket
import com.prady.proxmie.data.console.ConsoleSocketFactory
import com.prady.proxmie.data.console.ConsoleSocketFailure
import com.prady.proxmie.data.console.ConsoleSocketRequest
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.console.ConsoleMode
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.StandardTestDispatcher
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

private val TICKET = "pve-root@pam-0-abc123"

private fun ticketPayload() = mapOf(
    "ticket" to TICKET,
    "port" to 5900,
    "user" to "root@pam",
)

private class FakeSocketFactory : ConsoleSocketFactory {
    val requests = mutableListOf<ConsoleSocketRequest>()
    val sent = mutableListOf<ByteArray>()
    val frames = Channel<ByteArray>(Channel.UNLIMITED)
    var failWith: ConnectionFailure? = null
    var closes = 0

    override suspend fun open(
        request: ConsoleSocketRequest,
        certificate: CertificateDetails,
    ): ConsoleSocket {
        requests += request
        failWith?.let { throw ConsoleSocketFailure(it) }
        return object : ConsoleSocket {
            override val incoming = frames.receiveAsFlow()
            override suspend fun send(bytes: ByteArray) { sent += bytes }
            override suspend fun close() { closes++ }
        }
    }
}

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
        transport.readPayload = mapOf(
            "version" to mapOf("version" to "9.1.2", "release" to "9.1"),
            "permissions" to mapOf("/" to mapOf("VM.Console" to 1)),
        )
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

    private fun guest(
        live: LiveConnectionController,
        kind: GuestKind = GuestKind.container,
        status: GuestStatus = GuestStatus.running,
    ) = LiveGuest(
        connectionId = live.state.value.saved!!.id,
        id = 101,
        kind = kind,
        node = "pve1",
        name = "adguard",
        status = status,
        template = false,
        metrics = ResourceMetrics(),
    )

    @Test
    fun openingWithoutAConnectionIsBlockedBeforeAnyRequest() = runTest {
        val transport = FakeProxmoxTransport()
        val live = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(MemoryStorage(), Json),
        )
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, FakeSocketFactory())
        val guest = LiveGuest(
            connectionId = "conn-1",
            id = 101,
            kind = GuestKind.container,
            node = "pve1",
            name = "adguard",
            status = GuestStatus.running,
            template = false,
            metrics = ResourceMetrics(),
        )
        vm.sync(guest, fresh = true)
        vm.open(guest)
        dispatcher.scheduler.runCurrent()
        assertNull(vm.state.value.failure)
        assertNotNull(vm.state.value.blockedReason)
        assertEquals(0, transport.consoleCalls)
    }

    @Test
    fun aStoppedGuestIsBlockedBeforeAnyTicket() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, FakeSocketFactory())
        val stopped = guest(live, status = GuestStatus.stopped)
        vm.sync(stopped, fresh = true)
        vm.open(stopped)
        dispatcher.scheduler.runCurrent()
        assertTrue(vm.state.value.blockedReason!!.contains("not running"))
        assertEquals(0, transport.consoleCalls)
    }

    @Test
    fun aTicketThenOkBecomesAConnectedTerminal() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val sockets = FakeSocketFactory()
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, sockets)
        val target = guest(live)
        vm.sync(target, fresh = true)
        vm.open(target)
        dispatcher.scheduler.runCurrent()

        try {
            assertEquals(1, transport.consoleCalls)
            assertEquals(1, sockets.requests.size)
            val request = sockets.requests.single()
            assertTrue(
                request.url.startsWith(
                    "wss://pve.lab:8006/api2/json/nodes/pve1/lxc/101/vncwebsocket?port=5900",
                ),
                request.url,
            )
            assertEquals("https://pve.lab:8006", request.headers.getValue("Origin"))
            assertEquals(
                "root@pam:$TICKET\n",
                sockets.sent.single().decodeToString(),
            )

            sockets.frames.send("OK".encodeToByteArray())
            sockets.frames.send("adguard login:\n".encodeToByteArray())
            dispatcher.scheduler.runCurrent()

            assertEquals(ConsolePhase.connected, vm.state.value.phase)
            assertEquals("adguard login:", vm.output.value.lines.first())
        } finally {
            // A live session keeps a 30 s keepalive timer on this scheduler;
            // closing it before teardown keeps the test clock idle.
            vm.close()
            dispatcher.scheduler.runCurrent()
        }
    }

    @Test
    fun terminalFramesAppendToTheBufferAndAdvanceTheScrollRevision() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val sockets = FakeSocketFactory()
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, sockets)
        val target = guest(live)
        vm.sync(target, fresh = true)
        vm.open(target)
        dispatcher.scheduler.runCurrent()

        try {
            // The first frame carries OK plus the first output. The renderer
            // scrolls to lines.lastIndex whenever revision advances.
            sockets.frames.send("OKbanner line\n".encodeToByteArray())
            dispatcher.scheduler.runCurrent()
            val first = vm.output.value
            assertEquals(listOf("banner line", ""), first.lines)
            assertEquals(1, first.revision)

            sockets.frames.send("second\nthird".encodeToByteArray())
            dispatcher.scheduler.runCurrent()
            val next = vm.output.value
            assertEquals(listOf("banner line", "second", "third"), next.lines)
            assertEquals(first.revision + 1, next.revision)
            assertEquals(2, next.lines.lastIndex)
        } finally {
            vm.close()
            dispatcher.scheduler.runCurrent()
        }
    }

    @Test
    fun anExpiredTicketIsRefusedBeforeTheSocketIsDialled() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val sockets = FakeSocketFactory()
        // The repository issued this ticket long ago; the view model must not
        // put an already-expired bearer credential on a socket.
        val vm = ConsoleViewModel(
            ConsoleRepository(transport) { Instant.parse("2020-01-01T00:00:00Z") },
            live,
            sockets,
        )
        val target = guest(live)
        vm.sync(target, fresh = true)
        vm.open(target)
        dispatcher.scheduler.runCurrent()

        assertEquals(ConsolePhase.failed, vm.state.value.phase)
        assertTrue(vm.state.value.failure!!.contains("expired"))
        assertEquals(1, transport.consoleCalls)
        assertTrue(sockets.requests.isEmpty())
    }

    @Test
    fun typedInputIsFramedWithItsUtf8Length() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val sockets = FakeSocketFactory()
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, sockets)
        val target = guest(live)
        vm.sync(target, fresh = true)
        vm.open(target)
        dispatcher.scheduler.runCurrent()
        sockets.frames.send("OK".encodeToByteArray())
        dispatcher.scheduler.runCurrent()
        sockets.sent.clear()

        try {
            assertTrue(vm.sendText("ls\n"))
            dispatcher.scheduler.runCurrent()
            assertEquals("0:3:ls\n", sockets.sent.single().decodeToString())
        } finally {
            vm.close()
            dispatcher.scheduler.runCurrent()
        }
    }

    @Test
    fun aResizeIsSentOncePerSize() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val sockets = FakeSocketFactory()
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, sockets)
        val target = guest(live)
        vm.sync(target, fresh = true)
        vm.open(target)
        dispatcher.scheduler.runCurrent()
        sockets.frames.send("OK".encodeToByteArray())
        dispatcher.scheduler.runCurrent()
        sockets.sent.clear()

        try {
            vm.resize(80, 24)
            vm.resize(80, 24)
            vm.resize(0, 24)
            dispatcher.scheduler.runCurrent()
            assertEquals(listOf("1:80:24:"), sockets.sent.map { it.decodeToString() })
        } finally {
            vm.close()
            dispatcher.scheduler.runCurrent()
        }
    }

    @Test
    fun inputIsRefusedBeforeTheSessionIsConnected() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val sockets = FakeSocketFactory()
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, sockets)
        val target = guest(live)
        vm.sync(target, fresh = true)
        vm.open(target)
        dispatcher.scheduler.runCurrent()
        assertFalse(vm.sendText("rm -rf /"))
        assertNull(sockets.sent.firstOrNull { it.decodeToString() == "0:9:rm -rf /" })
    }

    @Test
    fun aRefusedFirstFrameBecomesUnavailable() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val sockets = FakeSocketFactory()
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, sockets)
        val target = guest(live)
        vm.sync(target, fresh = true)
        vm.open(target)
        dispatcher.scheduler.runCurrent()
        sockets.frames.send("NO".encodeToByteArray())
        dispatcher.scheduler.runCurrent()
        assertEquals(ConsolePhase.unavailable, vm.state.value.phase)
        assertTrue(vm.state.value.failure!!.contains("did not allow a console"))
    }

    @Test
    fun aCertificateFailureStopsTheAttemptWithItsOwnMessage() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val sockets = FakeSocketFactory().apply {
            failWith = ConnectionFailure(
                ConnectionProblem.certificateChanged,
                "The console endpoint could not be verified.",
            )
        }
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, sockets)
        val target = guest(live)
        vm.sync(target, fresh = true)
        vm.open(target)
        dispatcher.scheduler.runCurrent()
        assertEquals(ConsolePhase.failed, vm.state.value.phase)
        assertTrue(vm.state.value.failure!!.contains("could not be verified"))
    }

    @Test
    fun aServerCloseEndsTheSession() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val sockets = FakeSocketFactory()
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, sockets)
        val target = guest(live)
        vm.sync(target, fresh = true)
        vm.open(target)
        dispatcher.scheduler.runCurrent()
        sockets.frames.send("OK".encodeToByteArray())
        dispatcher.scheduler.runCurrent()
        sockets.frames.close()
        dispatcher.scheduler.runCurrent()
        assertEquals(ConsolePhase.ended, vm.state.value.phase)
        assertTrue(vm.state.value.message!!.contains("ended on the server"))
    }

    @Test
    fun aDroppedConnectionEndsWithAnInterruptionMessage() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val sockets = FakeSocketFactory()
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, sockets)
        val target = guest(live)
        vm.sync(target, fresh = true)
        vm.open(target)
        dispatcher.scheduler.runCurrent()
        sockets.frames.send("OK".encodeToByteArray())
        dispatcher.scheduler.runCurrent()
        sockets.frames.close(RuntimeException("synthetic drop"))
        dispatcher.scheduler.runCurrent()
        assertEquals(ConsolePhase.ended, vm.state.value.phase)
        assertTrue(vm.state.value.message!!.contains("interrupted"))
    }

    @Test
    fun aVmGraphicalConsoleOpensAnRfbSession() = runTest {
        val transport = FakeProxmoxTransport().apply {
            consolePayload = ticketPayload() + mapOf("password" to "synthetic-vnc")
        }
        val live = connected(transport)
        val sockets = FakeSocketFactory()
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, sockets)
        val target = guest(live, kind = GuestKind.vm)
        vm.sync(target, fresh = true)
        assertNull(vm.state.value.blockedReason)
        vm.open(target)
        dispatcher.scheduler.runCurrent()

        assertEquals(ConsoleMode.graphical, vm.state.value.mode)
        assertEquals(1, transport.consoleCalls)
        // An RFB session never gets the terminal's "user:ticket\n" login.
        assertTrue(sockets.sent.none { it.decodeToString().contains("@pam") })

        sockets.frames.send("RFB 003.008\n".encodeToByteArray())
        dispatcher.scheduler.runCurrent()
        assertEquals("RFB 003.008\n", sockets.sent.single().decodeToString())

        sockets.frames.send(byteArrayOf(1, 2))
        dispatcher.scheduler.runCurrent()
        sockets.frames.send(ByteArray(16) { (it * 17).toByte() })
        dispatcher.scheduler.runCurrent()
        assertEquals(16, sockets.sent.last().size)

        sockets.frames.send(byteArrayOf(0, 0, 0, 0))
        dispatcher.scheduler.runCurrent()
        sockets.frames.send(
            byteArrayOf(
                0, 4, 0, 2,
                32, 24, 0, 1, 0, 255.toByte(), 0, 255.toByte(), 0, 255.toByte(),
                0, 8, 16, 0, 0, 0,
                0, 0, 0, 4, 'f'.code.toByte(), 'i'.code.toByte(), 'x'.code.toByte(), 't'.code.toByte(),
            ),
        )
        dispatcher.scheduler.runCurrent()

        assertEquals(ConsolePhase.connected, vm.state.value.phase)
        assertEquals(4, vm.display.value?.width)
        assertEquals(2, vm.display.value?.height)

        sockets.sent.clear()
        vm.pointer(1, 1, 1)
        dispatcher.scheduler.runCurrent()
        assertEquals(5, sockets.sent.single()[0].toInt())

        vm.close()
        dispatcher.scheduler.runCurrent()
        assertNull(vm.display.value)
    }

    @Test
    fun closingEndsTheSessionAndReleasesTheSocket() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val sockets = FakeSocketFactory()
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, sockets)
        val target = guest(live)
        vm.sync(target, fresh = true)
        vm.open(target)
        dispatcher.scheduler.runCurrent()
        sockets.frames.send("OK".encodeToByteArray())
        dispatcher.scheduler.runCurrent()

        vm.close()
        dispatcher.scheduler.runCurrent()
        assertEquals(ConsolePhase.ended, vm.state.value.phase)
        assertTrue(vm.state.value.message!!.contains("You closed"))
        assertTrue(sockets.closes >= 1)
        assertFalse(vm.sendText("x"))
    }

    @Test
    fun aConnectionChangeEndsAnActiveConsole() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val sockets = FakeSocketFactory()
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, sockets)
        val target = guest(live)
        vm.sync(target, fresh = true)
        vm.open(target)
        dispatcher.scheduler.runCurrent()
        sockets.frames.send("OKready\n".encodeToByteArray())
        dispatcher.scheduler.runCurrent()
        assertEquals(ConsolePhase.connected, vm.state.value.phase)

        assertTrue(live.disconnect())
        dispatcher.scheduler.runCurrent()

        assertEquals(ConsolePhase.ended, vm.state.value.phase)
        assertTrue(vm.state.value.message!!.contains("connection changed"))
        assertTrue(sockets.closes >= 1)
        assertFalse(vm.sendText("x"))
    }

    @Test
    fun aReconnectUpdatesAnIdleConsoleReason() = runTest {
        val transport = FakeProxmoxTransport().apply { consolePayload = ticketPayload() }
        val live = connected(transport)
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, FakeSocketFactory())
        val target = guest(live)
        vm.sync(target, fresh = true)
        dispatcher.scheduler.runCurrent()
        assertNull(vm.state.value.blockedReason)

        live.disconnect()
        dispatcher.scheduler.runCurrent()
        assertTrue(vm.state.value.blockedReason!!.contains("Reconnect"))
    }
}
