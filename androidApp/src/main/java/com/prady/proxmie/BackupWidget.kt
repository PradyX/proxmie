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
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/**
 * Read-only observed backup status, a port of Flutter's `BackupWidget`. Shows
 * the current or most recent visible backup result with its time; a limited
 * permission or history stays an honest unknown instead of "no backup".
 */
class BackupWidget : AppWidgetProvider() {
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
        ids.forEach { edit.remove("backupPrivate.$it").remove("connection.$it") }
        edit.commit()
    }

    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, BackupWidget::class.java))
                .forEach { update(context, it) }
        }

        fun update(context: Context, id: Int) {
            val manager = AppWidgetManager.getInstance(context)
            manager.updateAppWidget(id, views(context, id, manager.getAppWidgetOptions(id)))
        }

        private fun views(context: Context, id: Int, options: Bundle): RemoteViews {
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 150)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return render(context, id)
            // Size-mapped variants let the launcher re-pick the right layout after
            // a resize instead of trusting a stale height.
            val mapped = LinkedHashMap<SizeF, RemoteViews>()
            mapped[SizeF(maxOf(width, 250).toFloat(), 300f)] = render(context, id, true)
            if (width < 250 || height < 300) {
                mapped[SizeF(width.toFloat(), height.toFloat())] = render(context, id)
            }
            return RemoteViews(mapped)
        }

        fun render(context: Context, id: Int, expanded: Boolean = false): RemoteViews {
            val prefs = WidgetStore.prefs(context)
            val connection = prefs.getString("connection.$id", null)
            val snapshot = WidgetStore.snapshot(context)
                ?.takeIf { it.optString("connectionId") == connection }
            val minimal = prefs.getBoolean("backupPrivate.$id", false)
            val backup = snapshot?.optJSONObject("backup")
            val views = RemoteViews(
                context.packageName,
                if (expanded) R.layout.backup_widget_expanded else R.layout.backup_widget,
            )
            views.setTextViewText(
                R.id.backup_title,
                if (minimal) "Proxmie · Backups" else snapshot?.optString("name") ?: "Proxmie · Backups",
            )
            val checked = snapshot?.optLong("checkedAt", -1) ?: -1
            val available = snapshot != null &&
                snapshot.optString("status") != "unavailable" && checked > 0
            views.setTextViewText(
                R.id.backup_status,
                if (!available) {
                    "Unavailable · open Proxmie"
                } else {
                    "Last-known · checked ${dateTime(checked)}"
                },
            )
            val status = backup?.optString("status") ?: ""
            val reason = if (backup == null || backup.isNull("reason")) null else backup.optString("reason")
            val coverage = backup?.optString("coverage") ?: "unknown"
            val headline = when {
                !available || backup == null ->
                    if (reason == "permission") "Backup status needs permission" else "Backup status unavailable"
                status == "running" -> "Backup running"
                status == "succeeded" -> "Backup finished"
                status == "warning" -> "Backup finished with warnings"
                status == "failed" -> "Backup failed"
                status == "unavailable" ->
                    if (reason == "permission") "Backup status needs permission" else "Backup status unavailable"
                else -> "No visible backup result"
            }
            views.setTextViewText(R.id.backup_headline, headline)
            views.setInt(
                R.id.backup_dot,
                "setBackgroundResource",
                when (status) {
                    "running", "succeeded" -> R.drawable.widget_dot_running
                    "warning", "failed" -> R.drawable.widget_dot_stopped
                    else -> R.drawable.widget_dot_unknown
                },
            )
            views.setTextColor(
                R.id.backup_headline,
                ContextCompat.getColor(
                    context,
                    when (status) {
                        "running", "succeeded" -> R.color.widget_running
                        "warning", "failed" -> R.color.widget_stopped
                        else -> R.color.widget_unknown
                    },
                ),
            )
            val guest = if (backup == null || backup.isNull("guestId")) null else backup.optString("guestId")
            val guestName =
                if (backup == null || backup.isNull("guestName")) null else backup.optString("guestName")
            val node = if (backup == null || backup.isNull("node")) null else backup.optString("node")
            val started = if (backup == null || backup.isNull("startedAt")) -1L else backup.optLong("startedAt", -1)
            val ended = if (backup == null || backup.isNull("endedAt")) -1L else backup.optLong("endedAt", -1)
            val duration =
                if (backup == null || backup.isNull("durationSeconds")) -1L else backup.optLong("durationSeconds", -1)
            val who = when {
                guest == null -> null
                minimal -> label(guest)
                guestName != null -> guestName
                else -> label(guest)
            }
            val detail = when {
                !available -> "Open Proxmie and check the saved server."
                reason == "permission" -> "The saved credential cannot read backup tasks on this server."
                reason == "unreachable" -> "Proxmie could not read backup tasks on this check."
                who == null -> "Open Proxmie for a foreground check."
                status == "running" -> "$who · started ${time(started)}" +
                    (if (minimal || node == null) "" else " · $node")
                else -> "$who · ended ${time(ended)}" +
                    (if (duration >= 0) " · ${duration(duration)}" else "")
            }
            views.setTextViewText(R.id.backup_detail, detail)
            views.setTextViewText(
                R.id.backup_coverage,
                when (coverage) {
                    "complete" -> "Coverage: complete across visible nodes"
                    "partial" -> "Coverage: partial — some results may be missing"
                    else -> "Coverage unknown — missing history or permission can hide evidence"
                },
            )
            if (expanded) {
                // The expanded card carries a dedicated timing line the compact card omits.
                val timing = when {
                    !available -> "No recent check · open Proxmie"
                    status == "running" -> "Started ${time(started)}" +
                        (if (minimal || node == null) "" else " · node $node")
                    started > 0 && ended > 0 -> "Started ${time(started)} · ended ${time(ended)}" +
                        (if (minimal || node == null) "" else " · node $node")
                    else -> "Times unknown"
                }
                views.setTextViewText(R.id.backup_timing, timing)
            }
            // Large text keeps the status, detail and coverage lines inside the allocation.
            val tight = context.resources.configuration.fontScale > 1.6f
            views.setViewVisibility(R.id.backup_footer, if (tight) View.GONE else View.VISIBLE)
            views.setTextViewText(R.id.backup_footer, "Read-only · nothing is changed here")
            views.setOnClickPendingIntent(R.id.backup_root, open(context, id, false))
            views.setOnClickPendingIntent(R.id.backup_refresh, open(context, id, true))
            return views
        }

        private fun label(guestId: String): String {
            val parts = guestId.split("-", limit = 2)
            val kind = if (parts.firstOrNull() == "vm") "VM" else "LXC"
            return "$kind ${parts.getOrNull(1) ?: ""}".trim()
        }

        private fun time(epoch: Long): String =
            if (epoch <= 0) {
                "unknown"
            } else {
                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(epoch))
            }

        private fun duration(seconds: Long): String =
            if (seconds < 60) {
                "${seconds}s"
            } else {
                "${seconds / 60}m ${(seconds % 60).toString().padStart(2, '0')}s"
            }

        private fun dateTime(epoch: Long): String =
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(epoch))

        private fun open(context: Context, id: Int, refresh: Boolean): PendingIntent {
            val target = Intent(context, MainActivity::class.java).apply {
                action = "com.prady.proxmie.WIDGET.BACKUP.$id.$refresh"
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("proxmie.widgetId", id)
                putExtra("proxmie.widgetRefresh", refresh)
            }
            return PendingIntent.getActivity(
                context,
                2000 + id * 2 + if (refresh) 1 else 0,
                target,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}

/**
 * Configuration is Flutter's backup privacy choice: the widget always follows
 * the saved server's latest foreground evidence, and names can be hidden.
 */
class BackupWidgetConfiguration : Activity() {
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
        layout.addView(TextView(this).apply { text = "Proxmie backup status"; textSize = 24f })
        layout.addView(
            TextView(this).apply {
                text = "Shows the current or most recent visible backup result from foreground " +
                    "reads. Nothing is changed; a limited permission stays an honest unknown."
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
                text = "Hide server, guest and node names"
                isChecked = prefs.getBoolean("backupPrivate.$id", true)
            }
            layout.addView(privacy)
            layout.addView(
                Button(this).apply {
                    text = "Save widget"
                    setOnClickListener {
                        // Re-check scope: removal or identity changes while configuring
                        // cannot revive data for a server the widget no longer owns.
                        val current = WidgetStore.snapshot(this@BackupWidgetConfiguration)
                        if (current?.optString("connectionId") != snapshot.optString("connectionId")) {
                            finish()
                            return@setOnClickListener
                        }
                        if (prefs.edit()
                                .putString("connection.$id", snapshot.getString("connectionId"))
                                .putBoolean("backupPrivate.$id", privacy.isChecked)
                                .commit()
                        ) {
                            BackupWidget.update(this@BackupWidgetConfiguration, id)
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
