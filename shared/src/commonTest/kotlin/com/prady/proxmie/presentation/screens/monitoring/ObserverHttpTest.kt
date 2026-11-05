package com.prady.proxmie.presentation.screens.monitoring

import com.prady.proxmie.data.monitoring.KtorObserverTransport
import com.prady.proxmie.data.monitoring.ObserverClient
import com.prady.proxmie.data.monitoring.ObserverFailure
import com.prady.proxmie.data.monitoring.ObserverFailureKind
import com.prady.proxmie.domain.monitoring.ObserverConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val OBSERVER_TOKEN = "status-token-0123456789"
private const val OBSERVER_URL = "http://192.168.1.7:8791"

private val config = ObserverConfig.parse(OBSERVER_URL, OBSERVER_TOKEN)!!

private val healthyBody = """
    {
      "version": "1.0.0",
      "healthy": true,
      "last_poll_at": "2026-10-05T09:13:00Z",
      "last_success_at": "2026-10-05T09:13:00Z",
      "last_error": null,
      "consecutive_failures": 0,
      "nodes": ["pve1"],
      "uncovered_nodes": [],
      "pending_deliveries": 0,
      "recent_events": [
        {"at": "2026-10-05T09:12:00Z", "message": "Backup finished OK · vzdump 100"}
      ]
    }
""".trimIndent()

private fun transport(engine: HttpClientEngine): KtorObserverTransport =
    KtorObserverTransport(Json) {
        HttpClient(engine) {
            expectSuccess = false
            followRedirects = false
        }
    }

private fun engine(
    body: String,
    status: HttpStatusCode = HttpStatusCode.OK,
    requests: MutableList<HttpRequestData>? = null,
    onRequest: (() -> Unit)? = null,
): HttpClientEngine = MockEngine.create {
    addHandler { request ->
        requests?.add(request)
        onRequest?.invoke()
        respond(
            content = body,
            status = status,
            headers = headersOf(HttpHeaders.ContentType, "application/json"),
        )
    }
}

class ObserverHttpTest {

    @Test
    fun successSendsTheBearerTokenToStatusAndParsesTheReport() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val client = ObserverClient(transport(engine(healthyBody, requests = requests)))

        val status = client.fetch(config)

        assertTrue(status.healthy)
        assertEquals(1, status.nodes.size)
        val request = requests.single()
        assertEquals("/status", request.url.encodedPath)
        assertEquals("Bearer $OBSERVER_TOKEN", request.headers[HttpHeaders.Authorization])
        assertTrue(request.headers[HttpHeaders.Accept].orEmpty().contains("application/json"))
        assertTrue(!request.url.toString().contains(OBSERVER_TOKEN))
    }

    @Test
    fun authNotFoundServerAndRedirectAnswersKeepTheirHonestKinds() = runBlocking {
        val expected = listOf(
            HttpStatusCode.Unauthorized to ObserverFailureKind.unauthorized,
            HttpStatusCode.Forbidden to ObserverFailureKind.unauthorized,
            HttpStatusCode.NotFound to ObserverFailureKind.notFound,
            HttpStatusCode.InternalServerError to ObserverFailureKind.http,
            HttpStatusCode.Found to ObserverFailureKind.http,
        )
        for ((http, kind) in expected) {
            val failure = assertFailsWith<ObserverFailure> {
                ObserverClient(transport(engine("{}", http))).fetch(config)
            }
            assertEquals(kind, failure.kind, "status ${http.value}")
            assertTrue(!failure.userMessage.contains(OBSERVER_TOKEN))
        }
    }

    @Test
    fun aNonJsonSuccessIsMalformedNotAnEmptyReport() = runBlocking {
        val failure = assertFailsWith<ObserverFailure> {
            ObserverClient(transport(engine("not-a-report"))).fetch(config)
        }
        assertEquals(ObserverFailureKind.malformed, failure.kind)
        assertEquals(
            "The answer did not look like an observer status report.",
            failure.userMessage,
        )
    }

    @Test
    fun aTransportExceptionBecomesUnreachableWithoutLeakingTheToken() = runBlocking {
        val failedEngine = MockEngine.create {
            addHandler { throw IllegalStateException("synthetic refused") }
        }
        val failure = assertFailsWith<ObserverFailure> {
            ObserverClient(transport(failedEngine)).fetch(config)
        }
        assertEquals(ObserverFailureKind.unreachable, failure.kind)
        assertTrue(failure.userMessage.contains("Could not reach the observer"))
        assertTrue(!failure.userMessage.contains(OBSERVER_TOKEN))
        assertTrue(!failure.toString().contains(OBSERVER_TOKEN))
    }
}
