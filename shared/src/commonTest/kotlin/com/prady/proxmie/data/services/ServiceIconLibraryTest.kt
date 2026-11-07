package com.prady.proxmie.data.services

import com.prady.proxmie.domain.services.ServiceIconCatalog
import com.prady.proxmie.domain.services.ServiceIconEntry
import com.prady.proxmie.domain.services.ServiceIconVariant
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val REF = "0123456789abcdef0123456789abcdef01234567"
private val PNG = byteArrayOf(
    0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a,
)

private class FakeIconSource(
    private val bytes: ByteArray? = PNG,
    private val scanned: Map<String, ByteArray> = emptyMap(),
) : ServiceIconSource {
    val downloads = mutableListOf<String>()

    override suspend fun scan(): Map<String, ByteArray> = scanned

    override suspend fun download(fileSlug: String, ref: String): ByteArray? {
        downloads += fileSlug
        return bytes
    }
}

private fun catalogJson(): String =
    """{"schemaVersion":1,"ref":"$REF","icons":[
      {"s":"jellyfin"},{"s":"plex","l":"plex-light"},
      {"s":"proxmox"},{"s":"home-assistant"}]}"""

class ServiceIconLibraryTest {
    @Test
    fun loadsTheCatalogAndKeepsAnUnknownServiceAsAMonogram() = runTest {
        val source = FakeIconSource(scanned = mapOf("jellyfin" to PNG))
        val library = ServiceIconLibrary(source, ::catalogJson, this)
        library.ensureLoaded()
        advanceUntilIdle()

        assertTrue(library.state.value.ready)
        assertFalse(library.state.value.degraded)
        assertEquals(4, library.state.value.catalog?.length)
        assertEquals(PNG.toList(), library.state.value.bytesFor("jellyfin", ServiceIconVariant.base)!!.toList())
        assertNull(library.state.value.bytesFor("not-a-service", ServiceIconVariant.base))
        assertNull(library.state.value.bytesFor(null, ServiceIconVariant.base))
        assertEquals(PNG.toList(), library.state.value.icons["jellyfin"]!!.toList())
    }

    @Test
    fun acquiresOnceAndUsesTheStoredArtworkAfterwards() = runTest {
        val source = FakeIconSource()
        val library = ServiceIconLibrary(source, ::catalogJson, this)
        library.ensureLoaded()
        advanceUntilIdle()

        val entry = library.state.value.catalog!!["plex"]!!
        assertTrue(library.acquire(entry, ServiceIconVariant.light))
        assertEquals(listOf("plex-light"), source.downloads)
        assertEquals(PNG.toList(), library.state.value.bytesFor("plex", ServiceIconVariant.light)!!.toList())
        assertTrue(library.acquire(entry, ServiceIconVariant.light))
        assertEquals(1, source.downloads.size)
    }

    @Test
    fun aFailedDownloadIsNotRetriedAndTheCatalogCanDegrade() = runTest {
        val source = FakeIconSource(bytes = null)
        val library = ServiceIconLibrary(source, ::catalogJson, this)
        library.ensureLoaded()
        advanceUntilIdle()

        val entry = library.state.value.catalog!!["jellyfin"]!!
        assertFalse(library.acquire(entry, ServiceIconVariant.base))
        assertEquals(1, source.downloads.size)
        assertNull(library.state.value.bytesFor("jellyfin", ServiceIconVariant.base))

        val degraded = ServiceIconLibrary(FakeIconSource(), { "not a catalog" }, this)
        degraded.ensureLoaded()
        advanceUntilIdle()
        assertTrue(degraded.state.value.degraded)
        assertNull(degraded.state.value.catalog)
        assertFalse(degraded.acquire(entry, ServiceIconVariant.base))
    }

    @Test
    fun variantLookupFallsBackToTheBaseFile() {
        val state = ServiceIconLibraryState(
            catalog = ServiceIconCatalog.fromJsonString(catalogJson()),
            icons = mapOf("proxmox" to PNG),
        )
        assertEquals(PNG.toList(), state.bytesFor("proxmox", ServiceIconVariant.dark)!!.toList())
        assertNull(state.bytesFor("plex", ServiceIconVariant.light))
    }
}
