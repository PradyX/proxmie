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
) {
    /** True when the list is narrower than the server's full inventory. */
    val active: Boolean
        get() = query.isNotBlank() || kind != null || status != null || includeTemplates
}

/**
 * Applies [filter] in the order the chips are shown. A guest matches the query
 * on its name, node, id or any tag, so "192" and "docker" both find a row.
 * Templates stay out by default: they are not guests anyone can start.
 */
fun List<LiveGuest>.applyRosterFilter(filter: GuestRosterFilter): List<LiveGuest> {
    val needle = filter.query.trim()
    return filter { guest ->
        (filter.includeTemplates || !guest.template) &&
            (filter.kind == null || guest.kind == filter.kind) &&
            (filter.status == null || guest.status == filter.status) &&
            (
                needle.isEmpty() ||
                    guest.name.contains(needle, ignoreCase = true) ||
                    guest.node.contains(needle, ignoreCase = true) ||
                    guest.tags.any { it.contains(needle, ignoreCase = true) } ||
                    guest.id.toString() == needle
                )
    }
}
