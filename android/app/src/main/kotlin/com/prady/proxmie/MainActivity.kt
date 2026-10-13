package com.prady.proxmie

import android.content.Intent
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    private var widgetChannel: MethodChannel? = null
    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        widgetChannel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "proxmie/lab_widget")
        widgetChannel!!.setMethodCallHandler { call, result ->
            when (call.method) {
                "launch" -> result.success(takeWidgetLink(intent))
                "publish" -> if (WidgetStore.publish(this, call.arguments as? String ?: "")) result.success(null) else result.error("widget_storage", "Widget display storage is unavailable; saved records are preserved.", null)
                else -> result.notImplemented()
            }
        }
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
    }
}
