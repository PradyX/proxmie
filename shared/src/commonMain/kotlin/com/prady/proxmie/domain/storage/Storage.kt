package com.prady.proxmie.domain.storage

/**
 * A configured storage as seen on one node. Shared mounts are never summed.
 */
data class StorageMount(
    val target: StorageTarget,
    val status: StorageStatus,
    val backend: String? = null,
    val content: Set<String> = emptySet(),
    val shared: Boolean? = null,
    val used: Long? = null,
    val total: Long? = null,
) {
    val supportsBackups: Boolean get() = content.contains("backup")

    val fraction: Double? get() = if (used != null && total != null) used.toDouble() / total else null

    val free: Long?
        get() = if (used != null && total != null && used <= total) total - used else null
}

enum class StorageStatus {
    available,
    unavailable,
    unknown,
}

/** `connectionId` + node + storage name: the identity of one mount. */
data class StorageTarget(
    val connectionId: String,
    val node: String,
    val storage: String,
) {
    val route: String get() = "/home/storage/$node/$storage"

    val valid: Boolean get() = validSegment(node) && validSegment(storage)

    companion object {
        private val SEGMENT = Regex("""^[A-Za-z0-9][A-Za-z0-9_.-]*$""")

        fun validSegment(value: String): Boolean = value.length <= 256 && SEGMENT.matches(value)
    }
}
