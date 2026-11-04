package com.prady.proxmie.domain.storage

import com.prady.proxmie.domain.monitoring.StorageContent
import com.prady.proxmie.domain.monitoring.StorageVolume

/** One node's storage mounts, in the order the storage screen shows them. */
data class StorageNodeGroup(
    val node: String,
    val mounts: List<StorageMount>,
)

/**
 * Shared mounts appear once per node and are never merged: equal `used` values
 * on two nodes can be the same bytes, so summing them would invent capacity.
 */
fun List<StorageMount>.groupedByNode(): List<StorageNodeGroup> =
    groupBy { it.target.node }
        .entries
        .sortedBy { it.key }
        .map { (node, mounts) ->
            StorageNodeGroup(
                node = node,
                mounts = mounts.sortedBy { it.target.storage },
            )
        }

/**
 * Backup rows from a storage content read. A row with no content category is
 * accepted only when its volume path is explicitly under `backup/`; everything
 * else stays out rather than being guessed to be a backup.
 */
fun StorageContent.backupVolumes(): List<StorageVolume> =
    volumes
        .filter { volume ->
            volume.content == "backup" ||
                (volume.content == null && volume.displayName.startsWith("backup/"))
        }
        .sortedWith(
            compareByDescending<StorageVolume> { it.createdAt ?: -1L }
                .thenBy { it.displayName },
        )

/**
 * Total known backup size. Missing sizes make the total Unavailable instead of
 * silently counting them as zero.
 */
fun StorageContent.backupBytes(): Long? {
    val volumes = backupVolumes()
    if (volumes.isEmpty()) return 0L
    if (volumes.any { it.size == null }) return null
    return volumes.sumOf { it.size ?: 0L }
}
