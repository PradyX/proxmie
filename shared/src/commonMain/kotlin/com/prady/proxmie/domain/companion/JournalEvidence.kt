package com.prady.proxmie.domain.companion

import kotlin.time.Instant

/**
 * The last bounded journal read for one node, 1:1 with what Flutter's
 * app-wide `nodeJournalProvider` exposes to the brief: one node at a time,
 * findings already grouped, and `monitored` true only when the endpoint
 * actually answered. A missing read is not monitored, never zero errors.
 */
data class JournalEvidence(
    val connectionId: String,
    val node: String,
    val monitored: Boolean,
    val permissionChecked: Boolean,
    val findings: Int,
    val checkedAt: Instant?,
) {
    fun toBriefSource(): BriefJournalSource = BriefJournalSource(
        node = node,
        monitored = monitored,
        findings = findings,
        permissionChecked = permissionChecked,
        checkedAt = checkedAt,
    )
}

/** A read without a connection or node cannot be attributed, so it stays out. */
fun journalEvidenceOf(
    connectionId: String?,
    node: String,
    monitored: Boolean,
    permissionChecked: Boolean,
    findings: Int,
    checkedAt: Instant?,
): JournalEvidence? {
    val id = connectionId ?: return null
    if (node.isEmpty()) return null
    return JournalEvidence(
        connectionId = id,
        node = node,
        monitored = monitored,
        permissionChecked = permissionChecked,
        findings = findings,
        checkedAt = checkedAt,
    )
}
