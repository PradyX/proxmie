package com.prady.proxmie.presentation.screens.console

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.data.console.ConsoleRepository
import com.prady.proxmie.data.console.ConsoleSocket
import com.prady.proxmie.data.console.ConsoleSocketFactory
import com.prady.proxmie.data.console.ConsoleSocketRequest
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.data.console.SpiceSession
import com.prady.proxmie.data.console.SpiceSocket
import com.prady.proxmie.domain.console.SpiceCursorChannel
import com.prady.proxmie.domain.console.SpiceDisplay
import com.prady.proxmie.domain.console.SpiceLink
import com.prady.proxmie.domain.console.SpiceLinker
import com.prady.proxmie.domain.console.SpiceProtocol
import com.prady.proxmie.domain.console.SpiceTicket
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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

private class SpiceStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) { values[key] = value }
    override suspend fun delete(key: String) { values.remove(key) }
}

private class UnusedSockets : ConsoleSocketFactory {
    override suspend fun open(
        request: ConsoleSocketRequest,
        certificate: CertificateDetails,
    ): ConsoleSocket = throw UnsupportedOperationException()
}

private class FakeLinker : SpiceLinker {
    var next = SpiceLink(
        proxy = "pve.lab:3128",
        endpoint = "10.0.0.5:61000",
        subject = "CN=pve1, OU=PVE Cluster Node",
    )
    var failure: ConnectionFailure? = null
    var delayMillis = 0L
    var calls = 0
    val proxies = mutableListOf<String>()
    val tickets = mutableListOf<SpiceTicket>()

    override suspend fun establish(ticket: SpiceTicket, proxyHost: String): SpiceLink {
        calls++
        tickets += ticket
        proxies += proxyHost
        if (delayMillis > 0) delay(delayMillis)
        failure?.let { throw it }
        return next
    }
}

private fun spiceAnswer() = mapOf(
    "host" to "10.0.0.5",
    "tls-port" to 61000,
    "host-subject" to "CN=pve1",
    "password" to "synthetic-ticket",
    "proxy" to "pve1",
    "type" to "spice",
)

@OptIn(ExperimentalCoroutinesApi::class)
class ConsoleSpiceViewModelTest {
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
            SecureConnectionStore(SpiceStorage(), Json),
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

    private fun vmGuest(live: LiveConnectionController) = LiveGuest(
        connectionId = live.state.value.saved!!.id,
        id = 200,
        kind = GuestKind.vm,
        node = "pve1",
        name = "TrueNas",
        status = GuestStatus.running,
        template = false,
        metrics = ResourceMetrics(),
    )

    @Test
    fun aTicketCanBeLinkedThroughTheConnectionsProxy() = runTest {
        val transport = FakeProxmoxTransport()
        transport.spiceProxyPayload = spiceAnswer()
        val live = connected(transport)
        val linker = FakeLinker()
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, UnusedSockets(), linker)
        val guest = vmGuest(live)
        vm.sync(guest, fresh = true)

        vm.checkSpice()
        dispatcher.scheduler.runCurrent()
        assertEquals(SpicePhase.ready, vm.spice.value.phase)

        vm.linkSpice()
        dispatcher.scheduler.runCurrent()

