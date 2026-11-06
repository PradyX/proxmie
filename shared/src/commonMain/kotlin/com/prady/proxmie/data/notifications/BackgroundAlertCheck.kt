package com.prady.proxmie.data.notifications

import com.prady.proxmie.core.common.DispatcherProvider
import com.prady.proxmie.data.companion.BackupEvidenceSource
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.data.inventory.InventorySource
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.notifications.AlertNotificationDelivery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

enum class AlertBackgroundOutcome {
    /** Background monitoring was off; no credential was read. */
    Skipped,

    /** The saved server was read and the alert ledger is settled. */
    Checked,

    /** The server could not be reached from this device. */
    Unreachable,

    /** The saved server needs sign-in or its identity changed. */
    SignIn,

    /** Delivery settings or the ledger could not be read or verified. */
    Settings,

    /** The check did not finish inside its bounded wait. */
    Failed,
}

/**
 * One unattended, read-only check. It is the KMM counterpart of Flutter's
 * `runBackgroundMonitoring`: disabled work returns before restore, and only
 * verified alerts already admitted to the ledger can reach the gated delivery
 * seam. It deliberately owns its own [AlertMonitor] so an Android worker does
 * not attach to the foreground UI's monitor.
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
    private val dispatchers: DispatcherProvider,
) {
    suspend fun run(): AlertBackgroundOutcome {
        val preferences = try {
            deliveryStore.load()
        } catch (_: Exception) {
            return AlertBackgroundOutcome.Settings
        }
        val owner = preferences.connectionId ?: return AlertBackgroundOutcome.Skipped
        if (!preferences.backgroundEnabled) return AlertBackgroundOutcome.Skipped

        val current = live.state.value
        if (current.saved?.id != owner || !current.connected) {
            val restored = withTimeoutOrNull(RestoreTimeoutMillis) {
                live.restore()
            } ?: return AlertBackgroundOutcome.Unreachable
            if (!restored) {
                val failure = live.state.value.failure
                return when (failure?.problem) {
                    ConnectionProblem.authentication,
                    ConnectionProblem.permission,
                    -> AlertBackgroundOutcome.SignIn
                    ConnectionProblem.certificate,
                    ConnectionProblem.certificateChanged,
                    -> AlertBackgroundOutcome.Settings
                    else -> AlertBackgroundOutcome.Unreachable
                }
            }
        }

        val active = live.state.value
        if (active.saved?.id != owner) return AlertBackgroundOutcome.SignIn
        if (!active.connected) {
            return if (active.failure?.problem == ConnectionProblem.authentication) {
                AlertBackgroundOutcome.SignIn
            } else {
                AlertBackgroundOutcome.Unreachable
            }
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
        return try {
            val settled = withTimeoutOrNull(CheckTimeoutMillis) {
                monitor.state.first { state ->
                    state.saved?.id == owner && !state.loading && state.evaluatedAt != null
                }
            } ?: return AlertBackgroundOutcome.Failed
            if (settled.problem != null) {
                AlertBackgroundOutcome.Settings
            } else {
                AlertBackgroundOutcome.Checked
            }
        } finally {
            monitor.stop()
        }
    }

    private companion object {
        const val RestoreTimeoutMillis = 25_000L
        const val CheckTimeoutMillis = 30_000L
    }
}
