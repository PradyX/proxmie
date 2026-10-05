package com.prady.proxmie

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.*
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/**
 * App-private widget display store shared by widget instances. The preference
 * file name is retained from the Lab status increment; schema 2 adds the
 * bounded guest projection used by the favorites widget and schema 3 adds the
 * observed backup result used by the backup widget. No credentials, transport
 * or power API lives here.
 */
object WidgetStore {
    fun prefs(context: Context) = context.getSharedPreferences("proxmie.lab_widget.v1", Context.MODE_PRIVATE)
    fun snapshot(context: Context): JSONObject? = try {
        JSONObject(prefs(context).getString("snapshot", "")!!).takeIf { valid(it) }
    } catch (_: Exception) { null }
    private val guestKey = Regex("^(vm|container)-\\d+$")
    private fun valid(raw: JSONObject): Boolean {
        val schema = raw.optInt("schema")
        if (schema !in listOf(1, 2, 3)) return false
        if (!raw.optString("connectionId").matches(Regex("server-[a-f0-9]{32}")) ||
            raw.optString("status") !in listOf("observed", "lastKnown", "unavailable")) return false
        if (!raw.isNull("checkedAt")) {
            if (raw.optLong("checkedAt", -1) <= 0) return false
            for (key in listOf("running", "stopped", "unknown")) if (raw.isNull(key) || raw.optLong(key, -1) < 0) return false
        }
        if (schema == 1) return true
        if (!raw.has("guests") || !raw.has("guestsTruncated")) return false
        if (!raw.isNull("guests")) {
            val guests = raw.optJSONArray("guests") ?: return false
            if (guests.length() > 400) return false
            for (index in 0 until guests.length()) {
                val guest = guests.optJSONObject(index) ?: return false
                if (!validGuest(guest)) return false
            }
        }
        if (schema == 2) return true
        if (!raw.has("backup")) return false
        if (raw.isNull("backup")) return true
        return validBackup(raw.optJSONObject("backup") ?: return false)
    }
    private fun validBackup(raw: JSONObject): Boolean {
        if (raw.optString("status") !in listOf("running", "succeeded", "warning", "failed", "unknown", "unavailable")) return false
        if (!raw.isNull("reason") && raw.optString("reason") !in listOf("permission", "unreachable", "unknown")) return false
        if (raw.optString("coverage") !in listOf("complete", "partial", "unknown")) return false
        if (!raw.isNull("guestId") && !raw.optString("guestId").matches(guestKey)) return false
        if (!raw.isNull("guestName") && (raw.opt("guestName") !is String || raw.optString("guestName").length > 80)) return false
        if (!raw.isNull("node") && (raw.opt("node") !is String || raw.optString("node").length > 64)) return false
        for (key in listOf("startedAt", "endedAt", "checkedAt")) {
            val value = raw.opt(key)
            if (!numberOrNull(value) || (value is Number && value.toLong() <= 0)) return false
        }
        val duration = raw.opt("durationSeconds")
        return numberOrNull(duration) && (duration !is Number || duration.toLong() >= 0)
    }
    private fun validGuest(raw: JSONObject): Boolean {
        if (!raw.optString("id").matches(guestKey)) return false
        if (raw.optString("kind") !in listOf("vm", "container")) return false
        if (raw.optString("status") !in listOf("running", "stopped", "unknown")) return false
        if (raw.opt("name") !is String || raw.optString("name").length > 80) return false
        if (!numberOrNull(raw.opt("cpu")) || !numberOrNull(raw.opt("memory")) || !numberOrNull(raw.opt("maxMemory"))) return false
        val cpu = raw.opt("cpu")
        if (cpu is Number && (cpu.toDouble() < 0 || cpu.toDouble() > 1)) return false
        for (key in listOf("memory", "maxMemory")) {
            val value = raw.opt(key)
            if (value is Number && value.toLong() < 0) return false
        }
        return true
    }
    private fun numberOrNull(value: Any?): Boolean = value == null || value == JSONObject.NULL || value is Number
    fun publish(context: Context, encoded: String, redraw: Boolean = true): Boolean {
        val prefs = prefs(context)
        if (encoded == "null") {
            val removed = prefs.edit().remove("snapshot").commit()
            if (removed && redraw) { LabWidget.updateAll(context); FavoritesWidget.updateAll(context); BackupWidget.updateAll(context) }
            return removed
        }
        val existing = prefs.getString("snapshot", null)
        // Preserve unsupported/corrupt records rather than silently replacing them.
        if (existing != null) {
            val record = try { JSONObject(existing) } catch (_: Exception) { null }
            if (record == null || !valid(record)) return false
        }
        run {
            val raw = try { JSONObject(encoded) } catch (_: Exception) { return false }
            if (!valid(raw)) return false
            val schema = if (raw.optInt("schema", 1) >= 3) 3 else 2
            val safe = JSONObject().put("schema", schema).put("connectionId", raw.getString("connectionId"))
                .put("name", raw.optString("name").take(80))
                .put("status", raw.optString("status").takeIf { it in listOf("observed", "lastKnown", "unavailable") } ?: "unavailable")
                .put("partial", raw.optBoolean("partial"))
                .put("guestsTruncated", raw.optBoolean("guestsTruncated"))
            for (key in listOf("checkedAt", "running", "stopped", "unknown", "attention")) {
                val value = raw.optLong(key, -1)
                safe.put(key, if (value >= 0) value else JSONObject.NULL)
            }
            if (raw.isNull("backup")) safe.put("backup", JSONObject.NULL) else {
                val backup = raw.getJSONObject("backup")
                val out = JSONObject().put("status", backup.getString("status")).put("coverage", backup.getString("coverage"))
                    .put("reason", if (backup.isNull("reason")) JSONObject.NULL else backup.getString("reason"))
                    .put("guestId", if (backup.isNull("guestId")) JSONObject.NULL else backup.getString("guestId"))
                    .put("guestName", if (backup.isNull("guestName")) JSONObject.NULL else backup.getString("guestName").take(80))
                    .put("node", if (backup.isNull("node")) JSONObject.NULL else backup.getString("node").take(64))
                    .put("durationSeconds", if (backup.isNull("durationSeconds")) JSONObject.NULL else backup.getLong("durationSeconds"))
                for (key in listOf("startedAt", "endedAt", "checkedAt")) {
                    out.put(key, if (backup.isNull(key)) JSONObject.NULL else backup.getLong(key))
                }
                safe.put("backup", out)
            }
            if (raw.isNull("guests")) safe.put("guests", JSONObject.NULL) else {
                val source = raw.getJSONArray("guests")
                val guests = JSONArray()
                for (index in 0 until source.length()) {
                    val guest = source.getJSONObject(index)
                    guests.put(
                        JSONObject().put("id", guest.getString("id")).put("kind", guest.getString("kind"))
                            .put("name", guest.getString("name").take(80)).put("status", guest.getString("status"))
                            .put("cpu", if (guest.isNull("cpu")) JSONObject.NULL else guest.getDouble("cpu"))
                            .put("memory", if (guest.isNull("memory")) JSONObject.NULL else guest.getLong("memory"))
                            .put("maxMemory", if (guest.isNull("maxMemory")) JSONObject.NULL else guest.getLong("maxMemory"))
                    )
                }
                safe.put("guests", guests)
            }
            if (!prefs.edit().putString("snapshot", safe.toString()).commit()) return false
        }
        if (redraw) { LabWidget.updateAll(context); FavoritesWidget.updateAll(context); BackupWidget.updateAll(context) }
        return true
    }
}

class LabWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = ids.forEach { update(context, it) }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = update(context, id)
    override fun onDeleted(context: Context, ids: IntArray) {
        val edit = WidgetStore.prefs(context).edit()
        ids.forEach { edit.remove("connection.$it").remove("private.$it") }
        edit.commit()
    }
    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, LabWidget::class.java)).forEach { update(context, it) }
        }
        fun update(context: Context, id: Int) {
            val manager = AppWidgetManager.getInstance(context)
            manager.updateAppWidget(id, views(context, id, manager.getAppWidgetOptions(id)))
        }
        private fun views(context: Context, id: Int, options: Bundle): RemoteViews {
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 240)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 240)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return render(context, id, height)
            // Size-mapped variants let the launcher re-pick the right layout for the
            // actual size, including after a resize, instead of trusting a stale height.
            // The expanded variant goes in first so an identical reported size cannot
            // collapse the map and drop it; the compact entry is skipped only then.
            val mapped = LinkedHashMap<SizeF, RemoteViews>()
            mapped[SizeF(maxOf(width, 240).toFloat(), 280f)] = render(context, id, 280, expanded = true)
            if (width < 240 || height < 280) mapped[SizeF(width.toFloat(), height.toFloat())] = render(context, id, height)
            return RemoteViews(mapped)
        }
        fun render(context: Context, id: Int, heightDp: Int = AppWidgetManager.getInstance(context).getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 240), expanded: Boolean = false): RemoteViews {
            val prefs = WidgetStore.prefs(context)
            val connection = prefs.getString("connection.$id", null)
            val snapshot = WidgetStore.snapshot(context)?.takeIf { it.optString("connectionId") == connection }
            val minimal = prefs.getBoolean("private.$id", true)
            val views = RemoteViews(context.packageName, if (expanded) R.layout.lab_widget_expanded else R.layout.lab_widget)
            views.setTextViewText(R.id.lab_title, if (minimal) "Proxmie · Lab" else snapshot?.optString("name") ?: "Proxmie · Lab")
            val checked = snapshot?.optLong("checkedAt", -1) ?: -1
            val age = System.currentTimeMillis() - checked
            val current = snapshot?.optString("status") == "observed" && checked > 0 && age in 0 until 180000
            val available = snapshot != null && snapshot.optString("status") != "unavailable" && checked > 0
            views.setTextViewText(R.id.lab_status, if (!available) "Unavailable · open Proxmie" else if (current) "Last-known · connected at check" else "Last-known · open to check")
            views.setTextViewText(R.id.lab_counts, if (available) {
                "${snapshot!!.optInt("running")} running · ${snapshot.optInt("stopped")} stopped\n${snapshot.optInt("unknown")} unknown" + if (snapshot.optBoolean("partial")) " · partial read" else ""
            } else "VM/LXC counts unavailable")
            views.setTextViewText(R.id.lab_attention, if (current && !snapshot!!.isNull("attention")) "At check: ${snapshot.optInt("attention")} attention items" else "Attention unknown")
            views.setTextViewText(R.id.lab_time, if (checked > 0) "Checked ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(checked))}\nForeground reads · refresh opens app" else "No usable check · refresh opens app")
            val compact = !expanded && context.resources.configuration.fontScale > 1.3f &&
                heightDp < (270 * context.resources.configuration.fontScale)
            if (compact) {
                // A small launcher allocation at large text must not cut off the action.
                views.setViewVisibility(R.id.lab_title, View.GONE)
                views.setTextViewText(R.id.lab_status, if (available) "Last-known" else "Unavailable")
                views.setTextViewText(R.id.lab_counts, "Resize for details")
                views.setViewVisibility(R.id.lab_attention, View.GONE)
                views.setTextViewText(R.id.lab_time, if (checked > 0) "Checked ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(checked))}" else "No usable check")
                views.setTextViewText(R.id.lab_refresh, "Open")
            }
            fun open(refresh: Boolean): PendingIntent {
                val target = Intent(context, MainActivity::class.java).apply {
                    action = "com.prady.proxmie.WIDGET.$id.$refresh"
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra("proxmie.widgetId", id)
                    putExtra("proxmie.widgetRefresh", refresh)
                }
                return PendingIntent.getActivity(context, id * 2 + if (refresh) 1 else 0, target, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
            views.setOnClickPendingIntent(R.id.lab_root, open(false))
            views.setOnClickPendingIntent(R.id.lab_refresh, open(true))
            return views
        }
    }
}