        assertEquals(SpicePhase.linked, vm.spice.value.phase)
        assertEquals(listOf("pve.lab"), linker.proxies)
        assertEquals("CN=pve1", linker.tickets.single().hostSubject)
        assertEquals("pve.lab:3128", vm.spice.value.link?.proxy)
        assertEquals("CN=pve1, OU=PVE Cluster Node", vm.spice.value.link?.subject)
        assertNull(vm.spice.value.failure)
    }

    @Test
    fun anHttp500FromSpiceproxyReportsTheStatus() = runTest {
        val transport = FakeProxmoxTransport()
        val live = connected(transport)
        transport.failEverything = ConnectionFailure(
            ConnectionProblem.response,
            "synthetic refusal",
            httpStatus = 500,
        )
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, UnusedSockets(), FakeLinker())
        vm.sync(vmGuest(live), fresh = true)

        vm.checkSpice()
        dispatcher.scheduler.runCurrent()

        assertEquals(SpicePhase.failed, vm.spice.value.phase)
        val copy = vm.spice.value.failure.orEmpty()
        assertTrue(copy.contains("HTTP 500"))
        assertFalse(copy.contains("has no SPICE display"))
    }

    @Test
    fun aFailedLinkShowsItsReasonAndOffersANewCheck() = runTest {
        val transport = FakeProxmoxTransport()
        transport.spiceProxyPayload = spiceAnswer()
        val live = connected(transport)
        val linker = FakeLinker()
        linker.failure = ConnectionFailure(
            ConnectionProblem.certificateChanged,
            "The SPICE endpoint presented a certificate that does not match the subject.",
        )
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, UnusedSockets(), linker)
        vm.sync(vmGuest(live), fresh = true)

        vm.checkSpice()
        dispatcher.scheduler.runCurrent()
        vm.linkSpice()
        dispatcher.scheduler.runCurrent()

        assertEquals(SpicePhase.failed, vm.spice.value.phase)
        assertEquals(
            "The SPICE endpoint presented a certificate that does not match the subject.",
            vm.spice.value.failure,
        )
        assertNull(vm.spice.value.link)
        assertTrue(vm.spice.value.canCheck)
    }

    @Test
    fun aSpiceRequestThatNeverAnswersEndsInAFailure() = runTest {
        val transport = FakeProxmoxTransport()
        transport.spiceProxyDelayMillis = 60_000
        val live = connected(transport)
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, UnusedSockets(), FakeLinker())
        vm.sync(vmGuest(live), fresh = true)

        vm.checkSpice()
        dispatcher.scheduler.runCurrent()
        assertEquals(SpicePhase.checking, vm.spice.value.phase)

        dispatcher.scheduler.advanceTimeBy(16_000)
        dispatcher.scheduler.runCurrent()

        assertEquals(SpicePhase.failed, vm.spice.value.phase)
        assertTrue(vm.spice.value.failure.orEmpty().contains("in time"))
    }

    @Test
    fun aLinkThatNeverOpensEndsInAFailure() = runTest {
        val transport = FakeProxmoxTransport()
        transport.spiceProxyPayload = spiceAnswer()
        val live = connected(transport)
        val linker = FakeLinker()
        linker.delayMillis = 60_000
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, UnusedSockets(), linker)
        vm.sync(vmGuest(live), fresh = true)

        vm.checkSpice()
        dispatcher.scheduler.runCurrent()
        vm.linkSpice()
        dispatcher.scheduler.runCurrent()
        assertEquals(SpicePhase.linking, vm.spice.value.phase)

        dispatcher.scheduler.advanceTimeBy(16_000)
        dispatcher.scheduler.runCurrent()

        assertEquals(SpicePhase.failed, vm.spice.value.phase)
        assertTrue(vm.spice.value.failure.orEmpty().contains("did not open in time"))
    }

    @Test
    fun aLinkedTicketCanBeRefreshedFromTheServer() = runTest {
        val transport = FakeProxmoxTransport()
        transport.spiceProxyPayload = spiceAnswer()
        val live = connected(transport)
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, UnusedSockets(), FakeLinker())
        vm.sync(vmGuest(live), fresh = true)

        vm.checkSpice()
        dispatcher.scheduler.runCurrent()
        vm.linkSpice()
        dispatcher.scheduler.runCurrent()
        assertEquals(SpicePhase.linked, vm.spice.value.phase)
        assertTrue(vm.spice.value.canCheck)

        vm.checkSpice()
        dispatcher.scheduler.runCurrent()

        assertEquals(SpicePhase.ready, vm.spice.value.phase)
        assertEquals(2, transport.spiceProxyCalls)
    }

    @Test
    fun clearingDropsTheTicketSoNoLinkCanBeAttempted() = runTest {
        val transport = FakeProxmoxTransport()
        transport.spiceProxyPayload = spiceAnswer()
        val live = connected(transport)
        val linker = FakeLinker()
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, UnusedSockets(), linker)
        vm.sync(vmGuest(live), fresh = true)

        vm.checkSpice()
        dispatcher.scheduler.runCurrent()
        vm.clearSpice()
        vm.linkSpice()
        dispatcher.scheduler.runCurrent()

        assertEquals(SpicePhase.idle, vm.spice.value.phase)
        assertEquals(0, linker.calls)
    }

    @Test
    fun openingSpiceStreamsTheFirstPictureIntoTheConsole() = runTest {
        val transport = FakeProxmoxTransport()
        transport.spiceProxyPayload = spiceAnswer()
        val live = connected(transport)
        val opener = FakeOpener { scope -> pictureSession(scope) }
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, UnusedSockets(), FakeLinker(), opener)
        vm.sync(vmGuest(live), fresh = true)

        vm.openSpice()
        dispatcher.scheduler.runCurrent()

        assertEquals(SpicePhase.streaming, vm.spice.value.phase, vm.spice.value.failure)
        assertEquals(1, opener.opens)
        assertEquals(42, vm.spice.value.sessionId)
        assertTrue(vm.spice.value.mouseAbsolute)
        assertEquals(ConsolePhase.connected, vm.state.value.phase)
        assertNotNull(vm.display.value)
        assertNull(vm.spice.value.failure)
    }

    @Test
    fun inputGoesToTheSpiceChannelsWhileItsPictureIsShowing() = runTest {
        val transport = FakeProxmoxTransport()
        transport.spiceProxyPayload = spiceAnswer()
        val live = connected(transport)
        val socket = PictureSocket()
        val opener = FakeOpener { scope -> pictureSession(scope, socket) }
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, UnusedSockets(), FakeLinker(), opener)
        vm.sync(vmGuest(live), fresh = true)

        vm.openSpice()
        dispatcher.scheduler.runCurrent()
        assertEquals(SpicePhase.streaming, vm.spice.value.phase, vm.spice.value.failure)
        socket.written.clear()

        vm.pointer(120, 240, 1)
        vm.tapKey(0xFF0D)
        assertTrue(vm.typeText("ab"))
        // The channel writer flushes on the session's scope, so the frames land
        // over a few dispatches; drain until they are all there.
        var types = socket.written.map(::frameType)
        var drained = 0
        while (drained < 20 && types.size < 7) {
            dispatcher.scheduler.runCurrent()
            types = socket.written.map(::frameType)
            drained++
        }
        val position = socket.written.firstOrNull {
            frameType(it) == SpiceProtocol.msgcInputsMousePosition
        }
        assertNotNull(position, types.toString())
        // The pointer is the guest pixel the surface reported, not a delta: the
        // inputs channel takes absolute positions while the VM is absolute.
        assertEquals(120, bodyInt(position, 18))
        assertEquals(240, bodyInt(position, 22))
        // Enter is one make and one break, then each typed character is its own
        // make and break, all as set-1 scancodes.
        assertTrue(
            types.count { it == SpiceProtocol.msgcInputsKeyScancode } >= 6,
            types.toString(),
        )
    }

    @Test
    fun closingSpiceDropsItsPictureInsteadOfLeavingItOnScreen() = runTest {
        val transport = FakeProxmoxTransport()
        transport.spiceProxyPayload = spiceAnswer()
        val live = connected(transport)
        val opener = FakeOpener { scope -> pictureSession(scope) }
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, UnusedSockets(), FakeLinker(), opener)
        vm.sync(vmGuest(live), fresh = true)

        vm.openSpice()
        dispatcher.scheduler.runCurrent()
        assertNotNull(vm.display.value)

        vm.closeSpice()
        dispatcher.scheduler.runCurrent()

        assertEquals(SpicePhase.ended, vm.spice.value.phase)
        assertNull(vm.display.value)
        assertNull(vm.spice.value.cursor)
        // The VNC console is offered again, with the session over.
        assertEquals(ConsolePhase.ended, vm.state.value.phase)
        assertTrue(vm.state.value.canOpen)
    }

    @Test
    fun anOpenThatFailsLeavesTheVncConsoleOffered() = runTest {
        val transport = FakeProxmoxTransport()
        transport.spiceProxyPayload = spiceAnswer()
        val live = connected(transport)
        val opener = FakeOpener { pictureSession(it) }.apply {
            failure = ConnectionFailure(
                ConnectionProblem.authentication,
                "The SPICE ticket was not accepted by the guest. The VNC console still works.",
            )
        }
        val vm = ConsoleViewModel(ConsoleRepository(transport), live, UnusedSockets(), FakeLinker(), opener)
        vm.sync(vmGuest(live), fresh = true)

        vm.openSpice()
        dispatcher.scheduler.runCurrent()

        assertEquals(SpicePhase.failed, vm.spice.value.phase)
        assertTrue(vm.spice.value.failure.orEmpty().contains("VNC"))
        assertEquals(ConsolePhase.failed, vm.state.value.phase)
        assertTrue(vm.spice.value.canCheck)
        assertNull(vm.display.value)
    }
}

