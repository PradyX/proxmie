package com.prady.proxmie.domain.services

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.data.services.ServiceLinkStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class MemoryPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

class ServiceLinksTest {
    @Test
    fun parsesHttpAndHttpsLinksAndCleansTheLabel() {
        val https = ServiceLink.parse("  Jellyfin\u0000 ", "https://media.lan:8096/web")
        assertNotNull(https)
        assertEquals("Jellyfin", https.label)
        assertEquals("https://media.lan:8096/web", https.url)
        assertEquals("media.lan:8096/web", https.addressLabel)

        val plain = ServiceLink.parse("Home Assistant", "http://192.168.1.7:8123")
        assertNotNull(plain)
        assertEquals("192.168.1.7:8123", plain.addressLabel)

        val ipv6 = ServiceLink.parse("IPv6", "http://[fd7a::123]:8080/ui")
        assertNotNull(ipv6)
        assertEquals("[fd7a::123]:8080/ui", ipv6.addressLabel)
    }

    @Test
    fun refusesUnreachableOrMalformedAddresses() {
        for (url in listOf(
            "http://localhost:8096",
            "http://media:8096",
            "ftp://media.lan/file",
            "http://media.lan:99999",
            "http://media.lan:0",
            "http:// media.lan",
            "http://[not-ipv6]/",
            "media.lan:8096",
            "https://",
        )) {
            assertNull(ServiceLink.parse("Media", url), url)
        }
        assertNull(ServiceLink.parse("", "https://media.lan"))
        assertNull(ServiceLink.parse("x".repeat(61), "https://media.lan"))
    }

    @Test
    fun storedRowsKeepTheirIdAndRejectInvalidOnes() {
        val row = mapOf("id" to "seed-1", "label" to "Media", "url" to "https://media.lan")
        val parsed = assertNotNull(ServiceLink.fromMap(row))
        assertEquals("seed-1", parsed.id)
        assertNull(ServiceLink.fromMap(row + ("id" to "")))
        assertNull(ServiceLink.fromMap(row + ("id" to "x".repeat(41))))
        assertNull(ServiceLink.fromMap(row + ("url" to "http://localhost")))
    }

    @Test
    fun composingAddressesMatchesTheStoredUrl() {
        assertEquals(
            "https://media.lan:8096",
            ServiceAddress.compose("https", "media.lan", "8096"),
        )
        assertEquals(
            "http://[fd7a::1]:8080/ui",
            ServiceAddress.compose("http", "[fd7a::1]/ui", "8080"),
        )
        assertEquals(
            "https://media.lan",
            ServiceAddress.compose("https", "media.lan", ""),
        )
        assertNull(ServiceAddress.compose("https", "localhost", ""))
        assertNull(ServiceAddress.compose("https", "media.lan", "70000"))
    }

    @Test
    fun namesCanStandInForTheConnectionHostPrefix() {
        assertEquals("proxmox", ServiceAddress.hostPrefix("proxmox.example:8006"))
        assertNull(ServiceAddress.hostPrefix("192.168.1.7"))
        assertEquals("jellyfin", ServiceAddress.hostLabelFromName(" Jellyfin "))
        assertEquals("home-assistant", ServiceAddress.hostLabelFromName("Home Assistant"))
        assertEquals(
            "jellyfin.example:8006",
            ServiceAddress.withHostPrefix("proxmox.example:8006", "jellyfin"),
        )
    }

    @Test
    fun serviceIconsRoundTripAndInvalidMetadataIsDropped() = runTest {
        val preferences = MemoryPreferences()
        val store = ServiceLinkStore(preferences)
        val withIcon = assertNotNull(
            ServiceLink.parse(
                "Plex",
                "https://plex.lan:32400",
                icon = "plex",
                iconVariant = ServiceIconVariant.light,
            ),
        )
        assertEquals("plex", withIcon.icon)
        assertEquals(ServiceIconVariant.light, withIcon.iconVariant)
        store.save("server", listOf(withIcon))
        val loaded = assertNotNull(store.load("server").single())
        assertEquals("plex", loaded.icon)
        assertEquals(ServiceIconVariant.light, loaded.iconVariant)

        val invalid = assertNotNull(
            ServiceLink.parse(
                "Plex",
                "https://plex.lan:32400",
                icon = "../escape",
                iconVariant = ServiceIconVariant.dark,
            ),
        )
        assertNull(invalid.icon)
        assertEquals(ServiceIconVariant.base, invalid.iconVariant)
    }

