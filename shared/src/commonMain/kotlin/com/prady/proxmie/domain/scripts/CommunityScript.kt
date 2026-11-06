package com.prady.proxmie.domain.scripts

import kotlin.time.Instant

/** One upstream category, kept only as an id plus a display name. */
data class ScriptCategory(
    val id: String,
    val name: String,
    val order: Int = 0,
)

/**
 * Public metadata for one Community Scripts entry. Only the metadata and the
 * validated source URL are kept: scraped shell text is never stored or
 * executed, matching the Flutter catalog's provenance rule.
 */
data class CommunityScript(
    val id: String,
    val slug: String,
    val name: String,
    val description: String,
    val categories: List<String>,
    val sourceUrl: String?,
    /** The catalog entry explicitly prefers Debian, as Flutter's `preferDebian`. */
    val preferDebian: Boolean = false,
)

/** A catalog read: what upstream listed, and when this copy was taken. */
data class CommunityScriptCatalog(
    val scripts: List<CommunityScript>,
    val categories: List<ScriptCategory>,
    val fetchedAt: Instant,
) {
    /** The script a user picked, resolved by slug so stale ids cannot cross. */
    fun bySlug(slug: String): CommunityScript? = scripts.firstOrNull { it.slug == slug }
}

/**
 * An install request: the source the node will fetch and the exact command to
 * run there. The command is rebuilt from the validated source, never from the
 * page's own text.
 */
data class InstallPlan(
    val script: CommunityScript,
    val sourceUrl: String,
    val command: String,
)
