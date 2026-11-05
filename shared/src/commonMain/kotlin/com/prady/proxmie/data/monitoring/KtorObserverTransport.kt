package com.prady.proxmie.data.monitoring

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.accept
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * A credential-bearing observer status read. Redirects are not followed so the
 * status token cannot be forwarded to a different endpoint; an HTTP error or
 * a non-JSON body is classified instead of being shown as a quiet success.
 */
class KtorObserverTransport(
    private val json: Json = Json,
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
) : ObserverTransport {
    override suspend fun readStatus(url: String, token: String): JsonElement {
        val client = clientFactory()
        try {
            val response = try {
                client.get(url) {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    accept(ContentType.Application.Json)
                }
            } catch (_: Exception) {
                throw ObserverFailure(ObserverFailureKind.unreachable, "request failed")
            }
            val status = response.status.value
            when {
                status == 401 || status == 403 -> throw ObserverFailure(
                    ObserverFailureKind.unauthorized,
                    "status 401",
                )
                status == 404 -> throw ObserverFailure(
                    ObserverFailureKind.notFound,
                    "status 404",
                )
                status !in 200..299 -> throw ObserverFailure(
                    ObserverFailureKind.http,
                    "status $status",
                )
            }
            val body = try {
                response.bodyAsText()
            } catch (_: Exception) {
                throw ObserverFailure(ObserverFailureKind.unreachable, "response read failed")
            }
            return try {
                json.parseToJsonElement(body)
            } catch (_: Exception) {
                throw ObserverFailure(ObserverFailureKind.malformed, "unexpected status shape")
            }
        } finally {
            client.close()
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 8_000L
    }
}
