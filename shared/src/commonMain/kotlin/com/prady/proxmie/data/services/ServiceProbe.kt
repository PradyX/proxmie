package com.prady.proxmie.data.services

import com.prady.proxmie.domain.services.ServiceEndpoint
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.head
import io.ktor.client.statement.HttpResponse

/**
 * Credential-free web endpoint probe. It never receives Proxmox authentication,
 * never follows a redirect, and never shares cookies with the pinned transport.
 * Only a response status is inspected.
 */
fun interface ServiceProbe {
    suspend fun probe(host: String, port: Int): ServiceEndpoint?
}

class KtorServiceProbe(
    private val clientFactory: () -> HttpClient = {
        HttpClient {
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout) {
                requestTimeoutMillis = TIMEOUT_MILLIS
                connectTimeoutMillis = TIMEOUT_MILLIS
                socketTimeoutMillis = TIMEOUT_MILLIS
            }
        }
    },
) : ServiceProbe {
    override suspend fun probe(host: String, port: Int): ServiceEndpoint? {
        val authority = if (host.contains(':')) "[$host]" else host
        val schemes = if (port in TLS_PORTS) listOf("https", "http") else listOf("http", "https")
        for (scheme in schemes) {
            val client = clientFactory()
            val response: HttpResponse = try {
                client.head("$scheme://$authority:$port/")
            } catch (_: Exception) {
                continue
            } finally {
                client.close()
            }
            if (response.status.value in 100..599) {
                return ServiceEndpoint(host = host, port = port, scheme = scheme)
            }
        }
        return null
    }

    private companion object {
        const val TIMEOUT_MILLIS = 2_000L
        val TLS_PORTS = setOf(443, 8443, 9443, 8920)
    }
}
