@file:OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)

package com.prady.proxmie.data.scripts

import com.prady.proxmie.data.preferences.PreferenceStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val ICON_PNG: ByteArray = Base64.Default.decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8" +
        "AAAAASUVORK5CYII=",
)

private fun iconUrl(name: String): String =
    "https://cdn.jsdelivr.net/gh/selfhst/icons@main/png/$name.png"

private fun webp(animated: Boolean = false, width: Int = 1): ByteArray {
    val bytes = ByteArray(30)
    bytes[0] = 'R'.code.toByte()
    bytes[1] = 'I'.code.toByte()
    bytes[2] = 'F'.code.toByte()
    bytes[3] = 'F'.code.toByte()
    bytes[4] = 22
    bytes[8] = 'W'.code.toByte()
    bytes[9] = 'E'.code.toByte()
    bytes[10] = 'B'.code.toByte()
    bytes[11] = 'P'.code.toByte()
    bytes[12] = 'V'.code.toByte()
    bytes[13] = 'P'.code.toByte()
    bytes[14] = '8'.code.toByte()
    bytes[15] = 'X'.code.toByte()
    bytes[16] = 10
    bytes[20] = if (animated) 2 else 0
    val widthMinusOne = width - 1
    bytes[24] = (widthMinusOne and 0xFF).toByte()
    bytes[25] = ((widthMinusOne ushr 8) and 0xFF).toByte()
    bytes[26] = ((widthMinusOne ushr 16) and 0xFF).toByte()
    return bytes
}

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

private class FakeIconCache(
    val values: MutableMap<String, ByteArray> = mutableMapOf(),
) : CatalogIconCache {
    var writes = 0
    var failWrites = false
    override suspend fun read(uri: String): ByteArray? = values[uri]
    override suspend fun write(uri: String, bytes: ByteArray) {
        if (failWrites) error("unwritable")
        writes++
        values[uri] = bytes
    }
}

private fun engineClient(engine: MockEngine): HttpClient = HttpClient(engine) {
    followRedirects = false
    expectSuccess = false
}

class CatalogIconCacheTest {
    @Test
    fun storedIconsSurviveANewCacheInstance() = runTest {
        val preferences = IconPreferences()
        val first = PreferenceCatalogIconCache(preferences) { Instant.fromEpochMilliseconds(1_000_000) }
        first.write(iconUrl("adguard"), ICON_PNG)

        val second = PreferenceCatalogIconCache(preferences) { Instant.fromEpochMilliseconds(1_000_001) }
        assertEquals(ICON_PNG.toList(), second.read(iconUrl("adguard"))?.toList())
    }

    @Test
    fun artworkExpiresAfterSevenDays() = runTest {
        var clock = Instant.fromEpochMilliseconds(1_000_000)
        val cache = PreferenceCatalogIconCache(IconPreferences()) { clock }
        cache.write(iconUrl("adguard"), ICON_PNG)
        clock = clock + 6.days
        assertEquals(ICON_PNG.toList(), cache.read(iconUrl("adguard"))?.toList())
        clock = clock + 2.days
        assertNull(cache.read(iconUrl("adguard")))
    }

    @Test
    fun oldestEntriesArePrunedAtTheReferenceLimit() = runTest {
        var clock = Instant.fromEpochMilliseconds(1_000_000)
        val preferences = IconPreferences()
        val cache = PreferenceCatalogIconCache(preferences) { clock }
        repeat(129) { index ->
            clock = clock + 1.seconds
            cache.write(iconUrl("app-$index"), ICON_PNG)
        }

        assertNull(cache.read(iconUrl("app-0")))
        assertEquals(
            128,
            preferences.values.keys.count {
                it.startsWith("proxmie.scripts.icons.v1.") && it != PreferenceCatalogIconCache.IndexKey
            },
        )
        assertEquals(ICON_PNG.toList(), cache.read(iconUrl("app-128"))?.toList())
    }

    @Test
    fun emptyAndOversizedArtworkAreIgnored() = runTest {
        val preferences = IconPreferences()
        val cache = PreferenceCatalogIconCache(preferences)
        cache.write(iconUrl("empty"), ByteArray(0))
        cache.write(iconUrl("huge"), ByteArray(CatalogIconCache.MaxBytes + 1))
        assertTrue(preferences.values.isEmpty())
    }

