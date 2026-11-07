package com.prady.proxmie.domain.services

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.data.services.ServiceIconStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertNotNull

private const val STORE_REF = "0123456789abcdef0123456789abcdef01234567"

private class IconPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

private val PNG = byteArrayOf(
    0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00, 0x01,
)

private class RecordingEngine(
    private val body: ByteArray,
    private val pinned: HttpStatusCode = HttpStatusCode.OK,
    private val fallback: HttpStatusCode = HttpStatusCode.OK,
) {
    val requested = mutableListOf<String>()
    val engine = MockEngine { request: HttpRequestData ->
        val url = request.url.toString()
        requested += url
        val status = if (url.contains("@$STORE_REF")) pinned else fallback
        respond(body, status)
    }
}

class ServiceIconStoreTest {
    @Test
    fun storesAndReloadsThePickedPngAndUsesThePinnedUrlFirst() = runTest {
        val preferences = IconPreferences()
        val recorded = RecordingEngine(PNG)
        val store = ServiceIconStore(preferences, HttpClient(recorded.engine) { followRedirects = true })

        assertEquals(PNG.toList(), store.download("jellyfin", STORE_REF)!!.toList())
        assertEquals(
            listOf(
                "https://cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons@$STORE_REF/png/jellyfin.png",
            ),
            recorded.requested,
        )
        val scanned = store.scan()
        assertEquals(PNG.toList(), scanned["jellyfin"]!!.toList())
        assertEquals(PNG.toList(), ServiceIconStore(preferences).scan()["jellyfin"]!!.toList())
    }

    @Test
    fun neverStoresNonPngOrOversizedResponses() = runTest {
        val preferences = IconPreferences()
        val store = ServiceIconStore(
            preferences,
            HttpClient(RecordingEngine("not an image".encodeToByteArray()).engine),
        )
        assertNull(store.download("jellyfin", STORE_REF))
        assertTrue(store.scan().isEmpty())
        assertTrue(preferences.values.isEmpty())
    }

    @Test
    fun fallsBackToTheDefaultBranchWhenThePinnedRevisionIsCold() = runTest {
        val preferences = IconPreferences()
        val recorded = RecordingEngine(PNG, pinned = HttpStatusCode.NotFound)
        val store = ServiceIconStore(preferences, HttpClient(recorded.engine) { followRedirects = true })

        assertEquals(PNG.toList(), store.download("jellyfin", STORE_REF)!!.toList())
        assertEquals(2, recorded.requested.size)
        assertTrue(recorded.requested[0].contains("@$STORE_REF"))
        assertTrue(!recorded.requested[1].contains("@"))
        assertEquals(PNG.toList(), store.scan()["jellyfin"]!!.toList())
    }

    @Test
    fun refusesUnsafeSlugsAndRevisionsBeforeAnyRequest() = runTest {
        val recorded = RecordingEngine(PNG)
        val store = ServiceIconStore(IconPreferences(), HttpClient(recorded.engine))
        assertNull(store.download("../escape", STORE_REF))
        assertNull(store.download("jellyfin", "main"))
        assertTrue(recorded.requested.isEmpty())
    }

    @Test
    fun aCorruptLibraryEntryIsSimplyAbsent() = runTest {
        val preferences = IconPreferences()
        preferences.values[ServiceIconStore.IndexKey] = """["jellyfin","missing","../bad"]"""
        preferences.values[ServiceIconStore.iconKey("jellyfin")] = "not base64!"
        assertTrue(ServiceIconStore(preferences).scan().isEmpty())
    }

    @Test
    fun theCatalogAssetIsTheRealDashboardIconsIndex() = runTest {
        val raw = com.prady.proxmie.resources.Res
            .readBytes("files/service_icons.json")
            .decodeToString()
        val catalog = assertNotNull(ServiceIconCatalog.fromJsonString(raw))
        assertTrue(catalog.length > 3000)
        for (slug in listOf("jellyfin", "plex", "proxmox", "home-assistant")) {
            assertNotNull(catalog[slug], slug)
        }
        assertEquals("plex-light", catalog["plex"]!!.light)
        assertEquals("jellyfin", catalog.search("Jellyfin").first().slug)
    }
}
