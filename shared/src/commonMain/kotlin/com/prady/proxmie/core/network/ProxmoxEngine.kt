package com.prady.proxmie.core.network

import io.ktor.client.engine.HttpClientEngineFactory

/** Leaf captured during a TLS handshake, before any credentials are sent. */
data class TlsLeaf(
    val fingerprint: String,
    val subject: String,
    val issuer: String,
    val validFromMillis: Long,
    val validUntilMillis: Long,
)

/** The endpoint stopped responding mid-handshake or is unreachable. */
class TlsUnreachable(message: String) : Exception(message)

/** The handshake failed. `leaf` is the presented leaf when one was captured. */
class TlsHandshakeFailure(val leaf: TlsLeaf?) : Exception("TLS handshake failed")

/** The handshake succeeded but no certificate was presented. */
class TlsCertificateMissing : Exception("no certificate presented")

/** A transport error that is neither a timeout, a socket failure, nor TLS. */
class TlsSecureFailure(message: String) : Exception(message)

/**
 * Ktor engine pinned to one endpoint: only the exact reviewed leaf (by
 * SHA-256 fingerprint, checked while valid) passes, and the hostname must
 * match exactly. Each pinned endpoint gets its own engine, mirroring the
 * per-call pinned Dio in Flutter.
 */
expect fun proxmoxEngine(host: String, port: Int, fingerprint: String): HttpClientEngineFactory<*>

/**
 * Opens a TLS handshake and returns the presented leaf without sending any
 * application bytes. Throws [TlsUnreachable], [TlsHandshakeFailure] (with
 * the captured leaf when one was seen), [TlsCertificateMissing], or
 * [TlsSecureFailure]. Coroutine cancellation propagates untouched.
 */
expect suspend fun fetchLeafCertificate(
    host: String,
    port: Int,
    timeoutMillis: Long,
    expectedFingerprint: String?,
): TlsLeaf

/**
 * Engine-level failures Ktor surfaces as platform exceptions (sockets, TLS)
 * that common code cannot name. Android/JVM classify `java.net` failures;
 * iOS classifies `NSError` codes from the Darwin engine.
 */
internal expect fun classifyEngineError(e: Exception): com.prady.proxmie.domain.connections.ConnectionFailure

/** `https://host[:port]` split, tolerant of bracketed IPv6 literals. */
internal fun endpointOf(url: String): Pair<String, Int> {
    val authority = url.substringAfter("://").substringBefore("/")
    if (authority.startsWith("[")) {
        val close = authority.indexOf(']')
        val host = authority.substring(1, close)
        val tail = authority.substring(close + 1)
        val port = if (tail.startsWith(":")) tail.substring(1).toInt() else 443
        return host to port
    }
    val colon = authority.lastIndexOf(':')
    if (colon < 0) return authority to 443
    return authority.substring(0, colon) to authority.substring(colon + 1).toInt()
}

/** Host without IPv6 brackets, as TLS stacks expect it. */
internal fun plainHostOf(url: String): String = endpointOf(url).first
