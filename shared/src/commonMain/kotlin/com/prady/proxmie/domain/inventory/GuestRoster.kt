package com.prady.proxmie.domain.inventory

import com.prady.proxmie.domain.companion.GuestKind

/**
 * The roster's visible slice, 1:1 with Flutter's inventory filter bar: a text
 * query, one guest kind, one state, and templates hidden unless asked for.
 */
data class GuestRosterFilter(
    val query: String = "",
    val kind: GuestKind? = null,
    val status: GuestStatus? = null,
    val includeTemplates: Boolean = false,
    val templatesOnly: Boolean = false,
    val tags: Set<String> = emptySet(),
) {
    /** True when the list is narrower than the server's full inventory. */
    val active: Boolean
        get() = query.isNotBlank() || kind != null || status != null ||
            includeTemplates || templatesOnly || tags.isNotEmpty()

    /** The saved-preset dimension this live filter currently represents. */
    val state: GuestStateFilter
        get() = when {
            templatesOnly -> GuestStateFilter.templates
            status == GuestStatus.running -> GuestStateFilter.running
            status == GuestStatus.stopped -> GuestStateFilter.stopped
            status == GuestStatus.unknown -> GuestStateFilter.unknown
            else -> GuestStateFilter.all
        }

    /** Applies a preset's state, leaving search text (never saved) alone. */
    fun withState(state: GuestStateFilter): GuestRosterFilter = when (state) {
        GuestStateFilter.all ->
            copy(status = null, includeTemplates = false, templatesOnly = false)
        GuestStateFilter.running ->
            copy(status = GuestStatus.running, includeTemplates = false, templatesOnly = false)
        GuestStateFilter.stopped ->
            copy(status = GuestStatus.stopped, includeTemplates = false, templatesOnly = false)
        GuestStateFilter.unknown ->
            copy(status = GuestStatus.unknown, includeTemplates = false, templatesOnly = false)
        GuestStateFilter.templates ->
            copy(status = null, includeTemplates = true, templatesOnly = true)
    }

    /** Toggles one Proxmox tag; tags combine with each other as an OR. */
    fun withTag(tag: String): GuestRosterFilter = copy(
        tags = if (tag in tags) tags - tag else tags + tag,
    )

    /** Clears the type, state and tag dimensions, leaving search text alone. */
    fun clearedFilters(): GuestRosterFilter = copy(
        kind = null,
        status = null,
        includeTemplates = false,
        templatesOnly = false,
        tags = emptySet(),
    )
}

/**
 * Applies [filter] in the order the chips are shown. A guest matches the query
 * on its name, node, id or any tag, so "192" and "docker" both find a row.
 * Templates stay out by default: they are not guests anyone can start.
 */
fun List<LiveGuest>.applyRosterFilter(filter: GuestRosterFilter): List<LiveGuest> {
    val needle = filter.query.trim()
    val tagNeedles = filter.tags.map { it.lowercase() }
    return filter { guest ->
        (
            if (filter.templatesOnly) {
                guest.template
            } else {
                filter.includeTemplates || !guest.template
            }
        ) &&
            (filter.kind == null || guest.kind == filter.kind) &&
            (filter.status == null || guest.status == filter.status) &&
            (
                tagNeedles.isEmpty() ||
                    guest.tags.any { tag -> tag.lowercase() in tagNeedles }
            ) &&
            (
                needle.isEmpty() ||
                    guest.name.contains(needle, ignoreCase = true) ||
                    guest.node.contains(needle, ignoreCase = true) ||
                    guest.tags.any { it.contains(needle, ignoreCase = true) } ||
                    guest.id.toString() == needle
                )
    }
}
