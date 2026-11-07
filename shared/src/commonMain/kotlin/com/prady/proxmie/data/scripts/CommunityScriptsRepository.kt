package com.prady.proxmie.data.scripts

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.scripts.CommunityScriptCatalog
import com.prady.proxmie.domain.scripts.InstallPlan
import kotlinx.coroutines.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** One fetched copy of the public catalog page. */
data class CatalogPage(
    val body: String?,
    val etag: String? = null,
    val lastModified: String? = null,
    val notModified: Boolean = false,
    val retryAfterSeconds: Long? = null,
)

/**
 * The public catalog page. Deliberately a separate seam from the Proxmox
 * transport: this source never sees a server address, a ticket or a fingerprint.
 */
fun interface CatalogPageSource {
    suspend fun page(etag: String?, lastModified: String?): CatalogPage
}

/**
 * The outcome of a cached load or an explicit refresh. A failed refresh keeps
 * [catalog] when a usable saved copy exists, matching Flutter's "Showing the
 * saved catalog" state.
 */
data class CatalogRead(
    val catalog: CommunityScriptCatalog?,
    val failure: String? = null,
    val cacheWarning: String? = null,
    val retryAt: Instant? = null,
)

private data class CachedCatalog(
    val catalog: CommunityScriptCatalog?,
    val warning: String?,
)

/**
 * Lists and stages Community Scripts.
 *
 * The catalog is a public page with a local cache. `load()` uses a copy younger
 * than three days without a network read; `refresh()` always revalidates with
 * ETag/Last-Modified. A corrupt or newer saved record is preserved and disables
 * writes for the session, exactly like Flutter's `CatalogController`.
 */
class CommunityScriptsRepository(
    private val source: CatalogPageSource,
    private val store: CatalogStore? = null,
    private val now: () -> Instant = ::nowInstant,
) {
    private var cacheWritable = true
    private var failures = 0
    private var retryAt: Instant? = null
    private var lastFailure: String? = null

    /**
     * Initial read: a fresh saved catalog is used as-is. An absent or stale
     * cache revalidates once; failures never discard a usable saved copy.
     */
    suspend fun load(): CatalogRead {
        val cached = readCache()
        val catalog = cached.catalog
        if (catalog != null && now() - catalog.fetchedAt < RefreshInterval) {
            return CatalogRead(catalog, cacheWarning = cached.warning)
        }
        return fetch(cached)
    }

    /** Explicit refresh, bypassing the three-day freshness window. */
    suspend fun refresh(): CatalogRead {
        val cached = readCache()
        val waitUntil = retryAt
        if (waitUntil != null && now() < waitUntil) {
            return CatalogRead(
                catalog = cached.catalog,
                failure = lastFailure,
                cacheWarning = cached.warning,
                retryAt = waitUntil,
            )
        }
        return fetch(cached)
    }

    private suspend fun fetch(cached: CachedCatalog): CatalogRead {
        val previous = cached.catalog
        val page = try {
            source.page(previous?.etag, previous?.lastModified)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ConnectionFailure) {
            return failed(cached, failure.message ?: CommunityScriptsParser.changed.message!!, failure.retryAfterSeconds)
        } catch (_: Exception) {
            return failed(cached, "The catalog could not be read.", null)
        }

        if (page.notModified) {
            if (previous == null) {
                return failed(cached, CommunityScriptsParser.changed.message!!, null)
            }
            val catalog = previous.checkedAt(now(), page.etag, page.lastModified)
            val warning = save(catalog, cached.warning)
            failures = 0
            retryAt = null
            lastFailure = null
            return CatalogRead(catalog, cacheWarning = warning)
        }

        val body = page.body
        if (body == null) {
            return failed(
                cached,
                "The catalog did not answer with a page. Your last usable catalog is still available.",
                page.retryAfterSeconds,
            )
        }
        val catalog = try {
            CommunityScriptsParser.parse(
                body,
                now(),
                etag = page.etag,
                lastModified = page.lastModified,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ConnectionFailure) {
            return failed(cached, failure.message ?: CommunityScriptsParser.changed.message!!, null)
        } catch (_: Exception) {
            return failed(cached, CommunityScriptsParser.changed.message!!, null)
        }

        val warning = save(catalog, cached.warning)
        failures = 0
        retryAt = null
        lastFailure = null
        return CatalogRead(catalog, cacheWarning = warning)
    }

    private fun failed(
        cached: CachedCatalog,
        message: String,
        retryAfterSeconds: Long?,
    ): CatalogRead {
        failures++
        val backoff = retryAfterSeconds?.seconds
            ?: (30L shl (failures - 1).coerceIn(0, 5)).coerceIn(30, 600).seconds
        retryAt = now() + backoff
        lastFailure = message
        return CatalogRead(
            catalog = cached.catalog,
            failure = message,
            cacheWarning = cached.warning,
            retryAt = retryAt,
        )
    }

    private suspend fun readCache(): CachedCatalog {
        val catalogStore = store ?: return CachedCatalog(null, null)
        val raw = try {
            catalogStore.read()
        } catch (_: Exception) {
            cacheWritable = false
            return CachedCatalog(null, UnreadableWarning)
        } ?: return CachedCatalog(null, null)
        return try {
            CachedCatalog(CommunityScriptsParser.parseCache(raw), null)
        } catch (_: Exception) {
            cacheWritable = false
            CachedCatalog(null, UnreadableWarning)
        }
    }

    private suspend fun save(catalog: CommunityScriptCatalog, previousWarning: String?): String? {
        val catalogStore = store ?: return previousWarning
        if (!cacheWritable) return previousWarning
        return try {
            catalogStore.write(CommunityScriptsParser.encodeCache(catalog))
            null
        } catch (_: Exception) {
            "The catalog loaded, but could not be saved. It will be available for this app session."
        }
    }

    /**
     * Resolves a script to the exact command an operator would run. Fails closed
     * when the catalog carried no validated source: nothing is guessed.
     */
    fun installPlan(catalog: CommunityScriptCatalog, slug: String): InstallPlan {
        val script = catalog.bySlug(slug) ?: throw ConnectionFailure(
            ConnectionProblem.response,
            "This script is no longer in the catalog. Refresh the list and pick it again.",
        )
        val url = script.sourceUrl ?: throw ConnectionFailure(
            ConnectionProblem.unsupported,
            "This script has no validated upstream source, so it cannot be installed from here.",
        )
        return InstallPlan(
            script = script,
            sourceUrl = url,
            // Exactly Flutter's `UpstreamScript.command`: the node fetches the
            // reviewed raw source once and runs it, and no scraped shell text
            // from the catalog is ever interpreted.
            command = buildString {
                if (script.preferDebian) append("var_os='debian' ")
                append("bash -c 'script=\$(curl -fsSL -- \"")
                append(url)
                append("\") || exit \$?; bash -c \"\$script\"'")
            },
        )
    }

    companion object {
        val RefreshInterval: Duration = 3.days
        const val UnreadableWarning =
            "The saved catalog is unreadable or from a newer app. It was preserved; fresh results will stay in memory."
    }
}
