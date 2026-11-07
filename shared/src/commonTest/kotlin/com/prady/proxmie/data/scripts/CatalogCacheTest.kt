package com.prady.proxmie.data.scripts

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.scripts.CommunityScript
import com.prady.proxmie.domain.scripts.CommunityScriptCatalog
import com.prady.proxmie.domain.scripts.ScriptCategory
import com.prady.proxmie.domain.scripts.ScriptTarget
import com.prady.proxmie.domain.scripts.UpstreamScriptStatus
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val CACHE_NOW = Instant.parse("2026-11-07T09:40:00Z")
private const val CACHE_RAW =
    "https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/install/nginx-install.sh"
private const val CACHE_ICON =
    "https://cdn.jsdelivr.net/gh/selfhst/icons@main/png/nginx.png"

private fun cachedScript() = CommunityScript(
    id = "s1",
    slug = "nginx",
    name = "Nginx",
    description = "Web server",
    categories = listOf("tools"),
    sourceUrl = CACHE_RAW,
    preferDebian = true,
    target = ScriptTarget.createLxc,
    status = UpstreamScriptStatus.listed,
    platforms = listOf("pve"),
    executesOn = listOf("pve"),
    architectures = listOf("amd64"),
    iconUrl = CACHE_ICON,
    updated = Instant.parse("2026-11-05T10:00:00Z"),
    privileged = false,
    updateable = true,
)

private fun cachedCatalog(
    at: Instant = CACHE_NOW,
    scripts: List<CommunityScript> = listOf(cachedScript()),
) = CommunityScriptCatalog(
    scripts = scripts,
    categories = listOf(ScriptCategory("tools", "Tools", 1)),
    fetchedAt = at,
    etag = "\"etag-1\"",
    lastModified = "Wed, 05 Nov 2026 10:00:00 GMT",
)

private fun cachePage(): String {
    val initData = """
        {
          "categories":[{"id":"tools","name":"Tools","sort_order":1}],
          "scripts":[{
            "id":"s1","slug":"nginx","name":"Nginx","description":"Web server",
            "categories":["tools"],"install_command":"curl -fsSL $CACHE_RAW",
            "expand":{"type":{"type":"lxc"}},"platforms":["pve"],
            "execute_in":["pve"],"architectures":["amd64"],"logo":"$CACHE_ICON",
            "script_updated":"2026-11-05T10:00:00Z","privileged":false,"updateable":true
          }]
        }
    """.trimIndent()
    val literal = JsonPrimitive("""{"initData":$initData}""").toString()
    return "<html><script>self.__next_f.push([1,$literal])</script></html>"
}

private class MemoryCatalogStore(
    var raw: String? = null,
    var failWrites: Boolean = false,
) : CatalogStore {
    var writes = 0

    override suspend fun read(): String? = raw

    override suspend fun write(value: String) {
        if (failWrites) error("write failed")
        raw = value
        writes++
    }
}

class CatalogCacheDocumentTest {

    @Test
    fun theSavedDocumentRoundTripsEveryReferenceField() {
        val catalog = cachedCatalog()
        val raw = CommunityScriptsParser.encodeCache(catalog)

        assertTrue(raw.contains("\"schemaVersion\":1"))
        assertTrue(raw.contains("\"execute_in\""))
        assertTrue(raw.contains("\"preferDebian\":true"))
        assertEquals(catalog, CommunityScriptsParser.parseCache(raw))
    }

    @Test
    fun newerSchemaSourceAndMalformedJsonAreRefused() {
        val raw = CommunityScriptsParser.encodeCache(cachedCatalog())
        assertFailsWith<ConnectionFailure> {
            CommunityScriptsParser.parseCache(raw.replace("\"schemaVersion\":1", "\"schemaVersion\":2"))
        }
        assertFailsWith<ConnectionFailure> {
            CommunityScriptsParser.parseCache(
                raw.replace(CommunityScriptsParser.SourceUrl, "https://example.com/catalog"),
            )
        }
        assertFailsWith<ConnectionFailure> {
            CommunityScriptsParser.parseCache("{not json")
        }
    }

    @Test
    fun oversizedAndOverCapDocumentsAreRefused() {
        assertFailsWith<ConnectionFailure> {
            CommunityScriptsParser.parseCache("x".repeat(CommunityScriptsParser.MaxBytes + 1))
        }
        val tooMany = cachedCatalog(
            scripts = List(CommunityScriptsParser.MaxEntries + 1) { index ->
                cachedScript().copy(
                    id = "s$index",
                    slug = "script-$index",
                    name = "Script $index",
                )
            },
        )
        assertFailsWith<ConnectionFailure> {
            CommunityScriptsParser.parseCache(CommunityScriptsParser.encodeCache(tooMany))
        }
        assertFailsWith<ConnectionFailure> {
            CommunityScriptsParser.parseCache(
                CommunityScriptsParser.encodeCache(cachedCatalog(scripts = emptyList())),
            )
        }
    }

    @Test
    fun duplicateSlugsAndUnknownCategoriesAreRefused() {
        val duplicate = cachedCatalog(
            scripts = listOf(cachedScript(), cachedScript().copy(id = "s2", name = "Nginx again")),
        )
        assertFailsWith<ConnectionFailure> {
            CommunityScriptsParser.parseCache(CommunityScriptsParser.encodeCache(duplicate))
        }

        val unknownCategory = cachedCatalog(
            scripts = listOf(cachedScript().copy(categories = listOf("missing"))),
        )
        assertFailsWith<ConnectionFailure> {
            CommunityScriptsParser.parseCache(CommunityScriptsParser.encodeCache(unknownCategory))
        }
    }

