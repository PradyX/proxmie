package com.prady.proxmie.data.scripts

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.scripts.CommunityScriptCatalog
import com.prady.proxmie.domain.scripts.InstallPlan
import kotlin.time.Instant

/** One fetched copy of the public catalog page. */
data class CatalogPage(
    val body: String?,
    val etag: String? = null,
)

/**
 * The public catalog page. Deliberately a separate seam from the Proxmox
 * transport: this source never sees a server address, a ticket or a fingerprint.
 */
fun interface CatalogPageSource {
    suspend fun page(etag: String?): CatalogPage
}

/**
 * Lists and stages Community Scripts.
 *
 * Listing is a read of a public page. Staging an install only produces the
 * command and its validated source; running it needs the node shell, which
 * belongs to the console work (Phase 3 item 5) and is not faked here.
 */
class CommunityScriptsRepository(
    private val source: CatalogPageSource,
    private val now: () -> Instant = ::nowInstant,
) {
    /** Fetches and parses the upstream catalog. A missing body is an error. */
    suspend fun refresh(): CommunityScriptCatalog {
        val page = source.page(null)
        val body = page.body ?: throw ConnectionFailure(
            ConnectionProblem.response,
            "The catalog did not answer with a page. Your last usable catalog is still available.",
        )
        return CommunityScriptsParser.parse(body, now())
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
}
