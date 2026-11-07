package com.prady.proxmie.domain.scripts

import kotlin.time.Instant

/** Flutter's `ScriptTarget` labels, in the same order. */
enum class ScriptTarget(val label: String) {
    createLxc("Create LXC"),
    createVm("Create VM"),
    guestAddon("Guest addon"),
    host("Host management"),
    unknown("Unknown target"),
}

/** Flutter's `UpstreamScriptStatus` labels, in the same order. */
enum class UpstreamScriptStatus(val label: String) {
    listed("Listed upstream"),
    development("Development"),
    disabled("Disabled upstream"),
    deleted("Removed upstream"),
    unknown("Unknown status"),
}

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
    val target: ScriptTarget = ScriptTarget.unknown,
    val status: UpstreamScriptStatus = UpstreamScriptStatus.unknown,
    val platforms: List<String> = emptyList(),
    val executesOn: List<String> = emptyList(),
    val architectures: List<String> = emptyList(),
    val iconUrl: String? = null,
    val updated: Instant? = null,
    val privileged: Boolean? = null,
    val updateable: Boolean? = null,
)

/** A catalog read: what upstream listed, and when this copy was taken. */
data class CommunityScriptCatalog(
    val scripts: List<CommunityScript>,
    val categories: List<ScriptCategory>,
    val fetchedAt: Instant,
    val etag: String? = null,
    val lastModified: String? = null,
) {
    /** The script a user picked, resolved by slug so stale ids cannot cross. */
    fun bySlug(slug: String): CommunityScript? = scripts.firstOrNull { it.slug == slug }

    /** A 304 keeps the entries but records the successful revalidation time. */
    fun checkedAt(
        at: Instant,
        etag: String? = null,
        lastModified: String? = null,
    ): CommunityScriptCatalog = copy(
        fetchedAt = at,
        etag = etag ?: this.etag,
        lastModified = lastModified ?: this.lastModified,
    )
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
