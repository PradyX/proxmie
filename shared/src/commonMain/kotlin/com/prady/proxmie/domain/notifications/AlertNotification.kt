package com.prady.proxmie.domain.notifications

/**
 * What the platform notification layer needs to post one admitted alert.
 * Built from the exact [Alert] the evaluator persisted, so a notification can
 * never describe an occurrence that is not in the foreground ledger.
 */
data class AlertNotification(
    val alertId: String,
    val connectionId: String,
    val title: String,
    val body: String,
    val severity: NotificationSeverity,
    val channelId: String = ChannelId,
    val notificationId: Int,
) {
    /** Android uses this as the notification tag, giving each server its identity. */
    val tag: String get() = connectionId

    companion object {
        const val ChannelId = "proxmie.alerts"
    }
}

/**
 * The one side effect of the alert monitor. A platform implementation posts a
 * real OS notification where the platform supports it; platforms without a
 * cheap, tappable notification surface use [NoopAlertNotificationDelivery].
 */
interface AlertNotificationDelivery {
    fun post(notification: AlertNotification)
}

object NoopAlertNotificationDelivery : AlertNotificationDelivery {
    override fun post(notification: AlertNotification) = Unit
}

/** Android supplies a channel-backed delivery; desktop/iOS use the no-op. */
expect fun platformAlertNotificationDelivery(): AlertNotificationDelivery

/** Stable per alert, so an alert already in the ledger can never post twice. */
fun Alert.toNotification(connectionId: String): AlertNotification {
    val body = listOf(subject, detail)
        .filter { it.isNotBlank() }
        .joinToString(" — ")
        .ifBlank { "Open Proxmie to review this alert." }
    return AlertNotification(
        alertId = id,
        connectionId = connectionId,
        title = code.title,
        body = body,
        severity = code.severity,
        notificationId = 31 * connectionId.hashCode() + id.hashCode(),
    )
}
