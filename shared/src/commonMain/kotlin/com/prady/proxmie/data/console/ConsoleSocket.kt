package com.prady.proxmie.data.console

import com.prady.proxmie.core.network.TlsCertificateMissing
import com.prady.proxmie.core.network.TlsHandshakeFailure
import com.prady.proxmie.core.network.TlsUnreachable
import com.prady.proxmie.core.network.proxmoxEngine
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.request.header
import io.ktor.client.request.url
import io.ktor.http.Url
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** One console WebSocket upgrade: the URL plus the headers it carries. */
data class ConsoleSocketRequest(
    val url: String,
    val headers: Map<String, String>,
)

/**
 * A bounded byte bridge. It exposes only what the terminal needs: incoming
 * frames and a one-way send. The ticket stays in the URL and is never surfaced.
 */
interface ConsoleSocket {
    /** Binary console bytes; completes when the server closes the socket. */
    val incoming: Flow<ByteArray>

    suspend fun send(bytes: ByteArray)

    suspend fun close()
}

fun interface ConsoleSocketFactory {
    suspend fun open(
        request: ConsoleSocketRequest,
        certificate: CertificateDetails,
    ): ConsoleSocket
}

/** A socket failure that already carries the user-facing classification. */
class ConsoleSocketFailure(val failure: ConnectionFailure) : Exception(failure.message)

/**
 * The Ktor WebSocket client, dialled through the same pinned engine every other
 * Proxmox request uses. Android/JVM verify the exact reviewed leaf and refuse
 * redirects; Darwin keeps its documented system-trust gap.
 */
class KtorConsoleSocketFactory(
    private val engine: (host: String, port: Int, fingerprint: String) -> HttpClientEngineFactory<*> =
        ::proxmoxEngine,
) : ConsoleSocketFactory {
    override suspend fun open(
        request: ConsoleSocketRequest,
        certificate: CertificateDetails,
    ): ConsoleSocket {
        val url = try {
            Url(request.url)
        } catch (_: Exception) {
            throw ConsoleSocketFailure(invalidSocketAddress)
        }
        if (url.protocol.name != "wss" || url.user != null || url.fragment.isNotEmpty()) {
            throw ConsoleSocketFailure(invalidSocketAddress)
        }
        val client = HttpClient(engine(url.host, url.port, certificate.fingerprint)) {
            install(WebSockets)
            // A console must never follow a redirect: the ticket and the
            // authentication headers stay on the one reviewed endpoint.
            followRedirects = false
            expectSuccess = false
        }
        return try {
            val session = client.webSocketSession {
                url(request.url)
                request.headers.forEach { (name, value) -> header(name, value) }
            }
            KtorConsoleSocket(client, session)
        } catch (e: CancellationException) {
            client.close()
            throw e
        } catch (e: Throwable) {
            client.close()
            throw ConsoleSocketFailure(consoleOpenFailure(e))
        }
    }
}

private val invalidSocketAddress = ConnectionFailure(
    ConnectionProblem.address,
    "Console sessions require a secure WebSocket to this connection's own server.",
)

/**
 * Maps a WebSocket open failure onto the same problems the HTTP path uses:
 * a TLS problem is a certificate problem, a timeout or a refused connection is
 * unreachable, and anything else is the server refusing this session.
 */
internal fun consoleOpenFailure(error: Throwable): ConnectionFailure = when (error) {
    is ConsoleSocketFailure -> error.failure
    is TlsUnreachable -> ConnectionFailure(
        ConnectionProblem.unreachable,
        "The console could not be reached. Check your network and server, then retry.",
    )
    is TlsHandshakeFailure, is TlsCertificateMissing -> ConnectionFailure(
        ConnectionProblem.certificateChanged,
        "The console endpoint could not be verified against this connection's certificate. " +
            "No console session was opened.",
    )
    is HttpRequestTimeoutException, is ConnectTimeoutException, is SocketTimeoutException ->
        ConnectionFailure(
            ConnectionProblem.unreachable,
            "The console did not answer in time. Check the server and try again.",
        )
    else -> ConnectionFailure(
        ConnectionProblem.response,
        "The server refused this console session. Reopen the console; nothing was kept " +
            "from this attempt.",
    )
}

private class KtorConsoleSocket(
    private val client: HttpClient,
    private val session: DefaultClientWebSocketSession,
) : ConsoleSocket {

    override val incoming: Flow<ByteArray> = flow {
        try {
            for (frame in session.incoming) {
                when (frame) {
                    is Frame.Binary -> emit(frame.readBytes())
                    is Frame.Text -> emit(frame.readText().encodeToByteArray())
                    else -> Unit
                }
            }
        } finally {
            // Cancelling the collector must release the socket and its engine.
            runCatching { session.coroutineContext.cancel() }
            client.close()
        }
    }

    override suspend fun send(bytes: ByteArray) {
        session.send(Frame.Binary(fin = true, data = bytes))
    }

    override suspend fun close() {
        runCatching { session.close() }
        client.close()
    }
}
