package com.prady.proxmie.data.console

import com.prady.proxmie.core.crypto.sha256Hex
import com.prady.proxmie.domain.console.spiceTlsFailed
import com.prady.proxmie.domain.console.spiceUnreachable
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The JVM/Android engine. A raw socket is dialled for the CONNECT tunnel and
 * then layered with TLS; the leaf is reported but not judged here, because
 * SPICE's trust anchor is the ticket's `host-subject` and the shared client
 * applies that rule identically on every platform.
 */
actual fun spiceLinkEngine(): SpiceLinkEngine = object : SpiceLinkEngine {
    override suspend fun connect(
        host: String,
        port: Int,
        timeoutMillis: Long,
    ): SpiceSocket = withContext(Dispatchers.IO) {
        val socket = Socket()
        try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), timeoutMillis.toInt())
            socket.soTimeout = timeoutMillis.toInt()
            JvmSpiceSocket(socket, timeoutMillis.toInt())
        } catch (cancelled: CancellationException) {
            runCatching { socket.close() }
            throw cancelled
        } catch (_: Exception) {
            runCatching { socket.close() }
            throw spiceUnreachable("$host:$port")
        }
    }
}

private class JvmSpiceSocket(
    private val socket: Socket,
    private val timeoutMillis: Int,
) : SpiceSocket {

    // Once TLS is started, every byte must go through the layered socket: the
    // plain socket underneath carries ciphertext only.
    private var tls: SSLSocket? = null

    private fun stream(): Socket = tls ?: socket

    override suspend fun read(max: Int): ByteArray = withContext(Dispatchers.IO) {
        if (max <= 0) return@withContext ByteArray(0)
        val buffer = ByteArray(max)
        val count = stream().getInputStream().read(buffer)
        if (count <= 0) ByteArray(0) else buffer.copyOf(count)
    }

    override suspend fun write(bytes: ByteArray): Unit = withContext(Dispatchers.IO) {
        stream().getOutputStream().write(bytes)
        stream().getOutputStream().flush()
    }

    override suspend fun readTimeout(millis: Int): Unit = withContext(Dispatchers.IO) {
        runCatching { stream().soTimeout = millis }
    }

    override suspend fun startTls(serverName: String?): SpiceCertificate =
        withContext(Dispatchers.IO) {
            val context = SSLContext.getInstance("TLS").apply {
                // The chain is not anchored here: the ticket's host-subject is the
                // anchor SPICE defines, and it is checked before any application
                // byte is written.
                init(null, arrayOf(subjectReadingTrustManager()), SecureRandom())
            }
            val ssl = try {
                val name = serverName ?: socket.inetAddress.hostAddress
                context.socketFactory.createSocket(socket, name, socket.port, true) as SSLSocket
            } catch (_: Exception) {
                throw spiceTlsFailed
            }
            try {
                ssl.soTimeout = timeoutMillis
                serverName?.let { applySpiceServerName(ssl, it) }
                ssl.startHandshake()
                val leaf = ssl.session.peerCertificates.firstOrNull() as? X509Certificate
                    ?: throw spiceTlsFailed
                tls = ssl
                SpiceCertificate(
                    subject = leaf.subjectX500Principal.name,
                    fingerprint = sha256Hex(leaf.encoded),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: com.prady.proxmie.domain.connections.ConnectionFailure) {
                throw failure
            } catch (_: Exception) {
                throw spiceTlsFailed
            }
        }

    override suspend fun close() {
        val layered = tls
        tls = null
        if (layered != null) runCatching { layered.close() }
        runCatching { socket.close() }
    }
}

/**
 * Accepts any presented leaf so the shared code can compare its subject, but
 * refuses one whose validity dates have passed.
 */
private fun subjectReadingTrustManager(): X509TrustManager = object : X509TrustManager {
    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
        throw CertificateException("client auth not supported")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val leaf = chain.firstOrNull() ?: throw CertificateException("empty chain")
        leaf.checkValidity()
    }
}

private fun applySpiceServerName(socket: SSLSocket, host: String) {
    // SNI is defined for DNS names only; IP literals must not send it.
    val ipv4 = Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(host)
    if (ipv4 || ':' in host) return
    socket.sslParameters = socket.sslParameters.apply {
        serverNames = listOf(SNIHostName(host))
    }
}
