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
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.TextView
import com.prady.proxmie.domain.widgets.AndroidHomeWidgetContract
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/**
 * App-private widget display store shared by widget instances. Mirrors
 * Flutter's `WidgetStore`: schema 3 carries the lab projection, guest rows and
 * backup evidence; schema 1–2 records from earlier builds still load. It
 * refuses to replace a record it cannot validate, and never stores a
 * credential, route or raw failure.
 */
object WidgetStore {
    fun prefs(context: Context) =
        context.getSharedPreferences(AndroidHomeWidgetContract.Preferences, Context.MODE_PRIVATE)

    fun snapshot(context: Context): JSONObject? = try {
        prefs(context)
            .getString(AndroidHomeWidgetContract.SnapshotKey, null)
            ?.let { JSONObject(it) }
            ?.takeIf { valid(it) }
    } catch (_: Exception) {
        null
    }

    /** Returns false for invalid input or an existing unsupported record. */
    fun publish(context: Context, encoded: String?): Boolean {
        val prefs = prefs(context)
        if (encoded == null) {
            return prefs.edit().remove(AndroidHomeWidgetContract.SnapshotKey).commit()
        }
        val existing = prefs.getString(AndroidHomeWidgetContract.SnapshotKey, null)
        if (existing != null) {
            val record = try {
                JSONObject(existing)
            } catch (_: Exception) {
                null
            }
            if (record == null || !valid(record)) return false
        }
        val raw = try {
            JSONObject(encoded)
        } catch (_: Exception) {
            return false
        }
        if (!valid(raw)) return false
        val safe = JSONObject()
            .put("schema", raw.optInt("schema"))
            .put("connectionId", raw.getString("connectionId"))
            .put("name", raw.getString("name").take(80))
            .put("status", raw.getString("status"))
            .put("partial", raw.optBoolean("partial"))
        for (key in listOf("checkedAt", "running", "stopped", "unknown", "attention")) {
            val value = raw.opt(key)
            safe.put(key, if (value == null || value == JSONObject.NULL) JSONObject.NULL else value)
        }
        if (raw.optInt("schema") >= 2) {
            safe.put("guests", raw.opt("guests"))
            safe.put("guestsTruncated", raw.optBoolean("guestsTruncated"))
        }
        if (raw.optInt("schema") >= 3) {
            safe.put("backup", raw.opt("backup"))
        }
        return prefs.edit().putString(AndroidHomeWidgetContract.SnapshotKey, safe.toString()).commit()
    }

    private val connectionId = Regex("^server-[a-f0-9]{32}$")

    private val guestKey = Regex("^(vm|container)-\\d+$")

    private fun valid(raw: JSONObject): Boolean {
        val schema = raw.optInt("schema")
        if (schema !in 1..3) return false
        if (!raw.optString("connectionId").matches(connectionId)) return false
        if (raw.optString("status") !in setOf("observed", "lastKnown", "unavailable")) return false
        if (raw.opt("name") !is String || raw.optString("name").length > 80) return false
        if (raw.opt("partial") !is Boolean) return false
        if (!raw.isNull("checkedAt") && raw.optLong("checkedAt", -1) <= 0) return false
        for (key in listOf("running", "stopped", "unknown", "attention")) {
            val value = raw.opt(key)
            if (value == null || value == JSONObject.NULL) continue
            if (value !is Number || value.toLong() < 0) return false
        }
        if (schema >= 2) {
            if (!raw.has("guests") || !raw.has("guestsTruncated")) return false
            if (raw.opt("guestsTruncated") !is Boolean) return false
            if (!raw.isNull("guests")) {
                val guests = raw.optJSONArray("guests") ?: return false
                if (guests.length() > 150) return false
                for (index in 0 until guests.length()) {
                    if (!validGuest(guests.optJSONObject(index) ?: return false)) return false
                }
            }
        }
        if (schema >= 3) {
            if (!raw.has("backup")) return false
            if (!raw.isNull("backup") && !validBackup(raw.optJSONObject("backup") ?: return false)) {
                return false
            }
        }
        return true
    }

    private fun validGuest(raw: JSONObject): Boolean {
        if (!raw.optString("id").matches(guestKey)) return false
        if (raw.optString("kind") !in setOf("vm", "container")) return false
        if (raw.optString("status") !in setOf("running", "stopped", "unknown")) return false
        if (raw.opt("name") !is String || raw.optString("name").length > 80) return false
        if (!numberOrNull(raw.opt("cpu"))) return false
        val cpu = raw.opt("cpu")
        if (cpu is Number && (cpu.toDouble() < 0 || cpu.toDouble() > 1)) return false
        for (key in listOf("memory", "maxMemory")) {
            val value = raw.opt(key)
            if (value == null || value == JSONObject.NULL) continue
            if (value !is Number || value.toLong() < 0) return false
        }
        return true
    }

