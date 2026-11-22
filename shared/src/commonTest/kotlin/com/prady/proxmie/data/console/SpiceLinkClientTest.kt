package com.prady.proxmie.data.console

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.console.SpiceTicket
import com.prady.proxmie.domain.console.parseSpiceTicket
import com.prady.proxmie.domain.console.spiceNeedsVm
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.GuestTarget
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val VM = GuestTarget("conn-1", "pve1", GuestKind.vm, 200)
private val ISSUED = Instant.parse("2026-11-19T10:00:00Z")
private const val PASSWORD = "synthetic-ticket"

private fun ticket(
    host: String = "10.0.0.5",
    tls: Boolean = true,
    subject: String? = "CN=pve1",
): SpiceTicket {
    val fields = mutableMapOf<String, Any?>(
        "host" to host,
        "password" to PASSWORD,
    )
    if (tls) fields["tls-port"] = 61000 else fields["port"] = 60000
    if (subject != null) fields["host-subject"] = subject
    return parseSpiceTicket(fields, VM, ISSUED)
}

/**
 * A fake engine: it records the CONNECT bytes and answers with a scripted head
 * before pretending the tunnel became TLS. This cluster has no SPICE-capable
 * VM, so every branch of the link is proved here rather than against a server.
 */
private class FakeLinkEngine : SpiceLinkEngine {
    var answer: ByteArray = "HTTP/1.1 200 Connection established\r\n\r\n".encodeToByteArray()
    var connectFailure: ConnectionFailure? = null
    var readFailure: Exception? = null
    var tlsFailure: ConnectionFailure? = null
    var certificate: SpiceCertificate? =
        SpiceCertificate(subject = "CN=pve1, OU=PVE Cluster Node", fingerprint = "ab".repeat(32))

    val writes = mutableListOf<ByteArray>()
    val tlsNames = mutableListOf<String?>()
    var opens = 0
    var closes = 0
    var host: String? = null
    var port = 0
    var timeout = 0L

    override suspend fun connect(host: String, port: Int, timeoutMillis: Long): SpiceSocket {
        opens++
        this.host = host
        this.port = port
        timeout = timeoutMillis
        connectFailure?.let { throw it }
        var offset = 0
        return object : SpiceSocket {
            override suspend fun read(max: Int): ByteArray {
                readFailure?.let { throw it }
                if (offset >= answer.size) return ByteArray(0)
                val size = minOf(max, answer.size - offset)
                val chunk = answer.copyOfRange(offset, offset + size)
                offset += size
                return chunk
            }

            override suspend fun write(bytes: ByteArray) {
                writes += bytes
            }

            override suspend fun startTls(serverName: String?): SpiceCertificate {
                tlsNames += serverName
                tlsFailure?.let { throw it }
                return certificate ?: throw ConnectionFailure(
                    ConnectionProblem.certificateChanged,
                    "synthetic missing leaf",
                )
            }

            override suspend fun readTimeout(millis: Int) = Unit

            override suspend fun close() {
                closes++
            }
        }
    }
}

class SpiceLinkClientTest {

    @Test
    fun theTunnelNamesTheTicketEndpointAndVerifiesItsSubject() = runTest {
        val engine = FakeLinkEngine()

        val link = SpiceLinkClient(engine) { ISSUED }.establish(ticket(), "pve.lab")

        assertEquals("pve.lab", engine.host)
        assertEquals(3128, engine.port)
        assertEquals(
            "CONNECT 10.0.0.5:61000 HTTP/1.0\r\nHost: 10.0.0.5:61000\r\n\r\n",
            engine.writes.single().decodeToString(),
        )
        assertEquals(listOf<String?>("pve.lab"), engine.tlsNames)
        assertEquals("10.0.0.5:61000", link.endpoint)
        assertEquals("pve.lab:3128", link.proxy)
        assertEquals("CN=pve1, OU=PVE Cluster Node", link.subject)
        assertEquals(1, engine.closes)
    }

    @Test
    fun aRoutingTokenIsForwardedToTheProxyWhileTlsNamesTheNode() = runTest {
        val engine = FakeLinkEngine()
        val token = "pvespiceproxy:668616dd:0:pve-mini::3ff537ec3fe802487ce459062f111422f4b79219"

        val link = SpiceLinkClient(engine) { ISSUED }.establish(ticket(host = token), "pve.lab")

        assertEquals("pve.lab", engine.host)
        assertEquals(
            "CONNECT $token:61000 HTTP/1.0\r\nHost: $token:61000\r\n\r\n",
            engine.writes.single().decodeToString(),
        )
        // SNI names the node that holds the certificate, never the token.
        assertEquals(listOf<String?>("pve.lab"), engine.tlsNames)
        assertEquals("$token:61000", link.endpoint)
    }

    @Test
    fun aProxyRefusalKeepsItsStatusAndNeverStartsTls() = runTest {
        val engine = FakeLinkEngine()
        engine.answer = "HTTP/1.1 403 Forbidden\r\n\r\n".encodeToByteArray()

        val failure = assertFailsWith<ConnectionFailure> {
            SpiceLinkClient(engine) { ISSUED }.establish(ticket(), "pve.lab")
        }

        assertTrue(failure.message.orEmpty().contains("HTTP 403"))
        assertTrue(engine.tlsNames.isEmpty())
        assertEquals(1, engine.closes)
        assertFalse(failure.message.orEmpty().contains(PASSWORD))
    }

