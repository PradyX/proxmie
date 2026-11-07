package com.prady.proxmie.data.notifications

import com.prady.proxmie.core.common.DispatcherProvider
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.companion.BackupEvidenceSource
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.data.inventory.InventorySource
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.notifications.AlertBackgroundReport
import com.prady.proxmie.domain.notifications.AlertBackgroundReportOutcome
import com.prady.proxmie.domain.notifications.AlertNotificationDelivery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Instant

enum class AlertBackgroundOutcome {
    /** Background monitoring was off; no credential was read and no report was written. */
    Skipped,

    /** The saved server and its backup evidence were read. */
    Checked,

    /** The server was read but backup visibility was incomplete. */
    Partial,

    /** The server could not be reached from this device. */
    Unreachable,

    /** The saved server needs sign-in or its identity changed. */
    SignIn,

    /** Delivery settings, alert history or the check status could not be read. */
    Settings,

    /** The check did not finish inside its bounded wait. */
    Failed,
    ;

    fun reportOutcome(): AlertBackgroundReportOutcome? = when (this) {
        Skipped -> null
        Checked -> AlertBackgroundReportOutcome.Checked
        Partial -> AlertBackgroundReportOutcome.Partial
        Unreachable -> AlertBackgroundReportOutcome.Unreachable
        SignIn -> AlertBackgroundReportOutcome.SignIn
        Settings -> AlertBackgroundReportOutcome.Settings
        Failed -> AlertBackgroundReportOutcome.Failed
    }
}

/**
 * One unattended, read-only check. It is the KMM counterpart of Flutter's
 * `runBackgroundMonitoring`: disabled work returns before restore, and only
 * verified alerts already admitted to the ledger can reach the gated delivery
 * seam. The report is written after the check settles, but only if the same
 * saved server still has background monitoring enabled.
 */
class BackgroundAlertCheck(
    private val live: LiveConnectionController,
    private val inventory: InventorySource,
    private val preferencesStore: NotificationPreferencesStore,
    private val alertStore: AlertStore,
    private val historyStore: OperationHistoryStore,
    private val backupSource: BackupEvidenceSource?,
    private val nativeDelivery: AlertNotificationDelivery,
    private val deliveryStore: AlertDeliveryStore,
    private val reports: AlertBackgroundReportStore,
    private val dispatchers: DispatcherProvider,
    private val now: () -> Instant = ::nowInstant,
) {
    suspend fun run(): AlertBackgroundOutcome {
        var owner: String? = null
        var outcome = AlertBackgroundOutcome.Failed
        try {
            val preferences = try {
                deliveryStore.load()
            } catch (_: Exception) {
                return AlertBackgroundOutcome.Settings
            }
            owner = preferences.connectionId
            if (owner == null || !preferences.backgroundEnabled) {
                outcome = AlertBackgroundOutcome.Skipped
                return outcome
            }

            val current = live.state.value
            if (current.saved?.id != owner || !current.connected) {
                val restored = withTimeoutOrNull(RestoreTimeoutMillis) {
                    live.restore()
                }
                if (restored == null) {
                    outcome = AlertBackgroundOutcome.Failed
                    return outcome
                }
                if (!restored) {
                    outcome = connectionOutcome(live.state.value.failure?.problem)
                    return outcome
                }
            }

            val active = live.state.value
            if (active.saved?.id != owner) {
                outcome = AlertBackgroundOutcome.SignIn
                return outcome
            }
            if (!active.connected) {
                outcome = connectionOutcome(active.failure?.problem)
                return outcome
            }

            val gated = PreferenceGatedAlertNotificationDelivery(
                native = nativeDelivery,
                store = deliveryStore,
                live = live,
                headless = true,
            )
            val monitor = AlertMonitor(
                live = live,
                inventory = inventory,
                preferencesStore = preferencesStore,
                alertStore = alertStore,
                historyStore = historyStore,
                backupSource = backupSource,
                delivery = gated,
                dispatchers = dispatchers,
                scope = CoroutineScope(SupervisorJob() + dispatchers.default),
            )
            monitor.start()
            val settled = try {
                withTimeoutOrNull(CheckTimeoutMillis) {
                    monitor.state.first { state ->
                        state.saved?.id == owner &&
                            !state.loading &&
                            state.evaluatedAt != null &&
                            state.inventoryFresh != null
                    }
                }
            } finally {
                monitor.stop()
            }
            if (settled == null) {
                outcome = AlertBackgroundOutcome.Failed
                return outcome
            }
            outcome = backgroundCheckOutcome(settled)
            return outcome
        } catch (_: Exception) {
            // Native/API errors can carry private payloads; persist only the
            // closed outcome, never a private message.
            outcome = AlertBackgroundOutcome.Failed
            return outcome
        } finally {
            if (owner != null) {
                persistBackgroundReport(
                    deliveryStore = deliveryStore,
                    reports = reports,
                    owner = owner,
                    outcome = outcome,
                    checkedAt = now(),
                )
            }
        }
    }

    private fun connectionOutcome(problem: ConnectionProblem?): AlertBackgroundOutcome =
        if (problem == ConnectionProblem.unreachable) {
            AlertBackgroundOutcome.Unreachable
        } else {
            AlertBackgroundOutcome.SignIn
        }

    private companion object {
        const val RestoreTimeoutMillis = 25_000L
        const val CheckTimeoutMillis = 30_000L
    }
}

internal fun backgroundCheckOutcome(state: AlertMonitorState): AlertBackgroundOutcome = when {
    state.problem != null -> AlertBackgroundOutcome.Settings
    state.inventoryFresh != true -> AlertBackgroundOutcome.Unreachable
    state.backup?.let { backup ->
        backup.fresh && backup.coverage.all { it.complete }
    } == true -> AlertBackgroundOutcome.Checked
    else -> AlertBackgroundOutcome.Partial
}

/**
 * The worker's `finally` path, kept as a small testable seam. It never
 * overwrites a report after monitoring is turned off or the active server
 * changes while the check was running.
 */
internal suspend fun persistBackgroundReport(
    deliveryStore: AlertDeliveryStore,
    reports: AlertBackgroundReportStore,
    owner: String,
    outcome: AlertBackgroundOutcome,
    checkedAt: Instant,
) {
    val reportOutcome = outcome.reportOutcome() ?: return
    val latest = try {
        deliveryStore.load()
    } catch (_: Exception) {
        return
    }
    if (!latest.backgroundEnabled || latest.connectionId != owner) return
    runCatching {
        reports.save(AlertBackgroundReport(owner, checkedAt, reportOutcome))
    }
}
