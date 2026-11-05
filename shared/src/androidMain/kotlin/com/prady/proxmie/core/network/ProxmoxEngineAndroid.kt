package com.prady.proxmie.core.network

import com.prady.proxmie.core.crypto.sha256Hex
import com.prady.proxmie.domain.connections.ConnectionFailure
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.okhttp.OkHttpConfig
import io.ktor.client.engine.okhttp.OkHttpEngine
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

actual fun proxmoxEngine(host: String, port: Int, fingerprint: String): HttpClientEngineFactory<*> =
    object : HttpClientEngineFactory<OkHttpConfig> {
        override fun create(block: OkHttpConfig.() -> Unit): HttpClientEngine {
            val config = OkHttpConfig().apply {
                config {
                    val trustManager = pinningTrustManager(fingerprint)
                    val sslContext = SSLContext.getInstance("TLS").apply {
                        init(null, arrayOf(trustManager), SecureRandom())
                    }
                    sslSocketFactory(sslContext.socketFactory, trustManager)
                    hostnameVerifier { hostname, _ -> hostname.equals(host, ignoreCase = true) }
                }
                block()
            }
            return OkHttpEngine(config)
        }
    }

actual suspend fun fetchLeafCertificate(
    host: String,
    port: Int,
    timeoutMillis: Long,
    expectedFingerprint: String?,
): TlsLeaf = withContext(Dispatchers.IO) {
    ensureActive()
    val systemTrustManager = defaultTrustManager()
    var presented: X509Certificate? = null
    val trustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
            throw CertificateException("client auth not supported")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            presented = chain.firstOrNull()
            if (expectedFingerprint != null) {
                val leaf = presented ?: throw CertificateException("empty chain")
                if (!sha256Hex(leaf.encoded).equals(expectedFingerprint, ignoreCase = true)) {
                    throw CertificateException("pinned fingerprint mismatch")
                }
                leaf.checkValidity()
            } else {
                systemTrustManager.checkServerTrusted(chain, authType)
            }
        }
    }
    val sslContext = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(trustManager), SecureRandom())
    }
    val socket = sslContext.socketFactory.createSocket() as SSLSocket
    try {
        try {
            socket.connect(InetSocketAddress(host, port), timeoutMillis.toInt())
        } catch (e: SocketTimeoutException) {
            throw TlsUnreachable("This address did not respond in time. Check your network and server.")
        } catch (e: UnknownHostException) {
            throw TlsUnreachable("I can't reach this address. Check your network, server and port, then retry.")
        } catch (e: ConnectException) {
            throw TlsUnreachable("I can't reach this address. Check your network, server and port, then retry.")
        } catch (e: NoRouteToHostException) {
            throw TlsUnreachable("I can't reach this address. Check your network, server and port, then retry.")
        }
        socket.soTimeout = timeoutMillis.toInt()
        // A shared endpoint (a reverse proxy or Tailscale HTTPS) picks its
        // certificate from SNI, and an unconnected SSLSocket sends none.
        applyServerName(socket, host)
        ensureActive()
        try {
            socket.startHandshake()
        } catch (e: SSLException) {
            throw TlsHandshakeFailure(presented?.toLeaf())
        }
        val chain = try {
            socket.session.peerCertificates
        } catch (e: SSLException) {
            throw TlsCertificateMissing()
        }
        val leaf = chain.firstOrNull() as? X509Certificate ?: throw TlsCertificateMissing()
        leaf.toLeaf()
    } catch (e: TlsUnreachable) {
        throw e
    } catch (e: TlsHandshakeFailure) {
        throw e
    } catch (e: TlsCertificateMissing) {
        throw e
    } catch (e: TlsSecureFailure) {
        throw e
    } catch (e: SocketException) {
        throw TlsUnreachable("I can't reach this address. Check your network, server and port, then retry.")
    } catch (e: java.io.IOException) {
        throw TlsSecureFailure("I couldn't establish a secure connection to this address.")
    } finally {
        try {
            socket.close()
        } catch (_: Exception) {
        }
    }
}

internal actual fun classifyEngineError(e: Exception): ConnectionFailure = when (e) {
    is SSLException -> ConnectionFailure(
        com.prady.proxmie.domain.connections.ConnectionProblem.certificateChanged,
        "The certificate could not be verified. No other route will be tried automatically.",
    )
    is java.net.SocketTimeoutException,
    is UnknownHostException,
    is ConnectException,
    is NoRouteToHostException,
    is SocketException,
    is java.io.InterruptedIOException -> ConnectionFailure(
        com.prady.proxmie.domain.connections.ConnectionProblem.unreachable,
        "The connection was interrupted. Check your network and retry.",
    )
    else -> ConnectionFailure(
        com.prady.proxmie.domain.connections.ConnectionProblem.response,
        "I couldn't read the server information. Check the server and retry.",
    )
}

private fun applyServerName(socket: SSLSocket, host: String) {
    // SNI is defined for DNS names only; IP literals must not send it.
    val ipv4 = Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(host)
    if (ipv4 || ':' in host) return
    socket.sslParameters = socket.sslParameters.apply {
        serverNames = listOf(SNIHostName(host))
    }
}

private fun defaultTrustManager(): X509TrustManager {
    val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
    factory.init(null as KeyStore?)
    return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
}

private fun pinningTrustManager(fingerprint: String): X509TrustManager =
    object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
            throw CertificateException("client auth not supported")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val leaf = chain.firstOrNull() ?: throw CertificateException("empty chain")
            if (!sha256Hex(leaf.encoded).equals(fingerprint, ignoreCase = true)) {
                throw CertificateException("pinned fingerprint mismatch")
            }
            leaf.checkValidity()
        }
    }

private fun X509Certificate.toLeaf(): TlsLeaf = TlsLeaf(
    fingerprint = sha256Hex(encoded),
    subject = subjectX500Principal.name,
    issuer = issuerX500Principal.name,
    validFromMillis = notBefore.time,
    validUntilMillis = notAfter.time,
)
