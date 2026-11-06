package com.prady.proxmie.domain.changes

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import kotlin.time.Instant

/** One template or ISO volume visible to this sign-in on one mount. */
data class MediaVolume(
    val volid: String,
    val node: String,
    val storage: String,
    val content: String,
    val size: Long? = null,
    val format: String? = null,
) {
    val label: String get() = if ('/' in volid) volid.substringAfterLast('/') else volid
}

/** A bridge or SDN vnet that can carry a guest NIC. */
data class NodeLink(
    val iface: String,
    val type: String,
    val active: Boolean,
)

/**
 * Bounded per-node discovery for the creation wizard, 1:1 with Flutter's
 * `NodeDiscovery`. Inactive links stay as facts but are never offered.
 */
data class NodeDiscovery(
    val node: String,
    val templates: List<MediaVolume>,
    val isos: List<MediaVolume>,
    val links: List<NodeLink>,
    val checkedAt: Instant,
    val failedReads: Int = 0,
) {
    val partial: Boolean get() = failedReads > 0
    val bridges: List<String>
        get() = links.filter { it.active }.map { it.iface }
}

/** A discovered cluster-wide suggestion. Never treated as a reservation. */
data class NextIdSuggestion(
    val suggested: Long,
    val confirmedFree: Boolean,
    val sourceUrl: String,
    val checkedAt: Instant,
)

/** The two independent discovery results the wizard needs. */
data class NodeDiscoveryResult(
    val discovery: NodeDiscovery,
    val nextId: NextIdSuggestion,
)

/**
 * The current picker values. A non-null/non-blank value is always the user's
 * explicit choice; discovery only fills the blanks. That makes precedence a
 * pure, testable rule instead of a property of Compose recomposition order.
 */
data class ProvisionPickerChoices(
    val vmid: String = "",
    val media: String? = null,
    val storage: String? = null,
    val bridge: String? = null,
)

/**
 * Fills only the fields the operator has not chosen. A node switch starts from
 * blank choices, so the new node's discoveries become the new suggestions.
 */
fun deduceProvisionChoices(
    current: ProvisionPickerChoices,
    suggestedId: Long?,
    mediaOptions: List<String>,
    storageOptions: List<String>,
    bridgeOptions: List<String>,
): ProvisionPickerChoices = ProvisionPickerChoices(
    vmid = current.vmid.takeIf { it.isNotBlank() }
        ?: suggestedId?.toString().orEmpty(),
    media = current.media?.takeIf { it.isNotBlank() } ?: mediaOptions.firstOrNull(),
    storage = current.storage?.takeIf { it.isNotBlank() } ?: storageOptions.firstOrNull(),
    bridge = current.bridge?.takeIf { it.isNotBlank() } ?: bridgeOptions.firstOrNull(),
)

/** Storage mounts that can hold an LXC root disk or a VM disk. */
fun provisionStorageMounts(kind: GuestKind, mounts: List<StorageMount>): List<StorageMount> =
    mounts.filter { mount ->
        mount.status == StorageStatus.available &&
            (if (kind == GuestKind.container) {
                "rootdir" in mount.content
            } else {
                "images" in mount.content
            })
    }