    @Test
    fun corruptIndexAndUndecodableValuesAreAbsentUntilReplaced() = runTest {
        val preferences = IconPreferences()
        val cache = PreferenceCatalogIconCache(preferences)
        preferences.values[PreferenceCatalogIconCache.IndexKey] = "not json"
        preferences.values[PreferenceCatalogIconCache.iconKey(CatalogIconCache.key(iconUrl("adguard")))] =
            "not base64!"
        assertNull(cache.read(iconUrl("adguard")))

        cache.write(iconUrl("adguard"), ICON_PNG)
        assertEquals(ICON_PNG.toList(), cache.read(iconUrl("adguard"))?.toList())
    }

    @Test
    fun newerIndexSchemaIsNotGuessed() = runTest {
        val preferences = IconPreferences()
        val cache = PreferenceCatalogIconCache(preferences)
        preferences.values[PreferenceCatalogIconCache.IndexKey] =
            """{"schemaVersion":2,"entries":[]}"""
        assertNull(cache.read(iconUrl("adguard")))
    }
}

class CatalogIconRepositoryTest {
    @Test
    fun fetchUsesNoCredentialsAndMemoryServesRepeats() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val cache = FakeIconCache()
        val engine = MockEngine { request ->
            requests += request
            respond(ICON_PNG, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/png"))
        }
        val repository = KtorCatalogIconRepository(cache, engineClient(engine))
        try {
            val uri = iconUrl("adguard")
            assertEquals(ICON_PNG.toList(), repository.load(uri)?.toList())
            assertEquals(ICON_PNG.toList(), repository.load(uri)?.toList())
            assertEquals(1, requests.size)
            assertNull(requests.single().headers[HttpHeaders.Authorization])
            assertNull(requests.single().headers[HttpHeaders.Cookie])
            assertEquals(1, cache.writes)
        } finally {
            repository.close()
        }
    }

