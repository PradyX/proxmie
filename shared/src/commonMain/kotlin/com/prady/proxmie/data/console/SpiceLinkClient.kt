package com.prady.proxmie.data.console

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.console.SPICE_CONNECT_HEAD_LIMIT
import com.prady.proxmie.domain.console.SPICE_PROXY_PORT
import com.prady.proxmie.domain.console.SpiceConnectAnswer
import com.prady.proxmie.domain.console.SpiceLink
import com.prady.proxmie.domain.console.SpiceLinker
import com.prady.proxmie.domain.console.SpiceTicket
import com.prady.proxmie.domain.console.parseSpiceConnectAnswer
import com.prady.proxmie.domain.console.spiceConnectRequest
import com.prady.proxmie.domain.console.spiceDialHost
import com.prady.proxmie.domain.console.spiceEndpointInvalid
import com.prady.proxmie.domain.console.spiceNeedsVm
import com.prady.proxmie.domain.console.spiceNoSubject
import com.prady.proxmie.domain.console.spicePlainRefused
import com.prady.proxmie.domain.console.spiceProxyInterrupted
import com.prady.proxmie.domain.console.spiceProxyMalformed
import com.prady.proxmie.domain.console.spiceProxyRefused
import com.prady.proxmie.domain.console.spiceSubjectMismatch
import com.prady.proxmie.domain.console.spiceSubjectMatches
import com.prady.proxmie.domain.console.spiceTicketExpired
import com.prady.proxmie.domain.console.spiceUnreachable
import com.prady.proxmie.domain.connections.ConnectionFailure
import kotlinx.coroutines.CancellationException
import kotlin.time.Instant

/** The leaf a TLS handshake presented, as the platform read it. */
data class SpiceCertificate(
    val subject: String,
    val fingerprint: String,
)

/**
 * A byte pipe to one endpoint. TLS is started on the same socket, and the
 * platform reports the presented leaf without judging it: the shared client
 * owns the subject comparison so every platform applies the same rule.
 */
interface SpiceSocket {
    /** Up to [max] bytes; an empty array means the peer closed the connection. */
    suspend fun read(max: Int): ByteArray

    suspend fun write(bytes: ByteArray)

    /** Upgrades this socket to TLS; [serverName] is the SNI name when one applies. */
    suspend fun startTls(serverName: String?): SpiceCertificate

    suspend fun close()
}

/** Opens the raw TCP connection a CONNECT tunnel runs on. */
fun interface SpiceLinkEngine {
    suspend fun connect(host: String, port: Int, timeoutMillis: Long): SpiceSocket
}

/** The platform's raw socket engine; iOS has no implementation yet. */
expect fun spiceLinkEngine(): SpiceLinkEngine

private const val LINK_TIMEOUT_MILLIS = 15_000L
private const val HEAD_CHUNK = 512

/**
 * Opens one SPICE link and closes it again, because phase 2 has no channels to
 * carry. The order is fixed by Proxmox: a fresh ticket, an HTTP CONNECT to the
 * node's spiceproxy, TLS on the tunnel, then the certificate must satisfy the
 * `host-subject` the server named. Nothing else is written.
 */
class SpiceLinkClient(
    private val engine: SpiceLinkEngine,
    private val now: () -> Instant = ::nowInstant,
) : SpiceLinker {

    override suspend fun establish(ticket: SpiceTicket, proxyHost: String): SpiceLink {
        if (ticket.target.kind != GuestKind.vm) throw spiceNeedsVm
        if (!ticket.tls) throw spicePlainRefused
        if (!ticket.usableAt(now())) throw spiceTicketExpired
        // The ticket's host is a routing token, never a dial target: the proxy
        // resolves it, so it only has to stay one safe CONNECT word.
        val request = spiceConnectRequest(ticket.host, ticket.port) ?: throw spiceEndpointInvalid
        val expected = ticket.hostSubject ?: throw spiceNoSubject
        val proxy = spiceDialHost(proxyHost) ?: throw spiceUnreachable("this connection's server")
        val proxyAddress = "$proxy:$SPICE_PROXY_PORT"
        val socket = try {
            engine.connect(proxy, SPICE_PROXY_PORT, LINK_TIMEOUT_MILLIS)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ConnectionFailure) {
            throw failure
        } catch (_: Exception) {
            throw spiceUnreachable(proxyAddress)
        }
        try {
            try {
                socket.write(request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                throw spiceProxyInterrupted
            }
            val answer = parseSpiceConnectAnswer(readHead(socket))
            when (answer) {
                SpiceConnectAnswer.Established -> Unit
                is SpiceConnectAnswer.Refused -> throw spiceProxyRefused(answer.status)
                SpiceConnectAnswer.Malformed -> throw spiceProxyMalformed
            }
            val certificate = try {
                // The certificate belongs to the node that ends the tunnel, not
                // to the routing token the proxy consumed.
                socket.startTls(proxy)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ConnectionFailure) {
                throw failure
            } catch (_: Exception) {
                throw spiceProxyInterrupted
            }
            if (!spiceSubjectMatches(expected, certificate.subject)) throw spiceSubjectMismatch
            return SpiceLink(
                proxy = proxyAddress,
                endpoint = ticket.endpoint,
                subject = certificate.subject,
            )
        } finally {
            runCatching { socket.close() }
        }
    }

    /** Reads up to the end of the response head, bounded so a chatty peer cannot fill memory. */
    private suspend fun readHead(socket: SpiceSocket): ByteArray {
        var head = ByteArray(0)
        while (true) {
            if (headEnds(head)) return head
            val chunk = try {
                socket.read(HEAD_CHUNK)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                throw spiceProxyInterrupted
            }
            if (chunk.isEmpty()) return head
            head += chunk
            if (head.size > SPICE_CONNECT_HEAD_LIMIT) throw spiceProxyMalformed
        }
    }

    private fun headEnds(head: ByteArray): Boolean {
        if (head.size < 4) return false
        val tail = head.copyOfRange(head.size - 4, head.size)
        return tail.contentEquals(HEAD_END)
    }

    private companion object {
        val HEAD_END = "\r\n\r\n".encodeToByteArray()
    }
}
