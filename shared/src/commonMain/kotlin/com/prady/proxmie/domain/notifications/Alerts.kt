package com.prady.proxmie.domain.notifications

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Stable alert kinds, carrying the category and severity preferences act on. */
enum class AlertCode(
    val category: NotificationCategory,
    val severity: NotificationSeverity,
    val title: String,
) {
    ConnectionIssue(NotificationCategory.Connection, NotificationSeverity.Warning, "Connection needs attention"),
    ConnectionSignIn(NotificationCategory.Connection, NotificationSeverity.Warning, "Sign-in is needed"),
    CertificateReview(NotificationCategory.Connection, NotificationSeverity.Critical, "Review the server certificate"),
    InventoryUnavailable(NotificationCategory.Resources, NotificationSeverity.Warning, "Cluster readings are unavailable"),
    NodeOffline(NotificationCategory.Resources, NotificationSeverity.Warning, "A node is offline"),
    StoragePressure(NotificationCategory.Resources, NotificationSeverity.Warning, "Storage is running low"),
    CpuPressure(NotificationCategory.Resources, NotificationSeverity.Warning, "CPU pressure"),
    MemoryPressure(NotificationCategory.Resources, NotificationSeverity.Warning, "Memory pressure"),
    BackupSucceeded(NotificationCategory.Backups, NotificationSeverity.Information, "Backup succeeded"),
    BackupFailed(NotificationCategory.Backups, NotificationSeverity.Warning, "Backup needs attention"),
    BackupUncertain(NotificationCategory.Backups, NotificationSeverity.Critical, "Backup result is uncertain"),
    BackupStarted(NotificationCategory.Backups, NotificationSeverity.Information, "Backup first observed running"),
    BackupWarning(NotificationCategory.Backups, NotificationSeverity.Warning, "Backup finished with warnings"),
    BackupUnknown(NotificationCategory.Backups, NotificationSeverity.Warning, "Backup outcome is unknown"),
    BackupCoverageUnknown(NotificationCategory.Backups, NotificationSeverity.Warning, "Backup history coverage is unknown"),
    PowerActionFailed(NotificationCategory.PowerActions, NotificationSeverity.Warning, "Power action failed"),
    PowerActionUncertain(NotificationCategory.PowerActions, NotificationSeverity.Critical, "Power action needs review"),
}

/**
 * One observation from the live path. Conditions are current state (a node is
 * offline, the server is disconnected), thresholds are numeric pressure
 * readings, and occurrences are already-finished receipts such as a backup.
 */
sealed interface AlertObservation {
    val key: String
    val code: AlertCode
    val subject: String
    val detail: String
    val observedAt: Instant

    data class Condition(
        override val key: String,
        override val code: AlertCode,
        override val subject: String,
        override val detail: String,
        override val observedAt: Instant,
        val active: Boolean = true,
    ) : AlertObservation

    data class Threshold(
        override val key: String,
        override val code: AlertCode,
        override val subject: String,
        override val detail: String,
        override val observedAt: Instant,
        val valuePercent: Double,
        val thresholdPercent: Int,
    ) : AlertObservation

    data class Occurrence(
        override val key: String,
        override val code: AlertCode,
        override val subject: String,
        override val detail: String,
        override val observedAt: Instant,
    ) : AlertObservation
}

data class Alert(
    val id: String,
    val key: String,
    val code: AlertCode,
    val subject: String,
    val detail: String,
    val at: Instant,
    val resolvedAt: Instant? = null,
) {
    val active: Boolean get() = resolvedAt == null
}

/**
 * The evaluator's per-condition memory: confirmation streak, whether the
 * condition is active, whether this episode was announced, and the last time
 * an alert was actually admitted (used only for the repeat cooldown).
 */
data class AlertWatch(
    val key: String,
    val code: AlertCode? = null,
    val active: Boolean = false,
    val streak: Int = 0,
    val lastObservedAt: Instant? = null,
    val activeSince: Instant? = null,
    val announced: Boolean = false,
    val alertId: String? = null,
    val lastAlertAt: Instant? = null,
)

data class AlertState(
    val watches: Map<String, AlertWatch> = emptyMap(),
    val alerts: List<Alert> = emptyList(),
)

data class SuppressedAlert(
    val key: String,
    val code: AlertCode,
    val decision: AlertDecision,
)