class LabWidgetConfiguration : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setResult(RESULT_CANCELED)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        val snapshot = WidgetStore.snapshot(this)
        val prefs = WidgetStore.prefs(this)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 32, 32, 32) }
        layout.addView(TextView(this).apply { text = "Proxmie Lab status"; textSize = 24f })
        layout.addView(TextView(this).apply { text = "Uses the last foreground check. Refresh opens Proxmie; no background network checks. Launcher content is visible to others." })
        if (snapshot == null) {
            layout.addView(TextView(this).apply { text = "Open Proxmie and connect a server before adding this widget." })
        } else {
            layout.addView(TextView(this).apply { text = "Server: ${snapshot.optString("name")}" })
            val privacy = CheckBox(this).apply { text = "Hide server name (counts only)"; isChecked = prefs.getBoolean("private.$id", true) }
            layout.addView(privacy)
            layout.addView(Button(this).apply {
                text = "Save widget"
                setOnClickListener {
                    // Re-check scope: removal or identity changes while configuring cannot revive data.
                    val current = WidgetStore.snapshot(this@LabWidgetConfiguration)
                    if (current?.optString("connectionId") != snapshot.optString("connectionId")) { finish(); return@setOnClickListener }
                    if (prefs.edit().putString("connection.$id", snapshot.getString("connectionId")).putBoolean("private.$id", privacy.isChecked).commit()) {
                        LabWidget.update(this@LabWidgetConfiguration, id)
                        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                    }
                    finish()
                }
            })
        }
        setContentView(layout)
    }
}
