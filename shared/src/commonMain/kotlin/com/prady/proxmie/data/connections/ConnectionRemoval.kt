package com.prady.proxmie.data.connections

import com.prady.proxmie.data.changes.CloudInitPresetStore
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.data.notifications.AlertBackgroundReportStore
import com.prady.proxmie.data.notifications.AlertDeliveryStore
import com.prady.proxmie.data.notifications.AlertStore
import com.prady.proxmie.data.notifications.NotificationPreferencesStore
import com.prady.proxmie.data.storage.RestoreJournal
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem

/** Removes the one saved connection and the local records that belonged to it. */
interface ConnectionRemover {
    suspend fun remove(): ConnectionFailure?
}

/**
 * Mirrors Flutter's guarded removal order: disconnect first, then delete the
 * local histories/presets, and only then delete the profile and credentials.
 * A failure before the last step leaves the profile disconnected with
 * auto-connect off, so the user can safely retry.
 */
class ConnectionRemoval(
    private val live: LiveConnectionController,
    private val alerts: AlertStore,
    private val preferences: NotificationPreferencesStore,
    private val delivery: AlertDeliveryStore,
    private val reports: AlertBackgroundReportStore,
    private val history: OperationHistoryStore,
    private val restoreJournal: RestoreJournal,
    private val presets: CloudInitPresetStore,
) : ConnectionRemover {

    override suspend fun remove(): ConnectionFailure? {
        val saved = live.state.value.saved ?: return null
        if (!live.disconnect()) return live.state.value.failure ?: storageFailure()
        return try {
            alerts.remove(saved.id)
            preferences.remove(saved.id)
            delivery.remove()
            reports.remove()
            history.clear()
            history.persist()
            restoreJournal.forgetConnection(saved.id)
            presets.removeConnection(saved.id)
            if (live.remove()) null else live.state.value.failure ?: storageFailure()
        } catch (failure: ConnectionFailure) {
            failure
        } catch (_: Exception) {
            storageFailure()
        }
    }

    private fun storageFailure() = ConnectionFailure(
        ConnectionProblem.storage,
        "The saved connection could not be removed. Its remaining records were preserved; " +
            "check device secure-storage access and retry.",
    )
}