/** The frame type a channel wrote, read from its 18-byte data header. */
private fun frameType(bytes: ByteArray): Int =
    (bytes[8].toInt() and 0xff) or ((bytes[9].toInt() and 0xff) shl 8)

/** A little-endian word from a frame body, which starts after that header. */
private fun bodyInt(bytes: ByteArray, at: Int): Int =
    (bytes[at].toInt() and 0xff) or
        ((bytes[at + 1].toInt() and 0xff) shl 8) or
        ((bytes[at + 2].toInt() and 0xff) shl 16) or
        ((bytes[at + 3].toInt() and 0xff) shl 24)

private class PictureSocket : SpiceSocket {
    /** Everything the client sent, so input routing can be checked. */
    val written = mutableListOf<ByteArray>()

    override suspend fun read(max: Int): ByteArray = ByteArray(0)
    override suspend fun write(bytes: ByteArray) {
        written += bytes
    }
    override suspend fun startTls(
        serverName: String?,
    ): com.prady.proxmie.data.console.SpiceCertificate =
        throw UnsupportedOperationException()

    override suspend fun readTimeout(millis: Int) = Unit
    override suspend fun close() = Unit
}

/** A session whose display already holds one decoded frame. */
private fun pictureSession(
    scope: kotlinx.coroutines.CoroutineScope,
    socket: PictureSocket = PictureSocket(),
): SpiceSession {
    val writer = com.prady.proxmie.data.console.SpiceChannelWriter(socket, scope)
    val display = SpiceDisplay()
    val notes = mutableListOf<String>()
    display.write(
        SpiceProtocol.msgDisplayMode,
        byteArrayOf(0x80.toByte(), 0x02, 0, 0) +
            byteArrayOf(0xE0.toByte(), 0x01, 0, 0) +
            byteArrayOf(32, 0, 0, 0),
        notes::add,
    )
    return SpiceSession(
        display = display,
        cursorChannel = SpiceCursorChannel(),
        main = writer,
        inputs = writer,
        sockets = listOf(socket),
        jobs = emptyList(),
        absolutePointer = true,
        scope = scope,
    )
}

private class FakeOpener(
    private val build: (kotlinx.coroutines.CoroutineScope) -> SpiceSession,
) : com.prady.proxmie.data.console.SpiceSessionOpener {
    var failure: ConnectionFailure? = null
    var opens = 0

    override suspend fun open(
        ticket: SpiceTicket,
        proxyHost: String,
        scope: kotlinx.coroutines.CoroutineScope,
        callbacks: com.prady.proxmie.data.console.SpiceCallbacks,
    ): SpiceSession {
        opens++
        failure?.let { throw it }
        val session = build(scope)
        callbacks.connected(
            com.prady.proxmie.data.console.SpiceConnectionInfo(
                sessionId = 42,
                mouseAbsolute = true,
                channels = listOf(1, 2, 3),
            ),
        )
        callbacks.display()
        return session
    }
}