    @Test
    fun aCertificateForAnotherSubjectIsRefused() = runTest {
        val engine = FakeLinkEngine()
        engine.certificate = SpiceCertificate("CN=somewhere-else", "cd".repeat(32))

        val failure = assertFailsWith<ConnectionFailure> {
            SpiceLinkClient(engine) { ISSUED }.establish(ticket(), "pve.lab")
        }

        assertEquals(ConnectionProblem.certificateChanged, failure.problem)
        assertEquals(1, engine.closes)
        assertTrue(engine.tlsNames.isNotEmpty())
    }

    @Test
    fun aTicketWithoutTlsNeverDials() = runTest {
        val engine = FakeLinkEngine()

        val failure = assertFailsWith<ConnectionFailure> {
            SpiceLinkClient(engine) { ISSUED }.establish(ticket(tls = false), "pve.lab")
        }

        assertEquals(ConnectionProblem.unsupported, failure.problem)
        assertEquals(0, engine.opens)
    }

    @Test
    fun anExpiredTicketNeverDials() = runTest {
        val engine = FakeLinkEngine()

        val failure = assertFailsWith<ConnectionFailure> {
            SpiceLinkClient(engine) { ISSUED + 3.minutes }.establish(ticket(), "pve.lab")
        }

        assertEquals(ConnectionProblem.response, failure.problem)
        assertEquals(0, engine.opens)
    }

    @Test
    fun aTicketWithoutASubjectNeverStartsTls() = runTest {
        val engine = FakeLinkEngine()

        val failure = assertFailsWith<ConnectionFailure> {
            SpiceLinkClient(engine) { ISSUED }.establish(ticket(subject = null), "pve.lab")
        }

        assertEquals(ConnectionProblem.certificateChanged, failure.problem)
        assertEquals(0, engine.opens)
    }

    @Test
    fun anAnswerThatIsNotATunnelResponseIsRefused() = runTest {
        val engine = FakeLinkEngine()
        engine.answer = "SSH-2.0-OpenSSH_9.6\r\n".encodeToByteArray()

        val failure = assertFailsWith<ConnectionFailure> {
            SpiceLinkClient(engine) { ISSUED }.establish(ticket(), "pve.lab")
        }

        assertEquals(ConnectionProblem.response, failure.problem)
        assertTrue(engine.tlsNames.isEmpty())
        assertEquals(1, engine.closes)
    }

    @Test
    fun anEndlessHeadStopsAtTheLimit() = runTest {
        val engine = FakeLinkEngine()
        engine.answer = ByteArray(8192) { 'A'.code.toByte() }

        val failure = assertFailsWith<ConnectionFailure> {
            SpiceLinkClient(engine) { ISSUED }.establish(ticket(), "pve.lab")
        }

        assertEquals(ConnectionProblem.response, failure.problem)
        assertEquals(1, engine.closes)
    }

    @Test
    fun anInterruptedReadIsReportedAsUnreachable() = runTest {
        val engine = FakeLinkEngine()
        engine.readFailure = RuntimeException("synthetic read failure")

        val failure = assertFailsWith<ConnectionFailure> {
            SpiceLinkClient(engine) { ISSUED }.establish(ticket(), "pve.lab")
        }

        assertEquals(ConnectionProblem.unreachable, failure.problem)
        assertEquals(1, engine.closes)
    }

    @Test
    fun aFailedConnectKeepsItsClassification() = runTest {
        val engine = FakeLinkEngine()
        engine.connectFailure = ConnectionFailure(
            ConnectionProblem.unreachable,
            "synthetic proxy unreachable",
        )

        val failure = assertFailsWith<ConnectionFailure> {
            SpiceLinkClient(engine) { ISSUED }.establish(ticket(), "pve.lab")
        }

        assertTrue(failure.message.orEmpty().contains("synthetic proxy unreachable"))
        assertEquals(0, engine.closes)
    }

    @Test
    fun aTlsFailureIsReportedAsACertificateProblem() = runTest {
        val engine = FakeLinkEngine()
        engine.tlsFailure = ConnectionFailure(
            ConnectionProblem.certificateChanged,
            "synthetic handshake failure",
        )

        val failure = assertFailsWith<ConnectionFailure> {
            SpiceLinkClient(engine) { ISSUED }.establish(ticket(), "pve.lab")
        }

        assertEquals(ConnectionProblem.certificateChanged, failure.problem)
        assertEquals(1, engine.closes)
    }

    @Test
    fun aContainerTicketIsRefusedBeforeAnyDial() = runTest {
        val engine = FakeLinkEngine()
        val container = GuestTarget("conn-1", "pve1", GuestKind.container, 100)
        val containerTicket = SpiceTicket(
            target = container,
            host = "10.0.0.5",
            port = 61000,
            tls = true,
            hostSubject = "CN=pve1",
            password = PASSWORD,
            issuedAt = ISSUED,
        )

        val failure = assertFailsWith<ConnectionFailure> {
            SpiceLinkClient(engine) { ISSUED }.establish(containerTicket, "pve.lab")
        }

        assertEquals(spiceNeedsVm.problem, failure.problem)
        assertEquals(0, engine.opens)
    }
}
