package com.prady.proxmie.core.network

import com.prady.proxmie.core.crypto.ParsedCertificate
import com.prady.proxmie.core.crypto.parseDerCertificate
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.engine.darwin.DarwinHttpRequestException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readBytes
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURLAuthenticationChallenge
import platform.Foundation.NSURLAuthenticationMethodServerTrust
import platform.Foundation.NSURLCredential
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionAuthChallengeCancelAuthenticationChallenge
import platform.Foundation.NSURLSessionAuthChallengePerformDefaultHandling
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDelegateProtocol
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSURLErrorCancelled
import platform.Foundation.NSURLErrorCannotConnectToHost
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorDNSLookupFailed
import platform.Foundation.NSURLErrorNetworkConnectionLost
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSURLErrorServerCertificateHasBadDate
import platform.Foundation.NSURLErrorServerCertificateHasUnknownRoot
import platform.Foundation.NSURLErrorServerCertificateNotYetValid
import platform.Foundation.NSURLErrorServerCertificateUntrusted
import platform.Foundation.NSURLErrorTimedOut
import platform.Foundation.dataTaskWithURL
import platform.Foundation.serverTrust
import platform.Security.SecCertificateCopyData
import platform.Security.SecTrustGetCertificateAtIndex
import platform.darwin.NSObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The Darwin engine validates against the system CA store and exposes no
 * per-session delegate through Ktor, so requests cannot pin one leaf.
 * Leaf pinning still gates every connection: [fetchLeafCertificate]
 * captures the exact presented leaf for the app's own certificate review,
 * and a connection only becomes usable once that fingerprint is saved.
 * The gap versus Android/JVM is that the system trust store is also
 * consulted at request time.
 */
actual fun proxmoxEngine(host: String, port: Int, fingerprint: String): HttpClientEngineFactory<*> =
    Darwin

actual suspend fun fetchLeafCertificate(
    host: String,
    port: Int,
    timeoutMillis: Long,
    expectedFingerprint: String?,
): TlsLeaf = suspendCancellableCoroutine { cont ->
    val delegate = LeafCaptureDelegate { result ->
        if (cont.isActive) result.fold(cont::resume, cont::resumeWithException)
    }
    val configuration = NSURLSessionConfiguration.defaultSessionConfiguration.apply {
        timeoutIntervalForRequest = timeoutMillis / 1000.0
        timeoutIntervalForResource = timeoutMillis / 1000.0
    }
    val url = NSURL.URLWithString("https://$host:$port/api2/json/version")
        ?: throw TlsSecureFailure("That address is not a valid endpoint.")
    val session = NSURLSession.sessionWithConfiguration(configuration, delegate, NSOperationQueue())
    val task = session.dataTaskWithURL(url) { _, _, error ->
        delegate.finish(session, error)
    }
    cont.invokeOnCancellation {
        task.cancel()
        session.invalidateAndCancel()
    }
    task.resume()
}

internal actual fun classifyEngineError(e: Exception): ConnectionFailure {
    val code = (e as? DarwinHttpRequestException)?.origin?.code
    return when (code) {
        NSURLErrorTimedOut -> ConnectionFailure(
            ConnectionProblem.unreachable,
            "The connection was interrupted. Check your network and retry.",
        )
        NSURLErrorCannotFindHost,
        NSURLErrorCannotConnectToHost,
        NSURLErrorNetworkConnectionLost,
        NSURLErrorNotConnectedToInternet,
        NSURLErrorDNSLookupFailed -> ConnectionFailure(
            ConnectionProblem.unreachable,
            "I can't reach this address. Check your network, server and port, then retry.",
        )
        NSURLErrorServerCertificateHasBadDate,
        NSURLErrorServerCertificateNotYetValid,
        NSURLErrorServerCertificateUntrusted,
        NSURLErrorServerCertificateHasUnknownRoot -> ConnectionFailure(
            ConnectionProblem.certificateChanged,
            "The certificate could not be verified. No other route will be tried automatically.",
        )
        else -> ConnectionFailure(
            ConnectionProblem.response,
            "I couldn't read the server information. Check the server and retry.",
        )
    }
}

@OptIn(ExperimentalForeignApi::class)
private class LeafCaptureDelegate(
    private val onResult: (Result<TlsLeaf>) -> Unit,
) : NSObject(), NSURLSessionDelegateProtocol {
    private var finished = false

    override fun URLSession(
        session: NSURLSession,
        didReceiveChallenge: NSURLAuthenticationChallenge,
        completionHandler: (Long, NSURLCredential?) -> Unit,
    ) {
        if (didReceiveChallenge.protectionSpace.authenticationMethod ==
            NSURLAuthenticationMethodServerTrust
        ) {
            val trust = didReceiveChallenge.protectionSpace.serverTrust
            val certificate = trust?.let { SecTrustGetCertificateAtIndex(it, 0L) }
            val data: CFDataRef? = certificate?.let { SecCertificateCopyData(it) }
            if (data != null) {
                val length = CFDataGetLength(data)
                val bytes = CFDataGetBytePtr(data)
                if (bytes != null && length > 0) {
                    finishLeaf(bytes.readBytes(length.toInt()))
                    completionHandler(NSURLSessionAuthChallengeCancelAuthenticationChallenge, null)
                    return
                }
            }
            // Nothing captured: cancel, the follow-on error is mapped in finish().
            completionHandler(NSURLSessionAuthChallengeCancelAuthenticationChallenge, null)
        } else {
            completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, null)
        }
    }

    fun finishLeaf(der: ByteArray) {
        if (finished) return
        finished = true
        try {
            onResult(Result.success(parseDerCertificate(der).toLeaf()))
        } catch (_: IllegalArgumentException) {
            onResult(Result.failure(TlsSecureFailure("I couldn't read the server certificate.")))
        }
    }

    fun finish(session: NSURLSession, error: NSError?) {
        session.invalidateAndCancel()
        if (finished) return
        finished = true
        onResult(
            Result.failure(
                when (error?.code) {
                    NSURLErrorTimedOut -> TlsUnreachable(
                        "This address did not respond in time. Check your network and server.",
                    )
                    NSURLErrorCannotFindHost,
                    NSURLErrorCannotConnectToHost,
                    NSURLErrorNetworkConnectionLost,
                    NSURLErrorNotConnectedToInternet,
                    NSURLErrorDNSLookupFailed -> TlsUnreachable(
                        "I can't reach this address. Check your network, server and port, then retry.",
                    )
                    NSURLErrorCancelled -> TlsUnreachable("Connection check cancelled.")
                    else -> TlsHandshakeFailure(null)
                },
            ),
        )
    }

    private fun ParsedCertificate.toLeaf(): TlsLeaf = TlsLeaf(
        fingerprint = fingerprintHex,
        subject = subject,
        issuer = issuer,
        validFromMillis = validFromMillis,
        validUntilMillis = validUntilMillis,
    )
}
