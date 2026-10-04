package com.prady.proxmie

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private var widgetChannel: MethodChannel? = null
    private var channel: MethodChannel? = null
    private var enabled = false
    private var generation = -1
    private var permissionResult: MethodChannel.Result? = null
    private val categories = mapOf(
        "backups" to "Backup activity", "health" to "Health",
        "connection" to "Security and connection", "diagnostics" to "Diagnostics"
    )
    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        channel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "proxmie/system_alerts")
        widgetChannel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "proxmie/lab_widget")
        widgetChannel!!.setMethodCallHandler { call, result ->
            when (call.method) {
                "launch" -> result.success(takeWidgetLink(intent))
                "publish" -> if (WidgetStore.publish(this, call.arguments as? String ?: "")) result.success(null) else result.error("widget_storage", "Widget display storage is unavailable; saved records are preserved.", null)
                else -> result.notImplemented()
            }
        }
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            categories.forEach { (id, name) ->
                manager.createNotificationChannel(NotificationChannel("proxmie.$id", name, NotificationManager.IMPORTANCE_DEFAULT))
            }
        }
        channel!!.setMethodCallHandler { call, result ->
            when (call.method) {
                "launch" -> result.success(takeLink(intent))
                "permission" -> result.success(hasPermission())
                "requestPermission" -> {
                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        if (permissionResult != null) result.success(false)
                        else {
                            permissionResult = result
                            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1010)
                        }
                    } else result.success(hasPermission())
                }
                "enable" -> {
                    val next = call.argument<Int>("generation") ?: -1
                    if (next >= generation) {
                        generation = next
                        enabled = call.argument<Boolean>("enabled") == true
                        if (!enabled) NotificationManagerCompat.from(this).cancelAll()
                    }
                    result.success(null)
                }
                "show" -> {
                    val connection = call.argument<String>("connectionId")
                    val event = call.argument<String>("eventId")
                    val category = call.argument<String>("category")
                    if (enabled && call.argument<Int>("generation") == generation &&
                        validLink(connection, event) && categories.containsKey(category)) {
                        post(category!!, connection, event)
                    }
                    result.success(null)
                }
                "preview" -> { post("diagnostics", null, null); result.success(null) }
                else -> result.notImplemented()
            }
        }
    }
    private fun hasPermission(): Boolean = NotificationManagerCompat.from(this).areNotificationsEnabled()
    private fun validLink(connection: String?, event: String?): Boolean =
        connection?.matches(Regex("server-[a-f0-9]{32}")) == true && event?.matches(Regex("event-[a-f0-9]{64}")) == true
    private fun takeLink(intent: Intent?): Map<String, String>? {
        val connection = intent?.getStringExtra("proxmie.connection")
        val event = intent?.getStringExtra("proxmie.event")
        intent?.removeExtra("proxmie.connection")
        intent?.removeExtra("proxmie.event")
        return if (validLink(connection, event)) mapOf("connectionId" to connection!!, "eventId" to event!!) else null
    }
    private fun takeWidgetLink(intent: Intent?): Map<String, Any>? {
        val id = intent?.getIntExtra("proxmie.widgetId", -1) ?: -1
        val refresh = intent?.getBooleanExtra("proxmie.widgetRefresh", false) ?: false
        val guest = intent?.getStringExtra("proxmie.widgetGuest")
        intent?.removeExtra("proxmie.widgetId")
        intent?.removeExtra("proxmie.widgetRefresh")
        intent?.removeExtra("proxmie.widgetGuest")
        val connection = WidgetStore.prefs(this).getString("connection.$id", null) ?: return null
        val link = mutableMapOf<String, Any>("connectionId" to connection, "refresh" to refresh)
        if (guest != null) link["guest"] = guest
        return link
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeWidgetLink(intent)?.let { widgetChannel?.invokeMethod("open", it) }
        takeLink(intent)?.let { channel?.invokeMethod("open", it) }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1010) {
            permissionResult?.success(hasPermission())
            permissionResult = null
        }
    }
    private fun post(category: String, connection: String?, event: String?) {
        if (!hasPermission()) return
        val id = event?.hashCode() ?: 1010
        val target = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("proxmie.connection", connection)
            putExtra("proxmie.event", event)
        }
        val pending = PendingIntent.getActivity(this, id, target, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, "proxmie.$category")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (event == null) "Proxmie notification preview" else "Proxmie · ${categories[category]}")
            .setContentText(if (event == null) "Local test only. No server was contacted." else "A new observed event is in your inbox. Open Proxmie to review it.")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(this, "proxmie.$category")
                .setSmallIcon(R.drawable.ic_notification).setContentTitle("Proxmie").setContentText("Open the app to review an event.").build())
            .setAutoCancel(true).setOnlyAlertOnce(true).setContentIntent(pending).build()
        try { NotificationManagerCompat.from(this).notify(id, notification) } catch (_: SecurityException) { }
    }
}
