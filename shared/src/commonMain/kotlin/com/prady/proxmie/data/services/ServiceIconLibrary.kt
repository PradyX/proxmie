package com.prady.proxmie.data.services

import com.prady.proxmie.domain.services.ServiceIconCatalog
import com.prady.proxmie.domain.services.ServiceIconEntry
import com.prady.proxmie.domain.services.ServiceIconVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What the service-link surfaces can draw. [ready] means the one-time scan
 * finished; [degraded] means the bundled catalog could not be read, so the add
 * and edit dialogs offer no icons. Monogram tiles are always valid fallbacks.
 */
data class ServiceIconLibraryState(
    val catalog: ServiceIconCatalog? = null,
    val icons: Map<String, ByteArray> = emptyMap(),
    val ready: Boolean = false,
    val degraded: Boolean = false,
) {
    /** Bytes for a link's stored icon, or null when it is not on this device. */
    fun bytesFor(slug: String?, variant: ServiceIconVariant): ByteArray? {
        if (slug == null) return null
        val entry = catalog?.get(slug) ?: return null
        return icons[entry.fileSlug(variant)]
    }

    fun isStored(slug: String?, variant: ServiceIconVariant): Boolean =
        bytesFor(slug, variant) != null
}

/**
 * Owns the bundled catalog and the downloaded PNGs. Loading is lazy and
 * idempotent. The catalog is searchable offline; only the icon the user picks
 * is fetched, and a failed fetch is never retried automatically.
 */
class ServiceIconLibrary(
    private val source: ServiceIconSource,
    private val catalogLoader: suspend () -> String,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(ServiceIconLibraryState())
    val state: StateFlow<ServiceIconLibraryState> = _state.asStateFlow()

    private var loading = false
    private val downloading = mutableSetOf<String>()

    fun ensureLoaded() {
        if (loading) return
        loading = true
        scope.launch {
            val raw = try {
                catalogLoader()
            } catch (_: Exception) {
                null
            }
            val catalog = raw?.let(ServiceIconCatalog::fromJsonString)
            val icons = try {
                source.scan()
            } catch (_: Exception) {
                emptyMap()
            }
            _state.value = ServiceIconLibraryState(
                catalog = catalog,
                icons = icons,
                ready = true,
                degraded = catalog == null,
            )
        }
    }

    fun search(query: String, limit: Int = 12): List<ServiceIconEntry> =
        _state.value.catalog?.search(query, limit) ?: emptyList()

    fun exactMatch(query: String): ServiceIconEntry? =
        _state.value.catalog?.exactMatch(query)

    /**
     * Downloads and stores [entry]'s artwork for [variant]. Already stored
     * icons are never fetched again; concurrent choices of the same file share
     * one attempt.
     */
    suspend fun acquire(entry: ServiceIconEntry, variant: ServiceIconVariant): Boolean {
        val catalog = _state.value.catalog ?: return false
        val fileSlug = entry.fileSlug(variant)
        if (_state.value.icons.containsKey(fileSlug)) return true
        if (!downloading.add(fileSlug)) return false
        return try {
            val bytes = source.download(fileSlug, catalog.ref)
            if (bytes == null) {
                false
            } else {
                _state.update { it.copy(icons = it.icons + (fileSlug to bytes)) }
                true
            }
        } catch (_: Exception) {
            false
        } finally {
            downloading.remove(fileSlug)
        }
    }
}
