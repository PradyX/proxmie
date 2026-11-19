package com.prady.proxmie.domain.inventory

import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.time.Instant

/**
 * One guest's own `/status/current` read. The detail screen polls this every
 * two seconds, so it deliberately carries no cached aggregate: it is one small
 * server answer about one guest, not the whole cluster inventory.
 */
data class GuestLiveStatus(
    val target: GuestTarget,
    val status: GuestStatus,
    val metrics: ResourceMetrics,
    val lock: String? = null,
    val readAt: Instant,
)