    @Test
    fun invalidSourceAndIconLinksAreDroppedNotGuessed() {
        val catalog = cachedCatalog(
            scripts = listOf(
                cachedScript().copy(
                    sourceUrl = "https://example.com/evil.sh",
                    iconUrl = "https://example.com/icon.png",
                ),
            ),
        )
        val parsed = CommunityScriptsParser.parseCache(
            CommunityScriptsParser.encodeCache(catalog),
        )
        assertNull(parsed.scripts.single().sourceUrl)
        assertNull(parsed.scripts.single().iconUrl)
    }

    @Test
    fun theLargestValidCatalogStaysUnderTheByteLimit() {
        val scripts = List(CommunityScriptsParser.MaxEntries) { index ->
            cachedScript().copy(
                id = "s$index",
                slug = "script-$index",
                name = "Script $index",
            )
        }
        val raw = CommunityScriptsParser.encodeCache(cachedCatalog(scripts = scripts))
        assertTrue(raw.encodeToByteArray().size <= CommunityScriptsParser.MaxBytes)
        assertEquals(
            CommunityScriptsParser.MaxEntries,
            CommunityScriptsParser.parseCache(raw).scripts.size,
        )
    }
}

class CatalogRepositoryCacheTest {

    @Test
    fun aFreshSavedCatalogIsUsedWithoutANetworkRead() = runTest {
        val store = MemoryCatalogStore(CommunityScriptsParser.encodeCache(cachedCatalog()))
        var calls = 0
        val repository = CommunityScriptsRepository(
            source = { _, _ ->
                calls++
                CatalogPage(cachePage())
            },
            store = store,
            now = { CACHE_NOW },
        )

        val read = repository.load()

        assertEquals("nginx", read.catalog!!.scripts.single().slug)
        assertEquals(0, calls)
        assertEquals(0, store.writes)
    }

    @Test
    fun aStaleCatalogRevalidatesWithEtagAndA304AdvancesTheCheckedTime() = runTest {
        val stale = cachedCatalog(CACHE_NOW - 4.days)
        val store = MemoryCatalogStore(CommunityScriptsParser.encodeCache(stale))
        var calls = 0
        val repository = CommunityScriptsRepository(
            source = { etag, lastModified ->
                calls++
                assertEquals("\"etag-1\"", etag)
                assertEquals("Wed, 05 Nov 2026 10:00:00 GMT", lastModified)
                CatalogPage(
                    body = null,
                    etag = "\"etag-2\"",
                    lastModified = "Thu, 06 Nov 2026 10:00:00 GMT",
                    notModified = true,
                )
            },
            store = store,
            now = { CACHE_NOW },
        )

        val read = repository.load()

        assertEquals(CACHE_NOW, read.catalog!!.fetchedAt)
        assertEquals("\"etag-2\"", read.catalog!!.etag)
        assertEquals(1, calls)
        assertEquals(1, store.writes)
        assertEquals(
            CACHE_NOW,
            CommunityScriptsParser.parseCache(store.raw!!).fetchedAt,
        )
    }

    @Test
    fun aFailedRefreshKeepsTheSavedCatalogAndSchedulesABackoff() = runTest {
        val stale = cachedCatalog(CACHE_NOW - 4.days)
        val store = MemoryCatalogStore(CommunityScriptsParser.encodeCache(stale))
        var calls = 0
        val repository = CommunityScriptsRepository(
            source = { _, _ ->
                calls++
                throw ConnectionFailure(
                    ConnectionProblem.unreachable,
                    "The catalog could not be reached.",
                )
            },
            store = store,
            now = { CACHE_NOW },
        )

        val read = repository.load()

        assertEquals("nginx", read.catalog!!.scripts.single().slug)
        assertEquals("The catalog could not be reached.", read.failure)
        assertEquals(CACHE_NOW + 30.seconds, read.retryAt)
        assertEquals(1, calls)

        val retried = repository.refresh()
        assertEquals(1, calls)
        assertEquals(read.failure, retried.failure)
        assertEquals(read.retryAt, retried.retryAt)
        assertEquals("nginx", retried.catalog!!.scripts.single().slug)
    }

    @Test
    fun aCorruptSavedRecordIsPreservedAndWritesStayOff() = runTest {
        val store = MemoryCatalogStore("{not json")
        val repository = CommunityScriptsRepository(
            source = { _, _ -> CatalogPage(cachePage()) },
            store = store,
            now = { CACHE_NOW },
        )

        val read = repository.load()

        assertEquals("nginx", read.catalog!!.scripts.single().slug)
        assertEquals(
            CommunityScriptsRepository.UnreadableWarning,
            read.cacheWarning,
        )
        assertEquals("{not json", store.raw)
        assertEquals(0, store.writes)
    }

    @Test
    fun aSaveFailureKeepsTheFreshCatalogAndReportsTheSessionOnlyCopy() = runTest {
        val store = MemoryCatalogStore(failWrites = true)
        val repository = CommunityScriptsRepository(
            source = { _, _ -> CatalogPage(cachePage()) },
            store = store,
            now = { CACHE_NOW },
        )

        val read = repository.load()

        assertEquals("nginx", read.catalog!!.scripts.single().slug)
        assertTrue(read.cacheWarning!!.contains("could not be saved"))
        assertEquals(0, store.writes)
    }

    @Test
    fun a304WithoutASavedCatalogFailsClosed() = runTest {
        val repository = CommunityScriptsRepository(
            source = { _, _ ->
                CatalogPage(body = null, etag = "\"etag-2\"", notModified = true)
            },
            now = { CACHE_NOW },
        )

        val read = repository.load()

        assertNull(read.catalog)
        assertNotNull(read.failure)
    }
}
