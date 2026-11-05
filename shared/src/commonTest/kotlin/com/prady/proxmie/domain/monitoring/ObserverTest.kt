package com.prady.proxmie.domain.monitoring

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val OBSERVER_TOKEN = "status-token-0123456789"
private const val OBSERVER_URL = "http://192.168.1.7:8791"

private fun statusPayload(
    healthy: Boolean = true,
    uncovered: List<JsonObject> = emptyList(),
    events: List<JsonElement> = listOf(
        buildJsonObject {
            put("at", "2026-10-05T09:12:00Z")
            put("message", "Backup finished OK · vzdump 100")
        },
    ),
): JsonObject = buildJsonObject {
    put("version", "1.0.0")
    put("healthy", healthy)
    put("last_poll_at", "2026-10-05T09:13:00Z")
    put("last_success_at", "2026-10-05T09:13:00Z")
    if (healthy) put("last_error", JsonNull) else put("last_error", "upstream timeout")
    put("consecutive_failures", if (healthy) 0 else 3)
    putJsonArray("nodes") { add(JsonPrimitive("pve1")) }
    putJsonArray("uncovered_nodes") { uncovered.forEach(::add) }
    put("pending_deliveries", 0)
    putJsonArray("recent_events") { events.forEach(::add) }
}

class ObserverTest {

    @Test
    fun acceptsHttpHostsIncludingRawLanAddresses() {
        for (url in listOf(
            "https://observer.example:8791",
            "http://192.168.1.7:8791",
            "http://observer.lan",
        )) {
            val config = ObserverConfig.parse(url, OBSERVER_TOKEN)
            assertNotNull(config, url)
            assertEquals(url, config.url)
            assertEquals(OBSERVER_TOKEN, config.token)
        }
    }

    @Test
    fun trimsTheTokenAndRejectsWhatTheObserverCannotAccept() {
        val trimmed = ObserverConfig.parse(OBSERVER_URL, "  $OBSERVER_TOKEN  ")
        assertEquals(OBSERVER_TOKEN, trimmed?.token)

        val rejected = listOf(
            "ftp://observer.lan" to OBSERVER_TOKEN,
            "http://localhost" to OBSERVER_TOKEN,
            "https://host with space.lan" to OBSERVER_TOKEN,
            "https://ok.lan/\u0000" to OBSERVER_TOKEN,
            "https://ok.lan" to "too-short",
            "https://ok.lan" to "has\ncontrol-characters-here",
            "https://user:pass@ok.lan" to OBSERVER_TOKEN,
        )
        rejected.forEach { (url, token) ->
            assertNull(ObserverConfig.parse(url, token), "$url / $token")
        }
    }

    @Test
    fun storedValuesKeepTheAddressAndToken() {
        val config = ObserverConfig.parse(OBSERVER_URL, OBSERVER_TOKEN)!!
        val restored = ObserverConfig.fromValues(config.url, config.token)
        assertEquals(config, restored)
        assertNull(ObserverConfig.fromValues("nope", null))
        assertNull(ObserverConfig.fromValues(OBSERVER_URL, "short"))
    }

    @Test
    fun statusUrlAlwaysEndsAtStatus() {
        fun status(url: String): String = ObserverConfig.parse(url, OBSERVER_TOKEN)!!.statusUrl

        assertEquals("$OBSERVER_URL/status", status(OBSERVER_URL))
        assertEquals("$OBSERVER_URL/status", status("$OBSERVER_URL/"))
        assertEquals("$OBSERVER_URL/status", status("$OBSERVER_URL/status"))
        assertEquals("https://observer.lan/proxmie/status", status("https://observer.lan/proxmie"))
        assertEquals(
            "https://observer.lan/status?check=1",
            status("https://observer.lan?check=1"),
        )
    }

    @Test
    fun readsAFullReportWithoutInventingOptionals() {
        val status = ObserverStatus.fromJson(statusPayload())
        assertNotNull(status)
        assertTrue(status.healthy)
        assertEquals(listOf("pve1"), status.nodes)
        assertTrue(status.coversEveryNode)
        assertEquals(0, status.consecutiveFailures)
        assertEquals("1.0.0", status.version)
        assertEquals("Backup finished OK · vzdump 100", status.recentEvents.single().message)
        assertNotNull(status.recentEvents.single().at)
        assertNotNull(status.lastSuccessAt)
        assertNotNull(status.lastPollAt)
        assertNull(status.lastError)
    }

    @Test
    fun keepsCoverageGapsAndFailuresExplicit() {
        val status = ObserverStatus.fromJson(
            statusPayload(
                healthy = false,
                uncovered = listOf(
                    buildJsonObject {
                        put("node", "pve2")
                        put("error", "permission denied")
                    },
                ),
            ),
        )!!
        assertFalse(status.healthy)
        assertFalse(status.coversEveryNode)
        assertEquals("pve2", status.uncoveredNodes.single().node)
        assertEquals("upstream timeout", status.lastError)
        assertEquals(3, status.consecutiveFailures)
    }

    @Test
    fun rejectsAStructurallyBrokenReport() {
        assertNull(ObserverStatus.fromJson(JsonPrimitive("nope")))
        assertNull(
            ObserverStatus.fromJson(
                buildJsonObject {
                    putJsonArray("nodes") {}
                    putJsonArray("uncovered_nodes") {}
                    putJsonArray("recent_events") {}
                },
            ),
        )
        assertNull(
            ObserverStatus.fromJson(
                JsonObject(
                    statusPayload().toMutableMap().apply {
                        put("healthy", JsonPrimitive("yes"))
                    },
                ),
            ),
        )
        assertNull(
            ObserverStatus.fromJson(
                JsonObject(
                    statusPayload().toMutableMap().apply {
                        put("nodes", JsonPrimitive("pve1"))
                    },
                ),
            ),
        )
        assertNull(
            ObserverStatus.fromJson(
                statusPayload(
                    uncovered = listOf(
                        buildJsonObject {
                            put("node", "")
                            put("error", "x")
                        },
                    ),
                ),
            ),
        )
    }

    @Test
    fun skipsMalformedEventsAndUnreadableOptionals() {
        val status = ObserverStatus.fromJson(
            statusPayload(
                events = listOf(
                    buildJsonObject { put("message", "good event") },
                    buildJsonObject { put("message", "") },
                    JsonPrimitive("not-a-map"),
                    buildJsonObject { put("at", "2026-10-05T09:12:00Z") },
                ),
            ),
        )!!
        assertEquals(1, status.recentEvents.size)
        assertEquals("good event", status.recentEvents.single().message)
        assertNull(status.recentEvents.single().at)
        assertEquals("1.0.0", status.version)
    }

    @Test
    fun optionalFieldsOfTheWrongTypeFallBackToUnknown() {
        val status = ObserverStatus.fromJson(
            JsonObject(
                statusPayload().toMutableMap().apply {
                    put("version", JsonPrimitive(7))
                    put("consecutive_failures", JsonPrimitive("many"))
                    put("pending_deliveries", JsonPrimitive(-1))
                    put("last_success_at", JsonPrimitive("not-a-time"))
                },
            ),
        )!!
        assertNull(status.version)
        assertEquals(0, status.consecutiveFailures)
        assertEquals(0, status.pendingDeliveries)
        assertNull(status.lastSuccessAt)
    }
}
