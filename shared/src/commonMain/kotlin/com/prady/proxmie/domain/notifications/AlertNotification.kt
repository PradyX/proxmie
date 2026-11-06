package com.prady.proxmie.domain.notifications

/**
 * What the platform notification layer needs to post one admitted alert.
 * The payload intentionally carries only a category label and generic inbox
 * copy: server names, guest names, storage paths and failure text stay inside
 * the ledger, matching Flutter's private system-alert surface.
 */
data class AlertNotification(
    val alertId: String,
    val connectionId: String,
    val title: String,
    val body: String,
    val severity: NotificationSeverity,
    val channelId: String,
    val notificationId: Int,
) {
    /** Android uses this as the notification tag, giving each server its identity. */
    val tag: String get() = connectionId

    val preview: Boolean get() = alertId == PreviewAlertId

    companion object {
        const val PreviewAlertId = "preview"
        const val DiagnosticsChannelId = "proxmie.diagnostics"

        fun preview(): AlertNotification = AlertNotification(
            alertId = PreviewAlertId,
            connectionId = "",
            title = "Proxmie notification preview",
            body = "Local test only. Tap to open your notification inbox.",
            severity = NotificationSeverity.Information,
            channelId = DiagnosticsChannelId,
            notificationId = 1010,
        )
    }
}

/**
 * The one side effect of the alert monitor. Implementations post a real OS
 * notification where the platform supports it; platforms without native
 * delivery use [NoopAlertNotificationDelivery].
 */
interface AlertNotificationDelivery {
    val supported: Boolean

    suspend fun permission(): Boolean

    suspend fun requestPermission(): Boolean

    suspend fun post(notification: AlertNotification)

    suspend fun preview()

    suspend fun cancelAll() = Unit

    suspend fun openSettings() = Unit
}

object NoopAlertNotificationDelivery : AlertNotificationDelivery {
    override val supported: Boolean = false
    override suspend fun permission(): Boolean = false
    override suspend fun requestPermission(): Boolean = false
    override suspend fun post(notification: AlertNotification) = Unit
    override suspend fun preview() = Unit
}

/** Android and macOS supply native delivery; iOS/unsupported desktop shells do not. */
expect fun platformAlertNotificationDelivery(): AlertNotificationDelivery

/** Stable per alert, so an alert already in the ledger can never post twice. */
fun Alert.toNotification(connectionId: String): AlertNotification {
    val channel = code.category.deliveryChannel
    return AlertNotification(
        alertId = id,
        connectionId = connectionId,
        title = "Proxmie · ${code.category.deliveryLabel}",
        body = "A new observed event is in your inbox. Open Proxmie to review it.",
        severity = code.severity,
        channelId = channel.id,
        notificationId = 31 * connectionId.hashCode() + id.hashCode(),
    )
}

/** Flutter's four closed system-alert categories. */
internal data class AlertDeliveryChannel(val id: String, val label: String)

internal val NotificationCategory.deliveryChannel: AlertDeliveryChannel
    get() = when (this) {
        NotificationCategory.Connection ->
            AlertDeliveryChannel("proxmie.connection", "Security and connection")
        NotificationCategory.Resources ->
            AlertDeliveryChannel("proxmie.health", "Health")
        NotificationCategory.Backups ->
            AlertDeliveryChannel("proxmie.backups", "Backup activity")
        NotificationCategory.PowerActions ->
            AlertDeliveryChannel(AlertNotification.DiagnosticsChannelId, "Diagnostics")
    }

internal val NotificationCategory.deliveryLabel: String get() = deliveryChannel.label
