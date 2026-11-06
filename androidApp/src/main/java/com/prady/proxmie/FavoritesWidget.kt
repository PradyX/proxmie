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
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/**
 * Resizable VM/LXC favorites widget, a port of Flutter's `FavoritesWidget`.
 * It renders the shared schema-3 display projection only: row taps open the
 * app's normal detail screen rather than executing anything on the server.
 */
class FavoritesWidget : AppWidgetProvider() {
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
        ids.forEach { edit.remove("favorite.$it").remove("minimal.$it").remove("connection.$it") }
        edit.commit()
    }

    companion object {
        const val MAX_FAVORITES = 4
        private val guestKey = Regex("^(vm|container)-\\d+$")
        private val rows = intArrayOf(
            R.id.favorites_row_1, R.id.favorites_row_2, R.id.favorites_row_3, R.id.favorites_row_4,
        )
        private val dots = intArrayOf(
            R.id.favorites_dot_1, R.id.favorites_dot_2, R.id.favorites_dot_3, R.id.favorites_dot_4,
        )
        private val names = intArrayOf(
            R.id.favorites_name_1, R.id.favorites_name_2, R.id.favorites_name_3, R.id.favorites_name_4,
        )
        private val details = intArrayOf(
            R.id.favorites_detail_1, R.id.favorites_detail_2, R.id.favorites_detail_3,
            R.id.favorites_detail_4,
        )
        private val badges = intArrayOf(
            R.id.favorites_badge_1, R.id.favorites_badge_2, R.id.favorites_badge_3,
            R.id.favorites_badge_4,
        )

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, FavoritesWidget::class.java))
                .forEach { update(context, it) }
        }

        fun update(context: Context, id: Int) {
            val manager = AppWidgetManager.getInstance(context)
            manager.updateAppWidget(id, views(context, id, manager.getAppWidgetOptions(id)))
        }

        private fun views(context: Context, id: Int, options: Bundle): RemoteViews {
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return render(context, id, height)
            // Size-mapped variants let the launcher re-pick the right layout after
            // a resize instead of trusting a stale height. The weighted variant goes
            // in first so an identical reported size cannot collapse the map.
            val mapped = LinkedHashMap<SizeF, RemoteViews>()
            mapped[SizeF(maxOf(width, 250).toFloat(), 320f)] = render(context, id, 320, true)
            if (width < 250 || height < 320) {
                mapped[SizeF(width.toFloat(), height.toFloat())] = render(context, id, height)
            }
            return RemoteViews(mapped)
        }

        fun selected(context: Context, id: Int): List<String> {
            val raw = WidgetStore.prefs(context).getString("favorite.$id", null) ?: return emptyList()
            return try {
                val array = JSONArray(raw)
                (0 until array.length()).mapNotNull { index ->
                    (array.opt(index) as? String)?.takeIf { it.matches(guestKey) }
                }.take(MAX_FAVORITES)
            } catch (_: Exception) {
                emptyList()
            }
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
            val minimal = prefs.getBoolean("minimal.$id", false)
            val selection = selected(context, id)
            val observed = HashMap<String, JSONObject>()
            snapshot?.optJSONArray("guests")?.let { array ->
                for (index in 0 until array.length()) {
                    array.optJSONObject(index)?.let { observed[it.optString("id")] = it }
                }
            }
            val views = RemoteViews(
                context.packageName,
                if (expanded) R.layout.favorites_widget_expanded else R.layout.favorites_widget,
            )
            views.setTextViewText(
                R.id.favorites_title,
                if (minimal) "Proxmie · Favorites" else snapshot?.optString("name") ?: "Proxmie · Favorites",
            )
            val checked = snapshot?.optLong("checkedAt", -1) ?: -1
            val age = System.currentTimeMillis() - checked
            val current = snapshot?.optString("status") == "observed" &&
                checked > 0 && age in 0 until 180_000
            val available = snapshot != null &&
                snapshot.optString("status") != "unavailable" && checked > 0
            views.setTextViewText(
                R.id.favorites_status,
                if (!available) {
                    "Unavailable · open Proxmie"
                } else if (current) {
                    "Last-known · checked ${dateTime(checked)}"
                } else {
                    "Last-known · open to check"
                },
            )
            // Show only the rows the current launcher allocation can hold honestly
            // and let the visible ones spread into the available height.
            val scale = context.resources.configuration.fontScale.coerceIn(1f, 2f)
            val chromeDp = (62 * scale + 16).toInt()
            val minRowDp = (30 * scale).toInt()
            val maxRowDp = (48 * scale).toInt()
            val rowsFit = if (expanded) {
                MAX_FAVORITES
            } else {
                ((heightDp - chromeDp) / minRowDp).coerceIn(1, MAX_FAVORITES)
            }
            val visible = minOf(selection.size, rowsFit)
            // Leave a little slack so the measured widget stays inside its allocation.
            val rowHeightPx = if (visible == 0) {
                0
            } else {
                (minOf(
                    maxRowDp,
                    maxOf(minRowDp, (heightDp - chromeDp - 6) / visible),
                ) * context.resources.displayMetrics.density).toInt()
            }
            // A one-row allocation keeps the status label instead of the footer note.
            views.setViewVisibility(
                R.id.favorites_footer,
                if (!expanded && rowsFit <= 1) View.GONE else View.VISIBLE,
            )
            for (index in 0 until MAX_FAVORITES) {
                if (index >= visible) {
                    views.setViewVisibility(rows[index], View.GONE)
                    continue
                }
                views.setViewVisibility(rows[index], View.VISIBLE)
                if (!expanded) views.setInt(rows[index], "setMinimumHeight", rowHeightPx)
                val guestId = selection[index]
                val guest = observed[guestId]
                val status = guest?.optString("status") ?: ""
                views.setInt(
                    dots[index],
                    "setBackgroundResource",
                    when {
                        guest == null -> R.drawable.widget_dot_unknown
                        status == "running" -> R.drawable.widget_dot_running
                        status == "stopped" -> R.drawable.widget_dot_stopped
                        else -> R.drawable.widget_dot_unknown
                    },
                )
                views.setTextViewText(
                    names[index],
                    if (guest == null || minimal) label(guestId) else guest.optString("name"),
                )
                views.setTextViewText(
                    details[index],
                    if (guest == null) "Unavailable at last check" else detail(guest, minimal),
                )
                views.setTextViewText(badges[index], if (guest == null) "" else status.uppercase())
                views.setTextColor(
                    badges[index],
                    ContextCompat.getColor(
                        context,
                        when (status) {
                            "running" -> R.color.widget_running
                            "stopped" -> R.color.widget_stopped
                            else -> R.color.widget_unknown
                        },
                    ),
                )
                views.setOnClickPendingIntent(
                    rows[index],
                    open(context, id, guestId, false, index),
                )
            }
            val hidden = (selection.size - rowsFit).coerceAtLeast(0)
            views.setTextViewText(
                R.id.favorites_footer,
                when {
                    selection.isEmpty() -> "No favorites selected · reconfigure this widget"
                    hidden > 0 -> "+$hidden more · resize this widget"
                    else -> "Last-known data · templates excluded"
                },
            )
            views.setOnClickPendingIntent(R.id.favorites_root, open(context, id, null, false, 6))
            views.setOnClickPendingIntent(R.id.favorites_refresh, open(context, id, null, true, 7))
            return views
        }

        private fun label(guestId: String): String {
            val parts = guestId.split("-", limit = 2)
            val kind = if (parts.firstOrNull() == "vm") "VM" else "LXC"
            return "$kind ${parts.getOrNull(1) ?: ""}".trim()
        }

        private fun detail(guest: JSONObject, minimal: Boolean): String {
            val kind = if (guest.optString("kind") == "vm") "VM" else "LXC"
            val status = guest.optString("status")
            val parts = mutableListOf<String>()
            if (!minimal) parts += kind
            if (status == "running") {
                if (!guest.isNull("cpu")) {
                    parts += "CPU ${(guest.optDouble("cpu", 0.0) * 100).roundToInt()}%"
                }
                if (!guest.isNull("memory") && !guest.isNull("maxMemory") &&
                    guest.optLong("maxMemory") > 0
                ) {
                    parts += "${gigabytes(guest.optLong("memory"))}/" +
                        "${gigabytes(guest.optLong("maxMemory"))} GB"
                }
                if (parts.isEmpty()) parts += "running"
            } else {
                parts += "no current usage"
            }
            return parts.joinToString(" · ")
        }

        private fun gigabytes(bytes: Long): String =
            "%.1f".format(bytes / 1_073_741_824.0)

        private fun dateTime(epoch: Long): String =
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(epoch))

        private fun open(
            context: Context,
            id: Int,
            guest: String?,
            refresh: Boolean,
            slot: Int,
        ): PendingIntent {
            val target = Intent(context, MainActivity::class.java).apply {
                action = "com.prady.proxmie.WIDGET.FAVORITES.$id.${guest ?: "root"}.$refresh"
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("proxmie.widgetId", id)
                putExtra("proxmie.widgetRefresh", refresh)
                if (guest != null) putExtra("proxmie.widgetGuest", guest)
            }
            return PendingIntent.getActivity(
                context,
                1000 + id * 8 + slot,
                target,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}

/**
 * Configuration is Flutter's favorites picker: up to four VMs/LXCs from the
 * last observed projection, and a choice to hide their names.
 */
class FavoritesWidgetConfiguration : Activity() {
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
        layout.addView(TextView(this).apply { text = "Proxmie favorites"; textSize = 24f })
        layout.addView(
            TextView(this).apply {
                text = "Pick up to ${FavoritesWidget.MAX_FAVORITES} VMs/LXCs. Names appear on your " +
                    "home screen unless you hide them. Rows open the matching detail screen; " +
                    "nothing is changed on the server."
            },
        )
        // Weighted so a long guest list scrolls instead of pushing Save off-screen.
        val body = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(list)
        val guests = snapshot?.optJSONArray("guests")
        if (snapshot == null || guests == null || guests.length() == 0) {
            list.addView(
                TextView(this).apply {
                    text = "No VM/LXC inventory has been observed yet. Open Proxmie, connect " +
                        "and refresh, then add this widget."
                },
            )
            layout.addView(body)
            setContentView(layout)
            return
        }
        if (snapshot.optBoolean("guestsTruncated")) {
            list.addView(
                TextView(this).apply {
                    text = "This server reports more VMs/LXCs than the widget can list; only " +
                        "the first entries are shown."
                },
            )
        }
        val existing = FavoritesWidget.selected(this, id)
        val boxes = mutableListOf<Pair<String, CheckBox>>()
        for (index in 0 until guests.length()) {
            val guest = guests.optJSONObject(index) ?: continue
            val key = guest.optString("id")
            val kind = if (guest.optString("kind") == "vm") "VM" else "LXC"
            val box = CheckBox(this).apply {
                text = "${guest.optString("name")} — $kind · ${guest.optString("status")}"
                isChecked = key in existing
            }
            box.setOnCheckedChangeListener { _, checked ->
                if (checked && boxes.count { it.second.isChecked } > FavoritesWidget.MAX_FAVORITES) {
                    box.isChecked = false
                    Toast.makeText(
                        this,
                        "Up to ${FavoritesWidget.MAX_FAVORITES} favorites.",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            boxes += key to box
            list.addView(box)
        }
        val minimal = CheckBox(this).apply {
            text = "Hide guest names (show type and status only)"
            isChecked = prefs.getBoolean("minimal.$id", false)
        }
        layout.addView(body)
        layout.addView(minimal)
        layout.addView(
            Button(this).apply {
                text = "Save widget"
                setOnClickListener {
                    val chosen = boxes.filter { it.second.isChecked }.map { it.first }
                    if (chosen.isEmpty()) {
                        Toast.makeText(
                            this@FavoritesWidgetConfiguration,
                            "Pick at least one VM or LXC.",
                            Toast.LENGTH_SHORT,
                        ).show()
                        return@setOnClickListener
                    }
                    // Re-check scope: removal or identity changes while configuring
                    // cannot revive data for a server the widget no longer owns.
                    val current = WidgetStore.snapshot(this@FavoritesWidgetConfiguration)
                    if (current?.optString("connectionId") != snapshot.optString("connectionId")) {
                        finish()
                        return@setOnClickListener
                    }
                    if (prefs.edit()
                            .putString("favorite.$id", JSONArray(chosen).toString())
                            .putBoolean("minimal.$id", minimal.isChecked)
                            .putString("connection.$id", snapshot.getString("connectionId"))
                            .commit()
                    ) {
                        FavoritesWidget.update(this@FavoritesWidgetConfiguration, id)
                        setResult(
                            RESULT_OK,
                            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                        )
                    }
                    finish()
                }
            },
        )
        setContentView(layout)
    }
}
