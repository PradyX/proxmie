package com.prady.proxmie

import android.app.Instrumentation
import android.app.Activity.RESULT_OK
import android.app.Activity.RESULT_CANCELED
import android.app.NotificationManager
import android.os.Bundle
import com.prady.proxmie.alerts.SystemAlertsPlugin
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel

/** Verifies an activity-free engine posts a local preview; no server or saved data access. */
class NotificationChecks : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val report = Bundle()
        var failure: String? = null
        runOnMainSync {
            var engine: FlutterEngine? = null
            try {
                engine = FlutterEngine(targetContext)
                val plugin = engine.plugins.get(SystemAlertsPlugin::class.java) as? SystemAlertsPlugin
                check(plugin != null) { "headless_bridge_missing" }
                var granted = false
                plugin.onMethodCall(MethodCall("permission", null), object : MethodChannel.Result {
                    override fun success(value: Any?) { granted = value == true }
                    override fun error(code: String, message: String?, details: Any?) { error(code) }
                    override fun notImplemented() { error("permission_unavailable") }
                })
                check(granted) { "permission_blocked" }
                var posted = false
                plugin.onMethodCall(MethodCall("preview", null), object : MethodChannel.Result {
                    override fun success(value: Any?) { posted = true }
                    override fun error(code: String, message: String?, details: Any?) { error(code) }
                    override fun notImplemented() { error("posting_unavailable") }
                })
                check(posted)
                report.putBoolean("activity_free_bridge", true)
            } catch (error: Throwable) {
                failure = error.javaClass.simpleName
            } finally {
                engine?.destroy()
            }
        }
        if (failure == null) {
            // NotificationManager updates after returning from the main thread.
            Thread.sleep(500)
            val manager = targetContext.getSystemService(NotificationManager::class.java)
            val preview = manager.activeNotifications.firstOrNull { it.id == 1010 }
            if (preview?.notification?.contentIntent == null) failure = "preview_not_posted"
        }
        report.putBoolean("passed", failure == null)
        if (failure != null) report.putString("failure", failure)
        finish(if (failure == null) RESULT_OK else RESULT_CANCELED, report)
    }
}