    @Test
    fun onlyValidatedSelfhstUrlsReachTheNetwork() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            respond(ICON_PNG, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/png"))
        }
        val repository = KtorCatalogIconRepository(FakeIconCache(), engineClient(engine))
        try {
            assertNull(repository.load("https://other.example/icon.png"))
            assertNull(repository.load("http://cdn.jsdelivr.net/gh/selfhst/icons@main/png/a.png"))
            assertNull(repository.load("https://cdn.jsdelivr.net/gh/selfhst/icons@main/png/a.png?q=1"))
            assertNull(repository.load("https://cdn.jsdelivr.net/gh/selfhst/icons@main/svg/a.svg"))
            assertTrue(requests.isEmpty())
        } finally {
            repository.close()
        }
    }

    @Test
    fun currentUpstreamLinksWithoutARevisionAlsoLoad() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            respond(ICON_PNG, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/png"))
        }
        val repository = KtorCatalogIconRepository(FakeIconCache(), engineClient(engine))
        try {
            for (name in listOf("domain-monitor", "dokploy")) {
                val uri = "https://cdn.jsdelivr.net/gh/selfhst/icons/png/$name.png"
                assertEquals(ICON_PNG.toList(), repository.load(uri)?.toList())
            }
            assertEquals(2, requests.size)
        } finally {
            repository.close()
        }
    }

    @Test
    fun storedArtworkAvoidsTheNetworkAndInvalidBytesAreReplaced() = runBlocking {
        val cache = FakeIconCache()
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            respond(ICON_PNG, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/png"))
        }
        val repository = KtorCatalogIconRepository(cache, engineClient(engine))
        try {
            val stored = iconUrl("adguard")
            cache.values[stored] = ICON_PNG
            assertEquals(ICON_PNG.toList(), repository.load(stored)?.toList())
            assertTrue(requests.isEmpty())

            val broken = iconUrl("broken")
            cache.values[broken] = ByteArray(40)
            assertEquals(ICON_PNG.toList(), repository.load(broken)?.toList())
            assertEquals(1, requests.size)
            assertEquals(1, cache.writes)
        } finally {
            repository.close()
        }
    }

    @Test
    fun aCacheWriteFailureStillDisplaysTheFetchedArtwork() = runBlocking {
        val cache = FakeIconCache()
        cache.failWrites = true
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            respond(ICON_PNG, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/png"))
        }
        val repository = KtorCatalogIconRepository(cache, engineClient(engine))
        try {
            val uri = iconUrl("adguard")
            assertEquals(ICON_PNG.toList(), repository.load(uri)?.toList())
            assertEquals(ICON_PNG.toList(), repository.load(uri)?.toList())
            assertEquals(1, requests.size)
        } finally {
            repository.close()
        }
    }

    @Test
    fun aFailureIsSuppressedForFiveMinutes() = runBlocking {
        var clock = Instant.fromEpochMilliseconds(1_000_000)
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            respond("", HttpStatusCode.InternalServerError)
        }
        val repository = KtorCatalogIconRepository(FakeIconCache(), engineClient(engine)) { clock }
        try {
            val uri = iconUrl("adguard")
            assertNull(repository.load(uri))
            assertNull(repository.load(uri))
            assertEquals(1, requests.size)
            clock = clock + 6.minutes
            assertNull(repository.load(uri))
            assertEquals(2, requests.size)
        } finally {
            repository.close()
        }
    }

    @Test
    fun redirectsMissingImagesAndInvalidResponsesFallBack() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            val url = request.url.toString()
            when {
                url.contains("redirect") -> respond(
                    "",
                    HttpStatusCode.Found,
                    headersOf(HttpHeaders.Location, "https://other.example/icon"),
                )
                url.contains("missing") -> respond("", HttpStatusCode.NotFound)
                url.contains("html") -> respond(
                    "<html>error</html>",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "text/html"),
                )
                else -> respond(
                    ICON_PNG,
                    HttpStatusCode.OK,
                    headersOf(
                        HttpHeaders.ContentType to listOf("image/png"),
                        HttpHeaders.ContentLength to listOf("${CatalogIconCache.MaxBytes + 1}"),
                    ),
                )
            }
        }
        val repository = KtorCatalogIconRepository(FakeIconCache(), engineClient(engine))
        try {
            for (name in listOf("redirect", "missing", "html", "oversized")) {
                assertNull(repository.load(iconUrl(name)), name)
            }
            assertEquals(4, requests.size)
        } finally {
            repository.close()
        }
    }

    @Test
    fun anOversizedUnlabelledStreamIsRejected() = runBlocking {
        val engine = MockEngine {
            respond(
                ByteReadChannel(ByteArray(CatalogIconCache.MaxBytes + 1)),
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "image/png"),
            )
        }
        val repository = KtorCatalogIconRepository(FakeIconCache(), engineClient(engine))
        try {
            assertNull(repository.load(iconUrl("oversized-stream")))
        } finally {
            repository.close()
        }
    }

    @Test
    fun concurrentCardsShareRequestsAndStayAtFourDownloads() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val gate = CompletableDeferred<Unit>()
        val fourStarted = CompletableDeferred<Unit>()
        var active = 0
        var maximum = 0
        val engine = MockEngine { request ->
            requests += request
            active++
            maximum = maxOf(maximum, active)
            if (active == 4) fourStarted.complete(Unit)
            try {
                gate.await()
                respond(ICON_PNG, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/png"))
            } finally {
                active--
            }
        }
        val repository = KtorCatalogIconRepository(FakeIconCache(), engineClient(engine))
        try {
            val same = async { repository.load(iconUrl("same")) }
            val sameToo = async { repository.load(iconUrl("same")) }
            val rest = (0 until 10).map { index ->
                async { repository.load(iconUrl("app-$index")) }
            }
            withTimeout(5.seconds) { fourStarted.await() }
            assertEquals(4, requests.size)
            gate.complete(Unit)
            assertTrue(same.await() != null)
            assertTrue(sameToo.await() != null)
            assertTrue(rest.awaitAll().all { it != null })
            assertEquals(11, requests.size)
            assertTrue(maximum <= 4)
        } finally {
            repository.close()
        }
    }

    @Test
    fun pngAndWebpDimensionsAndAnimationAreBounded() {
        assertTrue(KtorCatalogIconRepository.validRaster(ICON_PNG))
        assertTrue(KtorCatalogIconRepository.validRaster(webp()))
        assertFalse(KtorCatalogIconRepository.validRaster(webp(animated = true)))
        assertFalse(KtorCatalogIconRepository.validRaster(webp(width = 100_000)))
        assertFalse(KtorCatalogIconRepository.validRaster(ByteArray(40)))
    }
}