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
 * Connection-owned, opt-in thresholds. Values are percentages, not rates.
 * The alert engine is not part of this build, but the thresholds and the
 * confirm/cooldown rules are stored so they cannot drift from Flutter's model.
 */
data class HealthPolicy(
    val storagePressure: Boolean = false,
    val resourcePressure: Boolean = false,
    val storagePercent: Int = DefaultPercent,
    val cpuPercent: Int = DefaultPercent,
    val memoryPercent: Int = DefaultPercent,
    val samples: Int = DefaultSamples,
    val cooldownMinutes: Int = DefaultCooldown,
) {
    fun normalised(): HealthPolicy = copy(
        storagePercent = storagePercent.valid(PercentOptions),
        cpuPercent = cpuPercent.valid(PercentOptions),
        memoryPercent = memoryPercent.valid(PercentOptions),
        samples = samples.valid(SampleOptions),
        cooldownMinutes = cooldownMinutes.valid(CooldownOptions),
    )

    private fun Int.valid(options: List<Int>): Int =
        if (this in options) this else defaultFor(options)

    private fun defaultFor(options: List<Int>): Int = when (options) {
        PercentOptions -> DefaultPercent
        SampleOptions -> DefaultSamples
        CooldownOptions -> DefaultCooldown
        else -> options.first()
    }

    companion object {
        const val DefaultPercent = 90
        const val DefaultSamples = 3
        const val DefaultCooldown = 15
        val PercentOptions = listOf(80, 90, 95)
        val SampleOptions = listOf(2, 3, 5)
        val CooldownOptions = listOf(15, 30, 60)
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

    companion object {
        const val DefaultQuietStart = 22 * 60
        const val DefaultQuietEnd = 7 * 60
        const val DefaultRetentionDays = 30
        const val LastMinuteOfDay = 23 * 60 + 59
        val RetentionOptions = listOf(7, 30, 90)
        val Default = NotificationPreferences()
    }
}
