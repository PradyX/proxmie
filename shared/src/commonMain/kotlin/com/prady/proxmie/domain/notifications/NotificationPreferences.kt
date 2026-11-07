package com.prady.proxmie.domain.notifications

import kotlin.time.Instant

/** The four alert groups Flutter exposes; muting one never removes history. */
enum class NotificationCategory(val label: String) {
    Connection("Connection"),
    Resources("Resources"),
    PowerActions("Power actions"),
    Backups("Backups"),
}

enum class NotificationSeverity(val label: String) {
    Information("Information"),
    Warning("Warning"),
    Critical("Critical"),
}

/**
 * Why an alert was not admitted. The evaluator keeps a suppressed condition
 * active but unannounced, so ending a break can surface it later.
 */
enum class AlertDecision {
    Allowed,
    CategoryMuted,
    BelowMinimumSeverity,
    Snoozed,
    Maintenance,
    QuietHours,
}

/**
 * Connection-owned, opt-in thresholds. Values are percentages, not rates.
 * The evaluator consumes these rules together with fresh inventory readings.
 *
 * [stateGuests] and [protectedGuests] hold stable kind-ID route identities
 * (`vm-101`, `container-204`), never names: a rename or recreate must not
 * silently move an expectation to another guest.
 */
data class HealthPolicy(
    val storagePressure: Boolean = false,
    val resourcePressure: Boolean = false,
    val storagePercent: Int = DefaultPercent,
    val cpuPercent: Int = DefaultPercent,
    val memoryPercent: Int = DefaultPercent,
    val samples: Int = DefaultSamples,
    val cooldownMinutes: Int = DefaultCooldown,
    val stateGuests: Set<String> = emptySet(),
    val protectedGuests: Set<String> = emptySet(),
    val backupAgeDays: Int = DefaultBackupAgeDays,
) {
    fun normalised(): HealthPolicy = copy(
        storagePercent = storagePercent.valid(PercentOptions),
        cpuPercent = cpuPercent.valid(PercentOptions),
        memoryPercent = memoryPercent.valid(PercentOptions),
        samples = samples.valid(SampleOptions),
        cooldownMinutes = cooldownMinutes.valid(CooldownOptions),
        stateGuests = stateGuests.validGuests(),
        protectedGuests = protectedGuests.validGuests(),
        backupAgeDays = backupAgeDays.valid(BackupAgeOptions),
    )

    private fun Int.valid(options: List<Int>): Int =
        if (this in options) this else defaultFor(options)

    private fun defaultFor(options: List<Int>): Int = when (options) {
        PercentOptions -> DefaultPercent
        SampleOptions -> DefaultSamples
        CooldownOptions -> DefaultCooldown
        BackupAgeOptions -> DefaultBackupAgeDays
        else -> options.first()
    }

    private fun Set<String>.validGuests(): Set<String> = asSequence()
        .filter { GuestRoute.matches(it) }
        .take(MaxGuests)
        .toSet()

    /** Mirrors the store's closed vocabulary for a guest route identity. */
    object GuestRoute {
        private val Shape = Regex("""^(vm|container)-[1-9][0-9]{0,8}$""")

        fun matches(value: String): Boolean = Shape.matches(value)
    }

    companion object {
        const val DefaultPercent = 90
        const val DefaultSamples = 3
        const val DefaultCooldown = 15
        const val DefaultBackupAgeDays = 1
        const val MaxGuests = 64
        val PercentOptions = listOf(80, 90, 95)
        val SampleOptions = listOf(2, 3, 5)
        val CooldownOptions = listOf(15, 30, 60)
        val BackupAgeOptions = listOf(1, 3, 7)
    }
}

/**
 * One saved server's alert choices. This is deliberately local: it is stored
 * on this device under the connection id and is never sent to Proxmox.
 */
data class NotificationPreferences(
    val mutedCategories: Set<NotificationCategory> = emptySet(),
    val minimumSeverity: NotificationSeverity = NotificationSeverity.Warning,
    val backupResults: Boolean = false,
    val snoozedUntil: Instant? = null,
    val maintenanceUntil: Instant? = null,
    val quietHours: Boolean = false,
    val quietStartMinutes: Int = DefaultQuietStart,
    val quietEndMinutes: Int = DefaultQuietEnd,
    val criticalBypass: Boolean = false,
    val retentionDays: Int = DefaultRetentionDays,
    val health: HealthPolicy = HealthPolicy(),
) {
    fun normalised(): NotificationPreferences = copy(
        quietStartMinutes = quietStartMinutes.coerceIn(0, LastMinuteOfDay),
        quietEndMinutes = quietEndMinutes.coerceIn(0, LastMinuteOfDay),
        retentionDays = if (retentionDays in RetentionOptions) retentionDays else DefaultRetentionDays,
        health = health.normalised(),
    )

    /**
     * Decision order mirrors Flutter: category mute, severity floor, critical
     * bypass, maintenance, snooze and finally quiet hours. A successful backup
     * is the one result allowed through the severity floor by its own switch.
     */
    fun decide(
        category: NotificationCategory,
        severity: NotificationSeverity,
        now: Instant,
        minuteOfDay: Int,
        successfulBackup: Boolean = false,
    ): AlertDecision {
        if (category in mutedCategories) return AlertDecision.CategoryMuted
        val admitted = severity.ordinal >= minimumSeverity.ordinal ||
            (successfulBackup && backupResults)
        if (!admitted) return AlertDecision.BelowMinimumSeverity
        if (severity == NotificationSeverity.Critical && criticalBypass) {
            return AlertDecision.Allowed
        }
        maintenanceUntil?.let { if (now < it) return AlertDecision.Maintenance }
        snoozedUntil?.let { if (now < it) return AlertDecision.Snoozed }
        if (quietHours && inQuietHours(minuteOfDay)) return AlertDecision.QuietHours
        return AlertDecision.Allowed
    }

    /** Start is inclusive and end exclusive; a range may wrap over midnight. */
    fun inQuietHours(minuteOfDay: Int): Boolean {
        val minute = minuteOfDay.coerceIn(0, LastMinuteOfDay)
        val start = quietStartMinutes.coerceIn(0, LastMinuteOfDay)
        val end = quietEndMinutes.coerceIn(0, LastMinuteOfDay)
        return if (start < end) {
            minute >= start && minute < end
        } else {
            minute >= start || minute < end
        }
    }

    companion object {
        const val DefaultQuietStart = 22 * 60
        const val DefaultQuietEnd = 7 * 60
        const val DefaultRetentionDays = 30
        const val LastMinuteOfDay = 23 * 60 + 59
        val RetentionOptions = listOf(7, 30, 90)
        val Default = NotificationPreferences()
    }
}
