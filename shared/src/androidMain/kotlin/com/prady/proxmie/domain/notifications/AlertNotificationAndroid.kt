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
import android.provider.Settings
import com.prady.proxmie.data.notifications.AndroidAlertBackgroundScheduler
import com.prady.proxmie.platform.AndroidContext
import org.koin.core.context.GlobalContext

/**
 * Real Android delivery. The native surface matches Flutter's bridge:
 * four closed category channels, generic/private copy, no server names or
 * resource details, one notification identity per event, and a tap link that
 * resolves only through the existing notification inbox. Permission is
 * requested contextually when the user turns system alerts on.
 */
class AndroidAlertNotificationDelivery(
    private val context: Context = AndroidContext.app,
) : AlertNotificationDelivery {

    override val supported: Boolean = true

    private val manager: NotificationManager
        get() = context.getSystemService(NotificationManager::class.java)

    init {
        ensureChannels()
    }

    override suspend fun permission(): Boolean =
        AndroidNotificationAccess.granted(context)

    override suspend fun requestPermission(): Boolean =
        AndroidNotificationPermission.request()

    override suspend fun post(notification: AlertNotification) {
        if (!permission()) return
        ensureChannels()
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, notification.channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context).setPriority(Notification.PRIORITY_DEFAULT)
        }
        val public = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, notification.channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        public
            .setSmallIcon(icon())
            .setContentTitle("Proxmie")
            .setContentText("Open the app to review an event.")
        builder
            .setSmallIcon(icon())
            .setContentTitle(notification.title)
            .setContentText(notification.body)
            .setStyle(Notification.BigTextStyle().bigText(notification.body))
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(public.build())
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setGroup(notification.tag.ifEmpty { "proxmie.preview" })
            .setContentIntent(openIntent(notification))
        manager.notify(
            notification.tag.ifEmpty { "proxmie.preview" },
            notification.notificationId,
            builder.build(),
        )
    }

    override suspend fun preview() {
        if (!permission()) return
        post(AlertNotification.preview())
    }

    override suspend fun cancelAll() {
        manager.cancelAll()
    }

    override suspend fun openSettings() {
        val target = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(target) }
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        NotificationCategory.entries
            .map { it.deliveryChannel }
            .plus(AlertDeliveryChannel(AlertNotification.DiagnosticsChannelId, "Diagnostics"))
            .distinctBy { it.id }
            .forEach { channel ->
                if (manager.getNotificationChannel(channel.id) == null) {
                    manager.createNotificationChannel(
                        NotificationChannel(
                            channel.id,
                            channel.label,
                            NotificationManager.IMPORTANCE_DEFAULT,
                        ).apply {
                            description = "Cluster and operation alerts evaluated by Proxmie"
                        },
                    )
                }
            }
    }

    /**
     * The launcher resolves the opaque link against the current saved server.
     * A preview carries no link; a foreign server is consumed without routing.
     */
    private fun openIntent(notification: AlertNotification): PendingIntent {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(Intent.ACTION_MAIN)
                .setPackage(context.packageName)
                .addCategory(Intent.CATEGORY_LAUNCHER)
        launch
            .setAction(AndroidNotificationRoute.ActionOpenNotifications)
            .putExtra(AndroidNotificationRoute.ExtraOpenNotifications, true)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        if (!notification.preview) {
            launch
                .putExtra(AndroidNotificationRoute.ExtraConnectionId, notification.connectionId)
                .putExtra(AndroidNotificationRoute.ExtraAlertId, notification.alertId)
        }
        return PendingIntent.getActivity(
            context,
            notification.notificationId,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun icon(): Int {
        val custom = context.resources.getIdentifier(
            "ic_notification",
            "drawable",
            context.packageName,
        )
        return if (custom != 0) custom else android.R.drawable.stat_notify_error
    }
}

/** Permission checks shared by delivery, the controller and the host bridge. */
object AndroidNotificationAccess {
    fun granted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }
}

/**
 * Contextual permission request. Shared code cannot own an Activity result
 * launcher, so MainActivity binds one while it is alive. A missing host is a
 * denial rather than a crash; the saved choice remains on and the inbox still
 * receives events.
 */
object AndroidNotificationPermission {
    @Volatile
    private var launcher: (() -> Unit)? = null

    @Volatile
    private var pending: kotlinx.coroutines.CompletableDeferred<Boolean>? = null

    fun bind(launcher: (() -> Unit)?) {
        this.launcher = launcher
    }

    fun unbind() {
        launcher = null
        pending?.complete(false)
        pending = null
    }

    fun complete(granted: Boolean) {
        pending?.complete(granted)
        pending = null
    }

    suspend fun request(): Boolean {
        val context = AndroidContext.app
        if (AndroidNotificationAccess.granted(context)) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val launch = launcher ?: return false
        val result = kotlinx.coroutines.CompletableDeferred<Boolean>()
        pending = result
        launch()
        return kotlinx.coroutines.withTimeoutOrNull(60_000L) { result.await() } ?: false
    }
}

/** Intent contract shared with the Android shell. */
object AndroidNotificationRoute {
    const val ActionOpenNotifications = "com.prady.proxmie.action.OPEN_NOTIFICATIONS"
    const val ExtraOpenNotifications = "com.prady.proxmie.extra.OPEN_NOTIFICATIONS"
    const val ExtraConnectionId = "com.prady.proxmie.extra.CONNECTION_ID"
    const val ExtraAlertId = "com.prady.proxmie.extra.ALERT_ID"

    private val connectionPattern = Regex("^server-[a-f0-9]{32}$")
    private val alertPattern = Regex("^[A-Za-z0-9:_.@-]{1,200}$")

    /** Called by MainActivity before and during composition. */
    fun handle(intent: Intent?): Boolean {
        if (intent?.getBooleanExtra(ExtraOpenNotifications, false) != true) return false
        val connection = intent.getStringExtra(ExtraConnectionId)
            ?.takeIf { connectionPattern.matches(it) }
        val alert = intent.getStringExtra(ExtraAlertId)
            ?.takeIf { alertPattern.matches(it) }
        runCatching {
            GlobalContext.get().get<com.prady.proxmie.presentation.navigation.NotificationLaunch>()
                .requestOpen(connection, alert)
        }
        return true
    }
}

actual fun platformAlertNotificationDelivery(): AlertNotificationDelivery =
    AndroidAlertNotificationDelivery()

actual fun alertPlatformCapabilities(): AlertPlatformCapabilities =
    AlertPlatformCapabilities(
        systemAlerts = true,
        periodicWorker = true,
        whileRunningMonitor = false,
    )

actual fun platformAlertBackgroundScheduler(): AlertBackgroundScheduler =
    AndroidAlertBackgroundScheduler()