data class AlertEvaluation(
    val state: AlertState,
    val suppressed: List<SuppressedAlert> = emptyList(),
) {
    val alerts: List<Alert> get() = state.alerts
}

/**
 * Pure decision layer for the notifications screen.
 *
 * A threshold condition is only announced after [NotificationPreferences.HealthPolicy.samples]
 * consecutive fresh readings at or above the threshold. Once active it stays
 * active until the reading falls strictly below threshold - 10, so a value
 * hovering at the threshold does not flap. Suppressed conditions remain active
 * but unannounced; when a snooze, maintenance window or quiet period ends they
 * can still be admitted on the next evaluation. Cooldown only applies to a new
 * episode, never to an alert already on screen.
 */
class AlertEvaluator(
    private val sampleWindow: Duration = 3.minutes,
    private val maxAlerts: Int = 200,
) {
    fun evaluate(
        preferences: NotificationPreferences,
        observations: List<AlertObservation>,
        previous: AlertState,
        now: Instant,
        minuteOfDay: Int,
        resolveMissing: Boolean,
    ): AlertEvaluation {
        val prefs = preferences.normalised()
        val watches = previous.watches.toMutableMap()
        val alerts = previous.alerts.associateBy { it.id }.toMutableMap()
        val suppressed = mutableListOf<SuppressedAlert>()

        // Deterministic input: duplicate keys resolve to the latest observation.
        val byKey = LinkedHashMap<String, AlertObservation>()
        observations
            .sortedWith(compareBy({ it.key }, { it.observedAt }))
            .forEach { byKey[it.key] = it }

        if (resolveMissing) {
            watches.values.toList().forEach { watch ->
                if (watch.key !in byKey) {
                    resolve(watch, alerts, now)
                    watches[watch.key] = reset(watch, watch.lastObservedAt)
                }
            }
        }

        byKey.values.forEach { observation ->
            when (observation) {
                is AlertObservation.Occurrence -> {
                    val id = "event:${observation.key}"
                    if (alerts[id] == null) {
                        val decision = decide(prefs, observation.code, now, minuteOfDay)
                        if (decision != AlertDecision.Allowed) {
                            suppressed += SuppressedAlert(observation.key, observation.code, decision)
                        } else {
                            alerts[id] = Alert(
                                id = id,
                                key = observation.key,
                                code = observation.code,
                                subject = observation.subject,
                                detail = observation.detail,
                                at = observation.observedAt,
                                resolvedAt = observation.observedAt,
                            )
                        }
                    }
                }

                is AlertObservation.Condition -> {
                    var watch = watches[observation.key]
                        ?: AlertWatch(key = observation.key)
                    if (!observation.active) {
                        resolve(watch, alerts, now)
                        watches[watch.key] = reset(watch, observation.observedAt)
                        return@forEach
                    }
                    if (watch.active && watch.code != null && watch.code != observation.code) {
                        resolve(watch, alerts, now)
                        watch = reset(watch, watch.lastObservedAt)
                    }
                    watch = if (watch.active) {
                        touchActive(
                            watch, observation, prefs, now, minuteOfDay, alerts, suppressed,
                        )
                    } else {
                        activate(watch, observation, prefs, now, minuteOfDay, alerts, suppressed)
                    }
                    watches[watch.key] = watch
                }

                is AlertObservation.Threshold -> {
                    var watch = watches[observation.key]
                        ?: AlertWatch(key = observation.key)
                    val pressure = observation.valuePercent >= observation.thresholdPercent
                    val recovered = observation.valuePercent < observation.thresholdPercent - HysteresisPoints

                    if (watch.active && recovered) {
                        resolve(watch, alerts, now)
                        watches[watch.key] = reset(watch, observation.observedAt)
                        return@forEach
                    }
                    if (watch.active) {
                        // Values between threshold - 10 and the threshold keep the
                        // current episode alive; only a clear recovery ends it.
                        watches[watch.key] = touchActive(
                            watch, observation, prefs, now, minuteOfDay, alerts, suppressed,
                        )
                        return@forEach
                    }
                    if (!pressure) {
                        watches[watch.key] = reset(watch, observation.observedAt)
                        return@forEach
                    }

                    val sameRead = watch.lastObservedAt == observation.observedAt
                    val gap = watch.lastObservedAt?.let { observation.observedAt - it }
                    val consecutive = gap != null && gap > Duration.ZERO && gap <= sampleWindow
                    val streak = when {
                        sameRead -> watch.streak
                        consecutive -> watch.streak + 1
                        else -> 1
                    }
                    watch = watch.copy(
                        streak = streak,
                        lastObservedAt = observation.observedAt,
                    )
                    if (streak >= prefs.health.samples) {
                        watch = activate(watch, observation, prefs, now, minuteOfDay, alerts, suppressed)
                    }
                    watches[watch.key] = watch
                }
            }
        }

        val cutoff = now - prefs.retentionDays.days
        val retained = alerts.values
            .filter { alert -> alert.resolvedAt?.let { it >= cutoff } ?: true }
            .sortedWith(
                compareByDescending<Alert> { it.active }
                    .thenByDescending { it.resolvedAt ?: it.at }
                    .thenByDescending { it.at }
                    .thenBy { it.id },
            )
            .take(maxAlerts)

        return AlertEvaluation(
            state = AlertState(watches = watches, alerts = retained),
            suppressed = suppressed,
        )
    }

    private fun activate(
        watch: AlertWatch,
        observation: AlertObservation,
        preferences: NotificationPreferences,
        now: Instant,
        minuteOfDay: Int,
        alerts: MutableMap<String, Alert>,
        suppressed: MutableList<SuppressedAlert>,
    ): AlertWatch {
        var active = watch.copy(
            code = observation.code,
            active = true,
            streak = 0,
            activeSince = now,
            announced = false,
            alertId = null,
            lastObservedAt = observation.observedAt,
        )
        val decision = decide(preferences, observation.code, now, minuteOfDay)
        if (decision != AlertDecision.Allowed) {
            suppressed += SuppressedAlert(observation.key, observation.code, decision)
            return active
        }
        val cooldown = preferences.health.cooldownMinutes.minutes
        if (active.lastAlertAt?.let { now - it < cooldown } == true) return active

        val id = "${observation.key}@${now.toEpochMilliseconds()}"
        alerts[id] = Alert(
            id = id,
            key = observation.key,
            code = observation.code,
            subject = observation.subject,
            detail = observation.detail,
            at = now,
        )
        active = active.copy(
            announced = true,
            alertId = id,
            lastAlertAt = now,
        )
        return active
    }

    /**
     * An active condition whose first admission was suppressed can be admitted
     * later without waiting for a new episode. Once admitted, only detail
     * refreshes happen here.
     */
    private fun touchActive(
        watch: AlertWatch,
        observation: AlertObservation,
        preferences: NotificationPreferences,
        now: Instant,
        minuteOfDay: Int,
        alerts: MutableMap<String, Alert>,
        suppressed: MutableList<SuppressedAlert>,
    ): AlertWatch {
        if (!watch.announced) {
            return activate(watch, observation, preferences, now, minuteOfDay, alerts, suppressed)
        }
        watch.alertId?.let { id ->
            alerts[id]?.let { alert ->
                if (alert.active) {
                    alerts[id] = alert.copy(
                        code = observation.code,
                        subject = observation.subject,
                        detail = observation.detail,
                    )
                }
            }
        }
        return watch.copy(
            code = observation.code,
            lastObservedAt = observation.observedAt,
        )
    }

    private fun decide(
        preferences: NotificationPreferences,
        code: AlertCode,
        now: Instant,
        minuteOfDay: Int,
    ): AlertDecision = preferences.decide(
        category = code.category,
        severity = code.severity,
        now = now,
        minuteOfDay = minuteOfDay,
        successfulBackup = code == AlertCode.BackupSucceeded,
    )

    private fun resolve(watch: AlertWatch, alerts: MutableMap<String, Alert>, now: Instant) {
        val id = watch.alertId ?: return
        alerts[id]?.let { alert ->
            if (alert.active) alerts[id] = alert.copy(resolvedAt = now)
        }
    }

    private fun reset(watch: AlertWatch, observedAt: Instant?): AlertWatch =
        watch.copy(
            code = null,
            active = false,
            streak = 0,
            activeSince = null,
            announced = false,
            alertId = null,
            lastObservedAt = observedAt,
            // Keep lastAlertAt: a new episode inside the cooldown is suppressed.
        )

    private companion object {
        const val HysteresisPoints = 10.0
    }
}
