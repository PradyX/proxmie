package com.prady.proxmie.domain.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.prady.proxmie.platform.AndroidContext
import org.koin.core.context.GlobalContext

/**
 * Real Android delivery. One high-importance channel, one notification per
 * admitted alert, tagged by connection id. Tapping any notification launches
 * the app and requests the existing Notifications destination.
 */
class AndroidAlertNotificationDelivery(
    private val context: Context = AndroidContext.app,
) : AlertNotificationDelivery {

    private val manager: NotificationManager
        get() = context.getSystemService(NotificationManager::class.java)

    override fun post(notification: AlertNotification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel()
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, notification.channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH)
        }
        builder
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(notification.title)
            .setContentText(notification.body)
            .setStyle(Notification.BigTextStyle().bigText(notification.body))
            .setCategory(Notification.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setGroup(notification.connectionId)
            .setContentIntent(openIntent(notification))
        manager.notify(notification.tag, notification.notificationId, builder.build())
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val existing = manager.getNotificationChannel(AlertNotification.ChannelId)
        if (existing == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    AlertNotification.ChannelId,
                    "Proxmie alerts",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Cluster and operation alerts evaluated by Proxmie"
                },
            )
        }
    }

    private fun openIntent(notification: AlertNotification): PendingIntent {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(Intent.ACTION_MAIN)
                .setPackage(context.packageName)
                .addCategory(Intent.CATEGORY_LAUNCHER)
        launch
            .setAction(AndroidNotificationRoute.ActionOpenNotifications)
            .putExtra(AndroidNotificationRoute.ExtraOpenNotifications, true)
            .putExtra(AndroidNotificationRoute.ExtraConnectionId, notification.connectionId)
            .putExtra(AndroidNotificationRoute.ExtraAlertId, notification.alertId)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        return PendingIntent.getActivity(
            context,
            notification.notificationId,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/** Intent contract shared with the Android shell. */
object AndroidNotificationRoute {
    const val ActionOpenNotifications = "com.prady.proxmie.action.OPEN_NOTIFICATIONS"
    const val ExtraOpenNotifications = "com.prady.proxmie.extra.OPEN_NOTIFICATIONS"
    const val ExtraConnectionId = "com.prady.proxmie.extra.CONNECTION_ID"
    const val ExtraAlertId = "com.prady.proxmie.extra.ALERT_ID"

    /** Called by MainActivity before and during composition. */
    fun handle(intent: Intent?): Boolean {
        if (intent?.getBooleanExtra(ExtraOpenNotifications, false) != true) return false
        runCatching {
            GlobalContext.get().get<com.prady.proxmie.presentation.navigation.NotificationLaunch>()
                .requestOpen()
        }
        return true
    }
}

actual fun platformAlertNotificationDelivery(): AlertNotificationDelivery =
    AndroidAlertNotificationDelivery()
