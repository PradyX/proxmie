package com.prady.proxmie.domain.changes

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import kotlin.time.Instant

/**
 * A snapshot name Proxmox accepts: it must start with a letter, may not be one
 * of the two reserved names, and is capped at 40 characters.
 */
fun validSnapshotName(name: String): Boolean =
    name != "current" &&
        name != "vzdump" &&
        Regex("^[A-Za-z][A-Za-z0-9_-]{0,39}$").matches(name)

val snapshotInvalid = ConnectionFailure(
    ConnectionProblem.response,
    "Snapshot information changed or is incomplete. Refresh the guest and review it again.",
)

data class GuestSnapshot(
    val name: String,
    val description: String,
    val createdAt: Instant?,
    val ready: Boolean,
    val includesMemory: Boolean,
)

/** Snapshot list plus whether this server/guest can take new snapshots at all. */
data class GuestSnapshots(
    val entries: List<GuestSnapshot>,
    val canCreate: Boolean,
) {
    companion object {
        private val CONTROL = Regex("""[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]""")

        /**
         * 1:1 with Flutter's `GuestSnapshots.parse`: `current` is the live state,
         * not a snapshot; names must be unique and valid; a malformed row fails
         * the whole read rather than showing a snapshot that cannot be rolled
         * back to.
         */
        fun parse(value: Any?): GuestSnapshots {
            val map = value as? Map<*, *> ?: throw snapshotInvalid
            val rows = map["snapshots"] as? List<*> ?: throw snapshotInvalid
            val feature = map["feature"] as? Map<*, *> ?: throw snapshotInvalid
            val entries = mutableListOf<GuestSnapshot>()
            val seen = mutableSetOf<String>()
            rows.forEach { row ->
                val snapshot = row as? Map<*, *> ?: throw snapshotInvalid
                val name = snapshot["name"] as? String ?: throw snapshotInvalid
                if (name == "current") return@forEach
                if (!validSnapshotName(name) || !seen.add(name)) throw snapshotInvalid
                val description = snapshot["description"] ?: ""
                if (description !is String ||
                    description.length > 4096 ||
                    CONTROL.containsMatchIn(description)
                ) {
                    throw snapshotInvalid
                }
                val seconds = (snapshot["snaptime"] as? Number)?.toDouble()
                val createdAt = seconds
                    ?.takeIf { it.isFinite() && it > 0 && it < 253402300799.0 }
                    ?.let { Instant.fromEpochSeconds(it.toLong()) }
                entries.add(
                    GuestSnapshot(
                        name = name,
                        description = description,
                        createdAt = createdAt,
                        ready = snapshot["snapstate"] == null,
                        includesMemory = snapshot["vmstate"] == 1 ||
                            snapshot["vmstate"] == true,
                    ),
                )
            }
            val hasFeature = feature["hasFeature"]
            return GuestSnapshots(
                entries = entries.sortedByDescending { it.name },
                canCreate = hasFeature == 1 || hasFeature == true,
            )
        }
    }
}