    private fun validBackup(raw: JSONObject): Boolean {
        if (raw.optString("status") !in setOf(
                "running", "succeeded", "warning", "failed", "unknown", "unavailable",
            )
        ) {
            return false
        }
        if (!raw.isNull("reason") && raw.optString("reason") !in setOf("permission", "unreachable", "unknown")) {
            return false
        }
        if (raw.optString("coverage") !in setOf("complete", "partial", "unknown")) return false
        if (!raw.isNull("guestId") && !raw.optString("guestId").matches(guestKey)) return false
        if (!raw.isNull("guestName") &&
            (raw.opt("guestName") !is String || raw.optString("guestName").length > 80)
        ) {
            return false
        }
        if (!raw.isNull("node") && (raw.opt("node") !is String || raw.optString("node").length > 64)) {
            return false
        }
        for (key in listOf("checkedAt", "startedAt", "endedAt")) {
            val value = raw.opt(key)
            if (value == null || value == JSONObject.NULL) continue
            if (value !is Number || value.toLong() <= 0) return false
        }
        val duration = raw.opt("durationSeconds")
        if (duration != null && duration != JSONObject.NULL &&
            (duration !is Number || duration.toLong() < 0)
        ) {
            return false
        }
        return true
    }

    private fun numberOrNull(value: Any?): Boolean =
        value == null || value == JSONObject.NULL || value is Number
}

/**
 * Resizable lab status widget, a port of Flutter's `LabWidget`. It renders the
 * last foreground check only; it owns no network client and its Refresh action
 * opens the app, where the shared inventory read runs.
 */
class LabWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        ids.forEach { update(context, it) }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        id: Int,
        options: Bundle,
    ) = update(context, id)

    override fun onDeleted(context: Context, ids: IntArray) {
        val edit = WidgetStore.prefs(context).edit()
        ids.forEach { edit.remove("connection.$it").remove("private.$it") }
        edit.commit()
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == AndroidHomeWidgetContract.ActionSnapshot) {
            val clear = intent.getBooleanExtra(AndroidHomeWidgetContract.ExtraClear, false)
            WidgetStore.publish(
                context,
                if (clear) null else intent.getStringExtra(AndroidHomeWidgetContract.ExtraSnapshot),
            )
            updateAll(context)
            FavoritesWidget.updateAll(context)
            BackupWidget.updateAll(context)
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, LabWidget::class.java))
                .forEach { update(context, it) }
        }

        fun update(context: Context, id: Int) {
            val manager = AppWidgetManager.getInstance(context)
            manager.updateAppWidget(id, views(context, id, manager.getAppWidgetOptions(id)))
        }

        private fun views(context: Context, id: Int, options: Bundle): RemoteViews {
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 240)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 240)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return render(context, id, height)
            // Size-mapped variants let the launcher re-pick the right layout after
            // a resize instead of trusting a stale height. The expanded variant goes
            // in first so an identical reported size cannot collapse the map.
            val mapped = LinkedHashMap<SizeF, RemoteViews>()
            mapped[SizeF(maxOf(width, 240).toFloat(), 280f)] =
                render(context, id, 280, expanded = true)
            if (width < 240 || height < 280) {
                mapped[SizeF(width.toFloat(), height.toFloat())] = render(context, id, height)
            }
            return RemoteViews(mapped)
        }

        fun render(
            context: Context,
            id: Int,
            heightDp: Int = AppWidgetManager.getInstance(context)
                .getAppWidgetOptions(id)
                .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 240),
            expanded: Boolean = false,
        ): RemoteViews {
            val prefs = WidgetStore.prefs(context)
            val connection = prefs.getString("connection.$id", null)
            val snapshot = WidgetStore.snapshot(context)
                ?.takeIf { it.optString("connectionId") == connection }
            val minimal = prefs.getBoolean("private.$id", true)
            val views = RemoteViews(
                context.packageName,
                if (expanded) R.layout.lab_widget_expanded else R.layout.lab_widget,
            )
            views.setTextViewText(
                R.id.lab_title,
                if (minimal) "Proxmie · Lab" else snapshot?.optString("name") ?: "Proxmie · Lab",
            )
            val checked = snapshot?.optLong("checkedAt", -1) ?: -1
            val age = System.currentTimeMillis() - checked
            val current = snapshot?.optString("status") == "observed" &&
                checked > 0 && age in 0 until 180_000
            val available = snapshot != null &&
                snapshot.optString("status") != "unavailable" && checked > 0
            views.setTextViewText(
                R.id.lab_status,
                if (!available) {
                    "Unavailable · open Proxmie"
                } else if (current) {
                    "Last-known · connected at check"
                } else {
                    "Last-known · open to check"
                },
            )
            views.setTextViewText(
                R.id.lab_counts,
                if (!available) {
                    "VM/LXC counts unavailable"
                } else {
                    "${snapshot.optInt("running")} running · " +
                        "${snapshot.optInt("stopped")} stopped\n" +
                        "${snapshot.optInt("unknown")} unknown" +
                        if (snapshot.optBoolean("partial")) " · partial read" else ""
                },
            )
            views.setTextViewText(
                R.id.lab_attention,
                if (current && !snapshot.isNull("attention")) {
                    "At check: ${snapshot.optInt("attention")} attention items"
                } else {
                    "Attention unknown"
                },
            )
            views.setTextViewText(
                R.id.lab_time,
                if (checked > 0) {
                    "Checked ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(checked))}\n" +
                        "Foreground reads · refresh opens app"
                } else {
                    "No usable check · refresh opens app"
                },
            )
            val fontScale = context.resources.configuration.fontScale
            val compact = !expanded && fontScale > 1.3f && heightDp < (270 * fontScale)
            if (compact) {
                // A small allocation at large text must not cut off the action.
                views.setViewVisibility(R.id.lab_title, View.GONE)
                views.setTextViewText(R.id.lab_status, if (available) "Last-known" else "Unavailable")
                views.setTextViewText(R.id.lab_counts, "Resize for details")
                views.setViewVisibility(R.id.lab_attention, View.GONE)
                views.setTextViewText(
                    R.id.lab_time,
                    if (checked > 0) {
                        "Checked ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(checked))}"
                    } else {
                        "No usable check"
                    },
                )
                views.setTextViewText(R.id.lab_refresh, "Open")
            }
            views.setOnClickPendingIntent(R.id.lab_root, open(context, id, refresh = false))
            views.setOnClickPendingIntent(R.id.lab_refresh, open(context, id, refresh = true))
            return views
        }

        private fun open(context: Context, id: Int, refresh: Boolean): PendingIntent {
            val target = Intent(context, MainActivity::class.java).apply {
                action = "com.prady.proxmie.WIDGET.LAB.$id.$refresh"
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("proxmie.widgetId", id)
                putExtra("proxmie.widgetRefresh", refresh)
            }
            return PendingIntent.getActivity(
                context,
                id * 2 + if (refresh) 1 else 0,
                target,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}

/**
 * Configuration is a foreground-only privacy choice: which server the widget
 * is bound to is the one that produced the current projection, and the server
 * name can be hidden. Copy is taken verbatim from Flutter's
 * `LabWidgetConfiguration`.
 */
class LabWidgetConfiguration : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setResult(RESULT_CANCELED)
        val id = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        )
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val snapshot = WidgetStore.snapshot(this)
        val prefs = WidgetStore.prefs(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        layout.addView(TextView(this).apply { text = "Proxmie Lab status"; textSize = 24f })
        layout.addView(
            TextView(this).apply {
                text = "Uses the last foreground check. Refresh opens Proxmie; no background " +
                    "network checks. Launcher content is visible to others."
            },
        )
        if (snapshot == null) {
            layout.addView(
                TextView(this).apply {
                    text = "Open Proxmie and connect a server before adding this widget."
                },
            )
        } else {
            layout.addView(TextView(this).apply { text = "Server: ${snapshot.optString("name")}" })
            val privacy = CheckBox(this).apply {
                text = "Hide server name (counts only)"
                isChecked = prefs.getBoolean("private.$id", true)
            }
            layout.addView(privacy)
            layout.addView(
                Button(this).apply {
                    text = "Save widget"
                    setOnClickListener {
                        // Re-check scope: removal or identity changes while configuring
                        // cannot revive data for a server the widget no longer owns.
                        val current = WidgetStore.snapshot(this@LabWidgetConfiguration)
                        if (current?.optString("connectionId") != snapshot.optString("connectionId")) {
                            finish()
                            return@setOnClickListener
                        }
                        if (prefs.edit()
                                .putString("connection.$id", snapshot.getString("connectionId"))
                                .putBoolean("private.$id", privacy.isChecked)
                                .commit()
                        ) {
                            LabWidget.update(this@LabWidgetConfiguration, id)
                            setResult(
                                RESULT_OK,
                                Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                            )
                        }
                        finish()
                    }
                },
            )
        }
        setContentView(layout)
    }
}

/** Intent contract shared with [MainActivity]; no credentials or routes here. */
object AndroidWidgetRoute {
    private val ActionPrefixes = listOf(
        "com.prady.proxmie.WIDGET.LAB.",
        "com.prady.proxmie.WIDGET.FAVORITES.",
        "com.prady.proxmie.WIDGET.BACKUP.",
    )

    /** Returns true when this intent came from one of the lab widgets. */
    fun handle(context: Context, intent: Intent?): Boolean {
        val action = intent?.action ?: return false
        if (ActionPrefixes.none { action.startsWith(it) }) return false
        val id = intent.getIntExtra("proxmie.widgetId", AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return true
        val connectionId = WidgetStore.prefs(context).getString("connection.$id", null)
            ?: return true
        val refresh = intent.getBooleanExtra("proxmie.widgetRefresh", false)
        val guest = intent.getStringExtra("proxmie.widgetGuest")
        runCatching {
            org.koin.core.context.GlobalContext.get()
                .get<com.prady.proxmie.presentation.navigation.WidgetLaunch>()
                .request(refresh, connectionId, guest)
        }
        return true
    }
}
