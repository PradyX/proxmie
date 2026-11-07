package com.prady.proxmie.domain.storage

/**
 * One scheduled job that may cover this guest, with the reference's exact
 * explanation. A job covering a guest is not proof that a backup exists.
 */
data class GuestBackupCoverage(
    val jobId: String,
    val enabled: Boolean,
    val schedule: String,
    val storage: String,
    val reason: String,
)

/**
 * Port of Flutter's coverage list in `guest_backups_panel.dart`: explicit and
 * all-guest jobs are certain coverage; a pool job is listed as unproven unless
 * its exclusions name this guest, because current pool membership is not read.
 */
fun List<BackupJob>.coverageForGuest(guestId: Long): List<GuestBackupCoverage> {
    if (guestId < Int.MIN_VALUE || guestId > Int.MAX_VALUE) return emptyList()
    val id = guestId.toInt()
    return buildList {
        for (job in this@coverageForGuest) {
            if (job.covers(id)) {
                add(
                    GuestBackupCoverage(
                        jobId = job.id,
                        enabled = job.enabled,
                        schedule = job.schedule,
                        storage = job.storage,
                        reason = when (job.selection) {
                            JobSelection.explicit -> "This VM or LXC is listed by ID"
                            JobSelection.all ->
                                "This job covers all guests, minus its listed exclusions"
                            JobSelection.pool ->
                                "Selected by pool ${job.pool ?: "—"}; membership can change"
                        },
                    ),
                )
            }
        }
        // A pool-selected job may include this guest, but its dynamic membership
        // cannot be flattened into a fixed answer here.
        for (job in this@coverageForGuest) {
            if (job.selection == JobSelection.pool && !job.excludes.contains(id)) {
                add(
                    GuestBackupCoverage(
                        jobId = job.id,
                        enabled = job.enabled,
                        schedule = job.schedule,
                        storage = job.storage,
                        reason = "Selected by pool ${job.pool ?: "—"}; whether this VM or LXC " +
                            "is currently a member is not proven by this read",
                    ),
                )
            }
        }
    }
}
