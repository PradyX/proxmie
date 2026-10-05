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
import android.widget.TextView
import java.io.File
import kotlin.math.abs
import org.json.JSONArray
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
            val prefs = WidgetStore.prefs(isolated)
            prefs.edit().clear().commit()
            val sample = JSONObject().put("schema", 1)
                .put("connectionId", "server-" + "a".repeat(32)).put("name", "Fixture Lab")
                .put("status", "observed").put("checkedAt", 123456L)
                .put("running", 2).put("stopped", 1).put("unknown", 0).put("attention", 3)
                .put("password", "must-not-persist").put("url", "must-not-persist")
            check(WidgetStore.publish(isolated, sample.toString(), redraw = false))
            check(WidgetStore.snapshot(isolated)!!.getInt("running") == 2)
            check(WidgetStore.snapshot(isolated)!!.getInt("schema") == 2)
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
            // Expanded size variant fills the card without dead bands.
            var labExpandedFailure: String? = null
            runOnMainSync {
              try {
                val themed = targetContext.createConfigurationContext(targetContext.resources.configuration)
                val density = themed.resources.displayMetrics.density
                val widthPx = (240 * density).toInt()
                val heightPx = (400 * density).toInt()
                val renderingContext = object : ContextWrapper(themed) {
                    override fun getSharedPreferences(name: String, mode: Int) = prefs
                }
                val view = LabWidget.render(renderingContext, 10, 280, expanded = true).apply(themed, null)
                view.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
                view.layout(0, 0, widthPx, heightPx)
                val root = view as LinearLayout
                if (root.getChildAt(root.childCount - 1).bottom > heightPx) labExpandedFailure = "lab expanded clipped action"
                val body = root.findViewById(R.id.lab_body) as LinearLayout
                val expectedSlot = body.height / 3
                val even = body.height > 0 && (0 until body.childCount).all { abs(body.getChildAt(it).height - expectedSlot) <= 2 }
                if (!even) labExpandedFailure = "lab expanded slots did not fill"
              } catch (failure: Throwable) { labExpandedFailure = "${failure.javaClass.simpleName} ${failure.message}" }
            }
            check(labExpandedFailure == null) { labExpandedFailure!! }
            check(!WidgetStore.publish(isolated, sample.put("connectionId", "other").toString(), redraw = false))
            sample.put("connectionId", "server-" + "a".repeat(32))
            check(!WidgetStore.publish(isolated, sample.put("running", JSONObject.NULL).toString(), redraw = false))
            sample.put("running", 2)
            prefs.edit().putString("snapshot", "{\"schema\":2}").commit()
            check(WidgetStore.snapshot(isolated) == null)
            check(!WidgetStore.publish(isolated, sample.toString(), redraw = false))
            check(prefs.getString("snapshot", "") == "{\"schema\":2}")
            prefs.edit().putString("snapshot", "{\"schema\":1}").commit()
            check(WidgetStore.snapshot(isolated) == null)
            check(!WidgetStore.publish(isolated, sample.toString(), redraw = false))
            check(prefs.getString("snapshot", "") == "{\"schema\":1}")
            prefs.edit().putString("snapshot", "corrupt").commit()
            check(WidgetStore.snapshot(isolated) == null)
            check(!WidgetStore.publish(isolated, sample.toString(), redraw = false))
            check(prefs.getString("snapshot", "") == "corrupt")
            check(WidgetStore.publish(isolated, "null", redraw = false))
            check(!prefs.contains("snapshot"))
            prefs.edit().putString("connection.10", "one").putBoolean("private.10", false)
                .putString("connection.11", "two").putBoolean("private.11", true).commit()
            LabWidget().onDeleted(isolated, intArrayOf(10))
            check(!prefs.contains("connection.10") && !prefs.contains("private.10"))
            check(prefs.getString("connection.11", "") == "two" && prefs.getBoolean("private.11", false))

            // Schema 2 guests: whitelisted projection, legacy upgrade and rejection.
            prefs.edit().clear().commit()
            check(WidgetStore.publish(isolated, sample.toString(), redraw = false))
            val upgraded = WidgetStore.snapshot(isolated)!!
            check(upgraded.getInt("schema") == 2 && upgraded.isNull("guests"))
            check(!upgraded.getBoolean("guestsTruncated"))
            val guests = JSONArray()
                .put(JSONObject().put("id", "vm-100").put("kind", "vm").put("name", "Atlas").put("status", "running")
                    .put("cpu", 0.12).put("memory", 3221225472L).put("maxMemory", 4294967296L)
                    .put("url", "must-not-persist"))
                .put(JSONObject().put("id", "container-101").put("kind", "container").put("name", "Garden")
                    .put("status", "stopped").put("cpu", JSONObject.NULL).put("memory", JSONObject.NULL).put("maxMemory", JSONObject.NULL))
            val projected = JSONObject(sample.toString()).put("schema", 2).put("guests", guests).put("guestsTruncated", false)
            check(WidgetStore.publish(isolated, projected.toString(), redraw = false))
            val stored = WidgetStore.snapshot(isolated)!!
            check(stored.getInt("schema") == 2)
            check(stored.getJSONArray("guests").length() == 2)
            check(stored.getJSONArray("guests").getJSONObject(0).getDouble("cpu") == 0.12)
            check(!prefs.getString("snapshot", "")!!.contains("must-not-persist"))
            val badId = JSONObject(projected.toString())
            badId.getJSONArray("guests").getJSONObject(0).put("id", "vm-100/../settings")
            check(!WidgetStore.publish(isolated, badId.toString(), redraw = false))
            check(WidgetStore.snapshot(isolated)!!.getJSONArray("guests").length() == 2)
            val badCpu = JSONObject(projected.toString())
            badCpu.getJSONArray("guests").getJSONObject(0).put("cpu", 1.5)
            check(!WidgetStore.publish(isolated, badCpu.toString(), redraw = false))
            val huge = JSONObject(projected.toString())
            val many = JSONArray()
            for (index in 0 until 401) {
                many.put(JSONObject().put("id", "vm-$index").put("kind", "vm").put("name", "g$index").put("status", "stopped")
                    .put("cpu", JSONObject.NULL).put("memory", JSONObject.NULL).put("maxMemory", JSONObject.NULL))
            }
            huge.put("guests", many)
            check(!WidgetStore.publish(isolated, huge.toString(), redraw = false))

            // Favorites instance scope and independent deletion.
            prefs.edit().putString("favorite.20", "[\"vm-100\",\"container-101\",\"vm-404\"]")
                .putBoolean("minimal.20", false).putString("connection.20", sample.getString("connectionId"))
                .putString("favorite.21", "[\"vm-100\"]").putBoolean("minimal.21", true)
                .putString("connection.21", sample.getString("connectionId")).commit()
            check(FavoritesWidget.selected(isolated, 20) == listOf("vm-100", "container-101", "vm-404"))
            FavoritesWidget().onDeleted(isolated, intArrayOf(20))
            check(!prefs.contains("favorite.20") && !prefs.contains("minimal.20") && !prefs.contains("connection.20"))
            check(FavoritesWidget.selected(isolated, 21) == listOf("vm-100"))
            var favoritesFailure: String? = null
            runOnMainSync {
              try {
                for ((name, mode, scale, height) in listOf(
                    listOf("favorites-light", Configuration.UI_MODE_NIGHT_NO, 1f, 240),
                    listOf("favorites-dark", Configuration.UI_MODE_NIGHT_YES, 1f, 240),
                    listOf("favorites-scaled", Configuration.UI_MODE_NIGHT_NO, 2f, 600),
                    listOf("favorites-compact", Configuration.UI_MODE_NIGHT_NO, 1f, 120),
                    listOf("favorites-scaled-compact", Configuration.UI_MODE_NIGHT_NO, 2f, 240))) {
                    val config = Configuration(targetContext.resources.configuration).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or (mode as Int)
                        fontScale = scale as Float
                    }
                    val themed = targetContext.createConfigurationContext(config)
                    val density = themed.resources.displayMetrics.density
                    val widthPx = (250 * density).toInt()
                    val heightPx = ((height as Int) * density).toInt()
                    val renderingContext = object : ContextWrapper(themed) {
                        override fun getSharedPreferences(name: String, mode: Int) = prefs
                    }
                    val view = FavoritesWidget.render(renderingContext, 21, height).apply(themed, null)
                    view.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                    if (view.measuredHeight > heightPx) favoritesFailure = "$name requires ${view.measuredHeight}px; got ${heightPx}px"
                    view.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
                    view.layout(0, 0, widthPx, heightPx)
                    val root = view as LinearLayout
                    if (root.getChildAt(root.childCount - 1).bottom > heightPx) favoritesFailure = "$name clipped footer"
                    if (name == "favorites-light") {
                        // Instance 21 selects vm-100 only and hides names.
                        check((root.findViewById(R.id.favorites_name_1) as TextView).text.toString() == "VM 100")
                        check((root.findViewById(R.id.favorites_detail_1) as TextView).text.toString().contains("CPU 12%"))
                        check((root.findViewById(R.id.favorites_badge_1) as TextView).text.toString() == "RUNNING")
                        check((root.findViewById(R.id.favorites_row_2) as View).visibility == View.GONE)
                    }
                    if (name == "favorites-compact") {
                        check((root.findViewById(R.id.favorites_row_1) as View).visibility == View.VISIBLE)
                    }
                    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                    view.draw(Canvas(bitmap))
                    File(targetContext.cacheDir, "phase11-$name.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
              } catch (failure: Throwable) { favoritesFailure = "${failure.javaClass.simpleName} ${failure.message}" }
            }
            check(favoritesFailure == null) { favoritesFailure!! }
            // Expanded size variant fills the card without dead bands.
            var expandedFailure: String? = null
            runOnMainSync {
              try {
                val themed = targetContext.createConfigurationContext(targetContext.resources.configuration)
                val density = themed.resources.displayMetrics.density
                val widthPx = (250 * density).toInt()
                val heightPx = (400 * density).toInt()
                val renderingContext = object : ContextWrapper(themed) {
                    override fun getSharedPreferences(name: String, mode: Int) = prefs
                }
                val view = FavoritesWidget.render(renderingContext, 21, 320, expanded = true).apply(themed, null)
                view.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
                view.layout(0, 0, widthPx, heightPx)
                val root = view as LinearLayout
                if (root.getChildAt(root.childCount - 1).bottom > heightPx) expandedFailure = "expanded clipped footer"
                val rowsArea = (root.findViewById(R.id.favorites_rows) as LinearLayout).height
                val firstRow = (root.findViewById(R.id.favorites_row_1) as View).height
                if (rowsArea <= 0 || firstRow < rowsArea * 0.9) expandedFailure = "expanded row did not fill"
              } catch (failure: Throwable) { expandedFailure = "${failure.javaClass.simpleName} ${failure.message}" }
            }
            check(expandedFailure == null) { expandedFailure!! }

            // Schema 3 backup projection: whitelist, rejection and fixture render.
            val validBackup = JSONObject()
                .put("status", "succeeded").put("reason", JSONObject.NULL).put("coverage", "complete")
                .put("checkedAt", 123456L).put("guestId", "container-101").put("guestName", "Garden")
                .put("node", "alpha").put("startedAt", 100000L).put("endedAt", 120000L)
                .put("durationSeconds", 120L).put("url", "must-not-persist")
            val v3 = JSONObject(projected.toString()).put("schema", 3).put("backup", validBackup)
            check(WidgetStore.publish(isolated, v3.toString(), redraw = false))
            check(WidgetStore.snapshot(isolated)!!.getInt("schema") == 3)
            val storedBackup = WidgetStore.snapshot(isolated)!!.getJSONObject("backup")
            check(storedBackup.getString("status") == "succeeded" && storedBackup.getLong("durationSeconds") == 120L)
            check(!prefs.getString("snapshot", "")!!.contains("must-not-persist"))
            val badStatus = JSONObject(v3.toString())
            badStatus.getJSONObject("backup").put("status", "guessed")
            check(!WidgetStore.publish(isolated, badStatus.toString(), redraw = false))
            val badGuest = JSONObject(v3.toString())
            badGuest.getJSONObject("backup").put("guestId", "../etc")
            check(!WidgetStore.publish(isolated, badGuest.toString(), redraw = false))
            val badTime = JSONObject(v3.toString())
            badTime.getJSONObject("backup").put("endedAt", -5L)
            check(!WidgetStore.publish(isolated, badTime.toString(), redraw = false))
            check(WidgetStore.snapshot(isolated)!!.getJSONObject("backup").getString("status") == "succeeded")
            prefs.edit().putString("connection.30", sample.getString("connectionId")).putBoolean("backupPrivate.30", false).commit()
            var backupFailure: String? = null
            runOnMainSync {
              try {
                for ((name, mode, scale, height) in listOf(
                    listOf("backup-light", Configuration.UI_MODE_NIGHT_NO, 1f, 200),
                    listOf("backup-dark", Configuration.UI_MODE_NIGHT_YES, 1f, 200),
                    listOf("backup-scaled", Configuration.UI_MODE_NIGHT_NO, 2f, 300),
                    listOf("backup-compact", Configuration.UI_MODE_NIGHT_NO, 1f, 150))) {
                    val config = Configuration(targetContext.resources.configuration).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or (mode as Int)
                        fontScale = scale as Float
                    }
                    val themed = targetContext.createConfigurationContext(config)
                    val density = themed.resources.displayMetrics.density
                    val widthPx = (250 * density).toInt()
                    val heightPx = ((height as Int) * density).toInt()
                    val renderingContext = object : ContextWrapper(themed) {
                        override fun getSharedPreferences(name: String, mode: Int) = prefs
                    }
                    val view = BackupWidget.render(renderingContext, 30).apply(themed, null)
                    view.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                    if (view.measuredHeight > heightPx) backupFailure = "$name requires ${view.measuredHeight}px; got ${heightPx}px"
                    view.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
                    view.layout(0, 0, widthPx, heightPx)
                    val root = view as LinearLayout
                    if (root.getChildAt(root.childCount - 1).bottom > heightPx) backupFailure = "$name clipped footer"
                    if (name == "backup-light") {
                        check((root.findViewById(R.id.backup_headline) as TextView).text.toString() == "Backup finished")
                        check((root.findViewById(R.id.backup_detail) as TextView).text.toString().contains("Garden"))
                        check((root.findViewById(R.id.backup_coverage) as TextView).text.toString().contains("complete"))
                    }
                    val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                    view.draw(Canvas(bitmap))
                    File(targetContext.cacheDir, "phase11-$name.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
              } catch (failure: Throwable) { backupFailure = "${failure.javaClass.simpleName} ${failure.message}" }
            }
            check(backupFailure == null) { backupFailure!! }
            // Expanded backup variant fills the card and carries the timing line.
            var backupExpandedFailure: String? = null
            runOnMainSync {
              try {
                val themed = targetContext.createConfigurationContext(targetContext.resources.configuration)
                val density = themed.resources.displayMetrics.density
                val widthPx = (250 * density).toInt()
                val heightPx = (400 * density).toInt()
                val renderingContext = object : ContextWrapper(themed) {
                    override fun getSharedPreferences(name: String, mode: Int) = prefs
                }
                val view = BackupWidget.render(renderingContext, 30, expanded = true).apply(themed, null)
                view.measure(View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
                view.layout(0, 0, widthPx, heightPx)
                val root = view as LinearLayout
                if (root.getChildAt(root.childCount - 1).bottom > heightPx) backupExpandedFailure = "backup expanded clipped footer"
                val body = root.findViewById(R.id.backup_body) as LinearLayout
                val expectedSlot = body.height / 4
                val even = body.height > 0 && (0 until body.childCount).all { abs(body.getChildAt(it).height - expectedSlot) <= 2 }
                if (!even) backupExpandedFailure = "backup expanded slots did not fill"
                check((root.findViewById(R.id.backup_timing) as TextView).text.toString().contains("Started"))
              } catch (failure: Throwable) { backupExpandedFailure = "${failure.javaClass.simpleName} ${failure.message}" }
            }
            check(backupExpandedFailure == null) { backupExpandedFailure!! }
            prefs.edit().clear().commit()
            report.putString("result", "PASS: whitelist, schema/corruption preservation, unavailable malformed counts, guest projection bounds, backup projection and rejection, favorites/backup scope and deletion, independent instance deletion and fixture renders")
            finish(0, report)
        } catch (failure: Throwable) {
            report.putString("result", "FAIL: ${failure.javaClass.simpleName} at ${failure.stackTrace.firstOrNull()} ${failure.message}")
            finish(1, report)
        }
    }
}
