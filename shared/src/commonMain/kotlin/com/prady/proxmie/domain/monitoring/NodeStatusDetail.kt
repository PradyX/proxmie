package com.prady.proxmie.domain.monitoring

/**
 * What `/nodes/{node}/status` reports for one node. Every field is optional
 * because a partially healthy node still tells the user something; a missing
 * value stays `null` and is never rendered as zero.
 */
data class NodeStatusDetail(
    val node: String,
    val uptimeSeconds: Long? = null,
    val cpu: Double? = null,
    val cpus: Long? = null,
    val memoryUsed: Long? = null,
    val memoryTotal: Long? = null,
    val swapUsed: Long? = null,
    val swapTotal: Long? = null,
    val rootUsed: Long? = null,
    val rootTotal: Long? = null,
    val loadAverage: List<Double> = emptyList(),
    val kernelVersion: String? = null,
    val pveVersion: String? = null,
    val skippedFields: Int = 0,
) {
    val memoryFraction: Double?
        get() = if (memoryUsed != null && memoryTotal != null && memoryTotal > 0) {
            memoryUsed.toDouble() / memoryTotal
        } else {
            null
        }

    val partial: Boolean get() = skippedFields > 0
}

/** One file or volume inside a storage mount. */
data class StorageVolume(
    val volumeId: String,
    val node: String,
    val storage: String,
    val guestId: Long? = null,
    val size: Long? = null,
    val format: String? = null,
    val content: String? = null,
    val createdAt: Long? = null,
    val approximateSize: Long? = null,
    val protected: Boolean? = null,
) {
    /** `local:backup/vzdump-qemu-100.vma.zst` → `backup/vzdump-qemu-100.vma.zst`. */
    val displayName: String
        get() = volumeId.substringAfter(':', volumeId)
}

data class StorageContent(
    val node: String,
    val storage: String,
    val volumes: List<StorageVolume> = emptyList(),
    val skippedRows: Int = 0,
) {
    val partial: Boolean get() = skippedRows > 0

    val totalSize: Long get() = volumes.sumOf { it.size ?: 0L }
}