    @Test
    fun storeRoundTripsPerConnectionWithTheFlutterSchema() = runTest {
        val preferences = MemoryPreferences()
        val store = ServiceLinkStore(preferences)
        val first = assertNotNull(ServiceLink.parse("Media", "https://media.lan:8096"))
        val second = assertNotNull(ServiceLink.parse("Panel", "http://panel.lan"))
        store.save("server-a", listOf(first, second))
        store.save("server-b", listOf(first.copy(id = "other")))

        assertEquals(listOf(first, second), store.load("server-a"))
        assertEquals(listOf("other"), store.load("server-b").map { it.id })

        val raw = preferences.values[ServiceLinkStore.key("server-a")]!!
        val document = Json.parseToJsonElement(raw).jsonObject
        assertEquals(1, document["schemaVersion"]!!.jsonPrimitive.content.toInt())
        assertEquals(2, document["values"]!!.jsonArray.size)
        val row = Json.parseToJsonElement(
            document["values"]!!.jsonArray.first().jsonPrimitive.content,
        ).jsonObject
        assertEquals("https://media.lan:8096", row["url"]!!.jsonPrimitive.content)
    }

    @Test
    fun corruptOrNewerDocumentsLoadEmptyWithoutBeingOverwritten() = runTest {
        val preferences = MemoryPreferences()
        val store = ServiceLinkStore(preferences)
        for (raw in listOf(
            "not-json",
            """{"schemaVersion":2,"values":[]}""",
            """{"schemaVersion":1,"values":{"bad":true}}""",
            """{"schemaVersion":1,"values":["not-json"]}""",
        )) {
            preferences.values[ServiceLinkStore.key("server")] = raw
            assertTrue(store.load("server").isEmpty(), raw)
            assertEquals(raw, preferences.values[ServiceLinkStore.key("server")])
        }
    }

    @Test
    fun savingCapsAtTwoHundredAndSkipsOversizedRowsOnRead() = runTest {
        val preferences = MemoryPreferences()
        val store = ServiceLinkStore(preferences)
        val links = (0 until 205).map { index ->
            ServiceLink("id-$index", "Service $index", "https://service-$index.lan")
        }
        store.save("server", links)
        assertEquals(200, store.load("server").size)

        val document = Json.parseToJsonElement(
            preferences.values[ServiceLinkStore.key("server")]!!,
        ).jsonObject
        val values = document["values"]!!.jsonArray.toMutableList()
        values += JsonPrimitive("x".repeat(513))
        preferences.values[ServiceLinkStore.key("server")] = JsonObject(
            mapOf("schemaVersion" to JsonPrimitive(1), "values" to JsonArray(values)),
        ).toString()
        assertEquals(200, store.load("server").size)
    }

    @Test
    fun guestAddressesRejectNonDialableRowsAndKeepFour() {
        val raw = mapOf(
            "result" to listOf(
                mapOf(
                    "name" to "eth0",
                    "inet" to "192.0.2.10/24",
                    "inet6" to "fd7a::123/64",
                    "ip-addresses" to listOf(
                        mapOf("ip-address" to "127.0.0.1"),
                        mapOf("ip-address" to "169.254.1.2"),
                        mapOf("ip-address" to "224.0.0.1"),
                        mapOf("ip-address" to "fe80::1"),
                        mapOf("ip-address" to "::1"),
                        mapOf("ip-address" to "::ffff:127.0.0.1"),
                        mapOf("ip-address" to "bad.example;id"),
                        mapOf("ip-address" to "192.0.2.20"),
                        mapOf("ip-address" to "192.0.2.21"),
                        mapOf("ip-address" to "192.0.2.22"),
                    ),
                ),
                mapOf("name" to "lo", "inet" to "192.0.2.99"),
            ),
        )
        assertEquals(
            listOf("192.0.2.10", "192.0.2.20", "192.0.2.21", "192.0.2.22"),
            GuestAddressParser.addresses(raw),
        )
        assertTrue(GuestAddressParser.addresses(mapOf("result" to "bad")).isEmpty())
        assertTrue(GuestAddressParser.addresses(null).isEmpty())
    }
}
