package com.prady.proxmie

import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.LinearLayout
import java.io.File
import org.json.JSONObject

/** Uses a separate isolated app-private preference namespace; never touches saved app data. */
class LabWidgetChecks : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val report = Bundle()
        try {
            val isolated = object : ContextWrapper(targetContext) {
                override fun getSharedPreferences(name: String, mode: Int) =
                    super.getSharedPreferences("proxmie.phase11.widgetchecks.isolated", Context.MODE_PRIVATE)
            }
            val prefs = LabWidgetStore.prefs(isolated)
            prefs.edit().clear().commit()
            val sample = JSONObject().put("schema", 1)
                .put("connectionId", "server-" + "a".repeat(32)).put("name", "Fixture Lab")
                .put("status", "observed").put("checkedAt", 123456L)
                .put("running", 2).put("stopped", 1).put("unknown", 0).put("attention", 3)
                .put("password", "must-not-persist").put("url", "must-not-persist")
            check(LabWidgetStore.publish(isolated, sample.toString(), redraw = false))
            check(LabWidgetStore.snapshot(isolated)!!.getInt("running") == 2)
            check(!prefs.getString("snapshot", "")!!.contains("must-not-persist"))
            prefs.edit().putString("connection.10", sample.getString("connectionId")).commit()
            var renderFailure: String? = null
            runOnMainSync {
              try {
                for ((name, mode, scale, height) in listOf(
                    listOf("light", Configuration.UI_MODE_NIGHT_NO, 1f, 240),
                    listOf("dark", Configuration.UI_MODE_NIGHT_YES, 1f, 240),
                    listOf("scaled", Configuration.UI_MODE_NIGHT_NO, 2f, 600),
                    listOf("scaled-compact", Configuration.UI_MODE_NIGHT_NO, 2f, 240))) {
                    val config = Configuration(targetContext.resources.configuration).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or (mode as Int)
                        fontScale = scale as Float
                    }
                    val themed = targetContext.createConfigurationContext(config)
                    val density = themed.resources.displayMetrics.density
                    val widthPx = (240 * density).toInt()
                    val heightPx = ((height as Int) * density).toInt()
                    val renderingContext = object : ContextWrapper(themed) {
                        override fun getSharedPreferences(name: String, mode: Int) = prefs
                    }
                    val view = LabWidget.render(renderingContext, 10, height).apply(themed, null)
                    view.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                    if (view.measuredHeight > heightPx) renderFailure = "$name requires ${view.measuredHeight}px; got ${heightPx}px"
                    view.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
                    view.layout(0, 0, widthPx, heightPx)
                    val root = view as LinearLayout
                    if (root.getChildAt(root.childCount - 1).bottom > heightPx) renderFailure = "$name clipped action"
                    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                    view.draw(Canvas(bitmap))
                    File(targetContext.cacheDir, "phase11-widget-$name.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
              } catch (failure: Throwable) { renderFailure = failure.javaClass.simpleName }
            }
            check(renderFailure == null) { renderFailure!! }
            check(!LabWidgetStore.publish(isolated, sample.put("connectionId", "other").toString(), redraw = false))
            sample.put("connectionId", "server-" + "a".repeat(32))
            check(!LabWidgetStore.publish(isolated, sample.put("running", JSONObject.NULL).toString(), redraw = false))
            sample.put("running", 2)
            prefs.edit().putString("snapshot", "{\"schema\":2}").commit()
            check(LabWidgetStore.snapshot(isolated) == null)
            check(!LabWidgetStore.publish(isolated, sample.toString(), redraw = false))
            check(prefs.getString("snapshot", "") == "{\"schema\":2}")
            prefs.edit().putString("snapshot", "{\"schema\":1}").commit()
            check(LabWidgetStore.snapshot(isolated) == null)
            check(!LabWidgetStore.publish(isolated, sample.toString(), redraw = false))
            check(prefs.getString("snapshot", "") == "{\"schema\":1}")
            prefs.edit().putString("snapshot", "corrupt").commit()
            check(LabWidgetStore.snapshot(isolated) == null)
            check(!LabWidgetStore.publish(isolated, sample.toString(), redraw = false))
            check(prefs.getString("snapshot", "") == "corrupt")
            check(LabWidgetStore.publish(isolated, "null", redraw = false))
            check(!prefs.contains("snapshot"))
            prefs.edit().putString("connection.10", "one").putBoolean("private.10", false)
                .putString("connection.11", "two").putBoolean("private.11", true).commit()
            LabWidget().onDeleted(isolated, intArrayOf(10))
            check(!prefs.contains("connection.10") && !prefs.contains("private.10"))
            check(prefs.getString("connection.11", "") == "two" && prefs.getBoolean("private.11", false))
            prefs.edit().clear().commit()
            report.putString("result", "PASS: whitelist, schema/corruption preservation, unavailable malformed counts, explicit clearing and independent instance deletion")
            finish(0, report)
        } catch (failure: Throwable) {
            report.putString("result", "FAIL: ${failure.javaClass.simpleName} at ${failure.stackTrace.firstOrNull()} ${failure.message}")
            finish(1, report)
        }
    }
}
