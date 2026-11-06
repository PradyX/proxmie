package com.prady.proxmie.data.notifications

import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.notifications.AlertDeliveryPolicy
import com.prady.proxmie.domain.notifications.AlertNotification
import com.prady.proxmie.domain.notifications.AlertNotificationDelivery

/**
 * The only path from an admitted alert to an OS notification. It re-reads the
 * persisted delivery choice at post time, so a queued background event cannot
 * be delivered after the user turns alerts off or switches servers. Foreground
 * visibility is handled by [com.prady.proxmie.data.notifications.AlertMonitor];
 * a headless worker additionally requires background monitoring.
 */
class PreferenceGatedAlertNotificationDelivery(
    private val native: AlertNotificationDelivery,
    private val store: AlertDeliveryStore,
    private val live: LiveConnectionController,
    private val headless: Boolean,
) : AlertNotificationDelivery {

    override val supported: Boolean get() = native.supported

    override suspend fun permission(): Boolean = native.permission()

    override suspend fun requestPermission(): Boolean = native.requestPermission()

    override suspend fun post(notification: AlertNotification) {
        if (!native.supported) return
        val preferences = try {
            store.load()
        } catch (_: Exception) {
            return
        }
        val permission = try {
            native.permission()
        } catch (_: Exception) {
            false
        }
        if (!AlertDeliveryPolicy.admits(
                notification = notification,
                preferences = preferences,
                permission = permission,
                currentConnectionId = live.state.value.saved?.id,
                visible = false,
                headless = headless,
            )
        ) {
            return
        }
        native.post(notification)
    }

    override suspend fun preview() = native.preview()

    override suspend fun cancelAll() = native.cancelAll()

    override suspend fun openSettings() = native.openSettings()
}
