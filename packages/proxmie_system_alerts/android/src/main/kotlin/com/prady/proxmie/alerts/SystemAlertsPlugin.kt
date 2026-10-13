package com.prady.proxmie.alerts

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.PluginRegistry

/** Registered by Flutter on both the activity engine and WorkManager engines. */
class SystemAlertsPlugin : FlutterPlugin, ActivityAware, MethodChannel.MethodCallHandler,
    PluginRegistry.NewIntentListener, PluginRegistry.RequestPermissionsResultListener {
    private lateinit var context: Context
    private lateinit var channel: MethodChannel
    private var binding: ActivityPluginBinding? = null
    private val activity: Activity? get() = binding?.activity
    private var permissionResult: MethodChannel.Result? = null
    private var enabled = false
    private var generation = -1
    private var headless = false
    private var backgroundGeneration = -1
    private var connectionId: String? = null
    private val categories = mapOf(
        "backups" to "Backup activity", "health" to "Health",
        "connection" to "Security and connection", "diagnostics" to "Diagnostics"
    )
    private val gate get() = context.getSharedPreferences("proxmie.alert_gate.v1", Context.MODE_PRIVATE)

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        context = binding.applicationContext
        channel = MethodChannel(binding.binaryMessenger, "proxmie/system_alerts")
        channel.setMethodCallHandler(this)
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = context.getSystemService(NotificationManager::class.java)
            categories.forEach { (id, name) ->
                manager.createNotificationChannel(NotificationChannel("proxmie.$id", name, NotificationManager.IMPORTANCE_DEFAULT))
            }
        }
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "launch" -> result.success(takeLink(activity?.intent))
            "permission" -> result.success(hasPermission())
            "requestPermission" -> {
                val host = activity
                if (host != null && Build.VERSION.SDK_INT >= 33 &&
                    host.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    if (permissionResult != null) result.success(false)
                    else {
                        permissionResult = result
                        host.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1010)
                    }
                } else result.success(hasPermission())
            }
            "configure" -> {
                headless = call.argument<Boolean>("headless") == true
                connectionId = call.argument<String>("connectionId")
                backgroundGeneration = call.argument<Int>("backgroundGeneration") ?: -1
                if (!headless) {
                    val delivery = call.argument<Boolean>("enabled") == true
                    val background = call.argument<Boolean>("backgroundEnabled") == true
                    val saved = gate.edit().putBoolean("enabled", delivery)
                        .putBoolean("background", background).putString("connection", connectionId)
                        .putInt("backgroundGeneration", backgroundGeneration).commit()
                    if (!saved) {
                        result.error("alert_settings", "Notification settings could not be verified.", null)
                        return
                    }
                    if (!delivery) NotificationManagerCompat.from(context).cancelAll()
                }
                result.success(null)
            }
            "enable" -> {
                val next = call.argument<Int>("generation") ?: -1
                if (next >= generation) {
                    generation = next
                    enabled = call.argument<Boolean>("enabled") == true
                }
                // Engine initialization/disposal must not clear delivered notifications.
                result.success(null)
            }
            "show" -> {
                val connection = call.argument<String>("connectionId")
                val event = call.argument<String>("eventId")
                val category = call.argument<String>("category")
                val allowed = enabled && call.argument<Int>("generation") == generation &&
                    validLink(connection, event) && categories.containsKey(category) &&
                    connection == connectionId && gate.getBoolean("enabled", false) &&
                    gate.getString("connection", null) == connection &&
                    (!headless || (gate.getBoolean("background", false) &&
                        gate.getInt("backgroundGeneration", -1) == backgroundGeneration))
                try {
                    if (allowed) post(category!!, connection, event)
                    result.success(null)
                } catch (_: SecurityException) {
                    result.error("notification_permission", "Android notification permission changed.", null)
                }
            }
            "preview" -> {
                try { post("diagnostics", null, null); result.success(null) }
                catch (_: SecurityException) { result.error("notification_permission", "Android notification permission changed.", null) }
            }
            "openSettings" -> {
                val target = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(target)
                result.success(null)
            }
            else -> result.notImplemented()
        }
    }

    private fun hasPermission() = NotificationManagerCompat.from(context).areNotificationsEnabled()
    private fun validLink(connection: String?, event: String?) =
        connection?.matches(Regex("server-[a-f0-9]{32}")) == true &&
            event?.matches(Regex("event-[a-f0-9]{64}")) == true

    private fun takeLink(intent: Intent?): Map<String, Any>? {
        val preview = intent?.getBooleanExtra("proxmie.preview", false) == true
        val connection = intent?.getStringExtra("proxmie.connection")
        val event = intent?.getStringExtra("proxmie.event")
        intent?.removeExtra("proxmie.preview")
        intent?.removeExtra("proxmie.connection")
        intent?.removeExtra("proxmie.event")
        return if (preview) mapOf("preview" to true)
            else if (validLink(connection, event)) mapOf("connectionId" to connection!!, "eventId" to event!!)
            else null
    }

    private fun post(category: String, connection: String?, event: String?) {
        if (!hasPermission()) return
        val target = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        val id = event?.hashCode() ?: 1010
        target.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        target.putExtra("proxmie.connection", connection).putExtra("proxmie.event", event)
            .putExtra("proxmie.preview", event == null)
        val pending = PendingIntent.getActivity(context, id, target,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, "proxmie.$category")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (event == null) "Proxmie notification preview" else "Proxmie · ${categories[category]}")
            .setContentText(if (event == null) "Local test only. Tap to open your notification inbox."
                else "A new observed event is in your inbox. Open Proxmie to review it.")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(context, "proxmie.$category")
                .setSmallIcon(R.drawable.ic_notification).setContentTitle("Proxmie")
                .setContentText("Open the app to review an event.").build())
            .setAutoCancel(true).setOnlyAlertOnce(true).setContentIntent(pending).build()
        NotificationManagerCompat.from(context).notify(id, notification)
    }

    override fun onNewIntent(intent: Intent): Boolean {
        activity?.intent = intent
        takeLink(intent)?.let { channel.invokeMethod("open", it) }
        return false
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grants: IntArray): Boolean {
        if (requestCode != 1010) return false
        permissionResult?.success(hasPermission())
        permissionResult = null
        return true
    }
    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        this.binding = binding
        binding.addOnNewIntentListener(this)
        binding.addRequestPermissionsResultListener(this)
    }
    override fun onDetachedFromActivity() {
        binding?.removeOnNewIntentListener(this)
        binding?.removeRequestPermissionsResultListener(this)
        binding = null
        permissionResult?.success(false)
        permissionResult = null
    }
    override fun onDetachedFromActivityForConfigChanges() = onDetachedFromActivity()
    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) = onAttachedToActivity(binding)
    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel.setMethodCallHandler(null)
    }
}
