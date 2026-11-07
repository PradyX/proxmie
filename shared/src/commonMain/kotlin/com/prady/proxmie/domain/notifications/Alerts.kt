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
    StorageAvailable(NotificationCategory.Resources, NotificationSeverity.Information, "Storage reported available"),
    StorageUnavailable(NotificationCategory.Resources, NotificationSeverity.Warning, "Storage reported unavailable"),
    StorageUnknown(NotificationCategory.Resources, NotificationSeverity.Information, "Storage state is unknown"),
    StoragePressure(NotificationCategory.Resources, NotificationSeverity.Warning, "Storage is running low"),
    StorageNormal(NotificationCategory.Resources, NotificationSeverity.Information, "Storage pressure recovered"),
    CpuPressure(NotificationCategory.Resources, NotificationSeverity.Warning, "CPU pressure"),
    CpuNormal(NotificationCategory.Resources, NotificationSeverity.Information, "CPU pressure recovered"),
    MemoryPressure(NotificationCategory.Resources, NotificationSeverity.Warning, "Memory pressure"),
    MemoryNormal(NotificationCategory.Resources, NotificationSeverity.Information, "Memory pressure recovered"),
    MetricUnknown(NotificationCategory.Resources, NotificationSeverity.Information, "Resource metric is unavailable"),
    GuestRunning(NotificationCategory.Resources, NotificationSeverity.Information, "VM/LXC observed running"),
    GuestStopped(NotificationCategory.Resources, NotificationSeverity.Information, "VM/LXC observed stopped"),
    GuestUnknown(NotificationCategory.Resources, NotificationSeverity.Information, "VM/LXC state is unknown"),
    BackupSucceeded(NotificationCategory.Backups, NotificationSeverity.Information, "Backup succeeded"),
    BackupFailed(NotificationCategory.Backups, NotificationSeverity.Warning, "Backup needs attention"),
    BackupUncertain(NotificationCategory.Backups, NotificationSeverity.Critical, "Backup result is uncertain"),
    BackupStarted(NotificationCategory.Backups, NotificationSeverity.Information, "Backup first observed running"),
    BackupWarning(NotificationCategory.Backups, NotificationSeverity.Warning, "Backup finished with warnings"),
    BackupUnknown(NotificationCategory.Backups, NotificationSeverity.Warning, "Backup outcome is unknown"),
    BackupCoverageUnknown(NotificationCategory.Backups, NotificationSeverity.Warning, "Backup history coverage is unknown"),
    BackupOverdue(NotificationCategory.Backups, NotificationSeverity.Warning, "Selected backup expectation is overdue"),
    BackupRecent(NotificationCategory.Backups, NotificationSeverity.Information, "Selected backup expectation has recent evidence"),
    BackupAgeUnknown(NotificationCategory.Backups, NotificationSeverity.Information, "Selected backup coverage is unknown"),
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
        /**
         * The code that means "below the threshold". When set, the evaluator
         * owns the 10-point hysteresis and needs the configured consecutive
         * samples before either direction is announced, matching Flutter.
         */
        val normalCode: AlertCode? = null,
    ) : AlertObservation

    data class Occurrence(
        override val key: String,
        override val code: AlertCode,
        override val subject: String,
        override val detail: String,
        override val observedAt: Instant,
    ) : AlertObservation

    /**
     * One state reading from Flutter's health and backup-age observers. The
     * first sight of a declared [initialCode] only seeds the checkpoint, a
     * changed code must repeat [confirmations] times inside the sample window
     * before it can alert, and a [silent] reading updates the checkpoint and
     * resolves the prior alert without ever announcing anything (a tombstone
     * for a source that is no longer visible).
     */
    data class Health(
        override val key: String,
        override val code: AlertCode,
        override val subject: String,
        override val detail: String,
        override val observedAt: Instant,
        val initialCode: AlertCode? = null,
        val initialEvent: Boolean = false,
        val confirmations: Int = 1,
        val silent: Boolean = false,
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
    /** The unconfirmed reading currently accumulating [streak] samples. */
    val candidate: AlertCode? = null,
    /**
     * True once a health source has a checkpoint. Missing readings leave these
     * watches untouched: an unobserved source is unknown, not recovered.
     */
    val checkpointed: Boolean = false,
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
                // Health and backup-age checkpoints survive an unread tick: a
                // source nobody observed is unknown, never recovered.
                if (watch.key !in byKey && !watch.checkpointed) {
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
                    val normalCode = observation.normalCode
                    if (normalCode != null) {
                        // Flutter chooses the stable code from the prior
                        // checkpoint: a clear recovery needs the full
                        // threshold again, a live episode only drops below
                        // threshold - 10.
                        val limit = if (watch.code == observation.code) {
                            observation.thresholdPercent - HysteresisPoints
                        } else {
                            observation.thresholdPercent.toDouble()
                        }
                        val code = if (observation.valuePercent >= limit) {
                            observation.code
                        } else {
                            normalCode
                        }
                        watches[watch.key] = healthStep(
                            watch = watch,
                            observation = observation,
                            code = code,
                            initialCode = normalCode,
                            initialEvent = true,
                            confirmations = prefs.health.samples,
                            preferences = prefs,
                            now = now,
                            minuteOfDay = minuteOfDay,
                            alerts = alerts,
                            suppressed = suppressed,
                        )
                        return@forEach
                    }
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

                is AlertObservation.Health -> {
                    val watch = watches[observation.key]
                        ?: AlertWatch(key = observation.key)
                    watches[watch.key] = if (observation.silent) {
                        resolve(watch, alerts, now)
                        checkpoint(watch, observation.code, observation.observedAt)
                    } else {
                        healthStep(
                            watch = watch,
                            observation = observation,
                            code = observation.code,
                            initialCode = observation.initialCode,
                            initialEvent = observation.initialEvent,
                            confirmations = observation.confirmations,
                            preferences = prefs,
                            now = now,
                            minuteOfDay = minuteOfDay,
                            alerts = alerts,
                            suppressed = suppressed,
                        )
                    }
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

    /**
     * Flutter's checkpoint transition for health sources. A source's first
     * reading only becomes a checkpoint unless it already differs from the
     * declared initial state; every later code change must be observed
     * [confirmations] times inside the sample window before it is admitted.
     * A live episode resolves when the checkpoint moves to another code.
     */
    private fun healthStep(
        watch: AlertWatch,
        observation: AlertObservation,
        code: AlertCode,
        initialCode: AlertCode?,
        initialEvent: Boolean,
        confirmations: Int,
        preferences: NotificationPreferences,
        now: Instant,
        minuteOfDay: Int,
        alerts: MutableMap<String, Alert>,
        suppressed: MutableList<SuppressedAlert>,
    ): AlertWatch {
        var next = watch.copy(checkpointed = true)
        val seeded = next.lastObservedAt != null || next.code != null
        if (!seeded && (!initialEvent || code == initialCode)) {
            return checkpoint(next, code, observation.observedAt)
        }
        if (next.active && next.code == code) {
            return touchActive(
                next, observation, preferences, now, minuteOfDay, alerts, suppressed, code,
            )
        }
        if (code == next.code) {
            // The stable reading interrupted any candidate: Flutter clears the
            // pending candidate rather than carrying its streak across.
            return next.copy(
                lastObservedAt = observation.observedAt,
                candidate = null,
                streak = 0,
            )
        }

        val needed = confirmations.coerceIn(1, MaxConfirmations)
        if (needed <= 1) {
            if (next.active) resolve(next, alerts, now)
            return activate(
                next, observation, preferences, now, minuteOfDay, alerts, suppressed, code,
            )
        }
        val at = observation.observedAt
        val sameRead = next.lastObservedAt == at
        val sameCandidate = next.candidate == code
        val gap = next.lastObservedAt?.let { at - it }
        val streak = when {
            !sameCandidate -> 1
            sameRead -> next.streak
            gap != null && gap > Duration.ZERO && gap <= sampleWindow -> next.streak + 1
            else -> 1
        }
        next = next.copy(
            candidate = code,
            streak = streak,
            lastObservedAt = at,
        )
        // The checkpoint only moves once the change is confirmed. A single
        // dip under the threshold must not resolve a live pressure episode.
        return if (streak >= needed) {
            if (next.active) resolve(next, alerts, now)
            activate(next, observation, preferences, now, minuteOfDay, alerts, suppressed, code)
        } else {
            next
        }
    }

    /** Seeds or refreshes a checkpoint without announcing anything. */
    private fun checkpoint(watch: AlertWatch, code: AlertCode, observedAt: Instant): AlertWatch =
        watch.copy(
            code = code,
            active = false,
            streak = 0,
            candidate = null,
            activeSince = null,
            announced = false,
            alertId = null,
            lastObservedAt = observedAt,
            checkpointed = true,
            // Keep lastAlertAt so the repeat cooldown still spans a tombstone.
        )

    private fun activate(
        watch: AlertWatch,
        observation: AlertObservation,
        preferences: NotificationPreferences,
        now: Instant,
        minuteOfDay: Int,
        alerts: MutableMap<String, Alert>,
        suppressed: MutableList<SuppressedAlert>,
        code: AlertCode = observation.code,
    ): AlertWatch {
        var active = watch.copy(
            code = code,
            active = true,
            streak = 0,
            candidate = null,
            activeSince = now,
            announced = false,
            alertId = null,
            lastObservedAt = observation.observedAt,
        )
        val decision = decide(preferences, code, now, minuteOfDay)
        if (decision != AlertDecision.Allowed) {
            suppressed += SuppressedAlert(observation.key, code, decision)
            return active
        }
        val cooldown = preferences.health.cooldownMinutes.minutes
        if (active.lastAlertAt?.let { now - it < cooldown } == true) return active

        val id = "${observation.key}@${now.toEpochMilliseconds()}"
        alerts[id] = Alert(
            id = id,
            key = observation.key,
            code = code,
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
        code: AlertCode = observation.code,
    ): AlertWatch {
        if (!watch.announced) {
            return activate(
                watch, observation, preferences, now, minuteOfDay, alerts, suppressed, code,
            )
        }
        watch.alertId?.let { id ->
            alerts[id]?.let { alert ->
                if (alert.active) {
                    alerts[id] = alert.copy(
                        code = code,
                        subject = observation.subject,
                        detail = observation.detail,
                    )
                }
            }
        }
        return watch.copy(
            code = code,
            lastObservedAt = observation.observedAt,
            candidate = null,
            streak = 0,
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
            candidate = null,
            activeSince = null,
            announced = false,
            alertId = null,
            lastObservedAt = observedAt,
            // Keep lastAlertAt: a new episode inside the cooldown is suppressed.
        )

    private companion object {
        const val HysteresisPoints = 10.0
        const val MaxConfirmations = 5
    }
}
