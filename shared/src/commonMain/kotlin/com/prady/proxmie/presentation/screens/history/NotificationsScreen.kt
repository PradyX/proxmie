package com.prady.proxmie.presentation.screens.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.notifications.Alert
import com.prady.proxmie.domain.notifications.NotificationSeverity
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.screens.inventory.HomeHairline
import com.prady.proxmie.presentation.screens.inventory.HomePanelFrame
import com.prady.proxmie.presentation.screens.operations.GuestGlyph
import com.prady.proxmie.presentation.screens.operations.GuestGlyphIcon
import com.prady.proxmie.presentation.theme.HomeDesign
import com.prady.proxmie.presentation.theme.ProxmieTheme
import com.prady.proxmie.presentation.theme.homeDesign
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Instant

/**
 * Current attention and History share one surface, exactly as Flutter does.
 * Kotlin has no unread counter, mark-all-read action or backup-observation
 * source, so those Flutter-only controls are deliberately absent rather than
 * being backed by invented state.
 */
@Composable
fun NotificationsScreen(
    onBack: () -> Unit,
    onPreferences: () -> Unit,
    viewModel: NotificationsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    DisposableEffect(viewModel) {
        viewModel.setVisible(true)
        onDispose { viewModel.setVisible(false) }
    }
    LaunchedEffect(Unit) { viewModel.reloadPreferences() }

    NotificationsContent(
        state = state,
        onFilter = viewModel::filter,
        onBack = onBack,
        onPreferences = onPreferences,
    )
}

@Composable
fun NotificationsContent(
    state: NotificationsUiState,
    onFilter: (OperationPhase?) -> Unit,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onPreferences: () -> Unit = {},
) {
    val design = homeDesign()
    var history by rememberSaveable { mutableStateOf(false) }
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    val today = rememberSaveable { utcDay(nowInstant()) }
    val receipts = state.visibleReceipts.sortedByDescending { it.at }
    val resolvedAlerts = if (state.phase == null) {
        state.resolvedAlerts.sortedByDescending { it.resolvedAt ?: it.at }
    } else {
        emptyList()
    }
    val historyDays = (resolvedAlerts.map { utcDay(it.resolvedAt ?: it.at) } + receipts.map { utcDay(it.at) })
        .distinct()
        .sortedDescending()

    BoxWithConstraints(modifier.fillMaxSize().background(design.field)) {
        val compact = maxWidth < 600.dp
        val start = if (compact) 16.dp else 56.dp
        val end = if (compact) 16.dp else 37.dp
        LazyColumn(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 1180.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                start = start,
                end = end,
                top = 26.dp,
                bottom = 40.dp,
            ),
        ) {
            item(key = "header") {
                NotificationsHeader(
                    savedName = state.saved?.name,
                    onBack = onBack,
                    onPreferences = onPreferences,
                )
                Spacer(Modifier.height(43.dp))
                NotificationTabs(
                    history = history,
                    attentionCount = state.activeAlerts.size,
                    historyCount = state.resolvedAlerts.size + state.receipts.size,
                    onAttention = { history = false },
                    onHistory = { history = true },
                )
                Spacer(Modifier.height(26.dp))
                NotificationFilters(
                    phase = state.phase,
                    open = filtersOpen,
                    onToggleOpen = { filtersOpen = !filtersOpen },
                    onFilter = onFilter,
                )
                Spacer(Modifier.height(if (history) 36.dp else 22.dp))
            }

            if (state.saved == null) {
                item(key = "not connected") {
                    NotificationMessage(
                        title = "Connect your server.",
                        message = "Alerts are evaluated after a server is connected and preferences are loaded.",
                    )
                }
            } else if (state.loading) {
                item(key = "loading") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = design.signal,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Reading alerts and preferences…",
                            style = design.body.copy(color = design.inkMuted),
                        )
                    }
                }
            } else {
                state.problem?.let { problem ->
                    item(key = "problem") {
                        NotificationMessage(
                            title = "Alerts could not be refreshed.",
                            message = problem,
                            warning = true,
                        )
                        Spacer(Modifier.height(14.dp))
                    }
                }

                if (!history) {
                    if (state.activeAlerts.isEmpty()) {
                        item(key = "attention empty") {
                            NotificationMessage(
                                title = "Nothing needs attention.",
                                message = "No active alert currently matches your saved preferences.",
                                check = true,
                            )
                        }
                    } else {
                        item(key = "attention heading") {
                            SectionHeading("Needs attention")
                        }
                        state.activeAlerts.forEach { alert ->
                            item(key = "alert-${alert.id}") {
                                AlertNotice(alert = alert, active = true)
                                Spacer(Modifier.height(10.dp))
                            }
                        }
                    }
                } else {
                    val hasHistory = resolvedAlerts.isNotEmpty() || receipts.isNotEmpty()
                    if (!hasHistory) {
                        item(key = "history empty") {
                            NotificationMessage(
                                title = if (state.phase == null) "No notification history yet." else "Nothing in this filter.",
                                message = if (state.phase == null) {
                                    "New alerts and operation receipts will appear here."
                                } else {
                                    "Choose All to see every operation receipt."
                                },
                            )
                        }
                    } else {
                        historyDays.forEachIndexed { dayIndex, day ->
                            val alerts = resolvedAlerts.filter { utcDay(it.resolvedAt ?: it.at) == day }
                            val entries = receipts.filter { utcDay(it.at) == day }
                            val items: List<HistoryItem> = buildList {
                                alerts.forEach { add(HistoryItem.AlertItem(it)) }
                                entries.forEach { add(HistoryItem.ReceiptItem(it)) }
                            }.sortedByDescending { it.at }
                            item(key = "day-$day") {
                                if (dayIndex > 0) Spacer(Modifier.height(14.dp))
                                HistoryDay(day = day, count = items.size, today = today)
                            }
                            items.forEach { row ->
                                item(key = "history-${row.key}") {
                                    when (row) {
                                        is HistoryItem.AlertItem -> ResolvedAlertTimelineRow(row.alert)
                                        is HistoryItem.ReceiptItem -> ReceiptTimelineRow(row.entry)
                                    }
                                    Spacer(Modifier.height(8.dp))
                                }
                            }
                        }
                    }
                }
            }

            item(key = "about") {
                Spacer(Modifier.height(20.dp))
                state.evaluatedAt?.let {
                    Text(
                        "Last checked ${timeLabel(it)}",
                        style = design.unit.copy(color = design.inkMuted),
                    )
                    Spacer(Modifier.height(12.dp))
                }
                AboutNotifications()
            }
        }
    }
}

@Composable
private fun NotificationsHeader(
    savedName: String?,
    onBack: () -> Unit,
    onPreferences: () -> Unit,
) {
    val design = homeDesign()
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .clickable(onClick = onBack)
                .padding(start = 10.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GuestGlyphIcon(GuestGlyph.arrowLeft, tint = design.signal, size = 17.dp)
            Spacer(Modifier.width(9.dp))
            Text(
                "Home",
                style = design.body.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = design.signal,
                ),
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(
                "Notifications",
                style = design.display.copy(fontSize = 32.sp, lineHeight = 36.sp),
            )
            Spacer(Modifier.height(14.dp))
            Text(
                if (savedName != null) "Updates from $savedName." else "Updates from your lab.",
                style = design.body.copy(color = design.inkMuted),
            )
        }
        Box(
            Modifier
                .clip(design.controlShape)
                .clickable(onClick = onPreferences)
                .semantics { contentDescription = "Alert preferences" }
                .padding(8.dp),
            contentAlignment = Alignment.Center,
        ) {
            NoticeGlyphIcon(NoticeGlyph.sliders, design.inkMuted, 20.dp)
        }
    }
}

@Composable
private fun NotificationTabs(
    history: Boolean,
    attentionCount: Int,
    historyCount: Int,
    onAttention: () -> Unit,
    onHistory: () -> Unit,
) {
    val design = homeDesign()
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            NotificationTab("Current attention", attentionCount, !history, onAttention)
            NotificationTab("History", historyCount, history, onHistory)
        }
        HomeHairline()
    }
}

@Composable
private fun NotificationTab(
    label: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val design = homeDesign()
    Text(
        "$label · $count",
        style = design.body.copy(
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) design.signal else design.inkMuted,
        ),
        modifier = Modifier
            .clickable(onClick = onClick)
            .drawBehind {
                if (selected) {
                    val y = size.height - 1.dp.toPx()
                    drawLine(
                        color = design.signal,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 2.dp.toPx(),
                    )
                }
            }
            .padding(bottom = 12.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotificationFilters(
    phase: OperationPhase?,
    open: Boolean,
    onToggleOpen: () -> Unit,
    onFilter: (OperationPhase?) -> Unit,
) {
    val design = homeDesign()
    Column {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .clip(design.controlShape)
                    .clickable(onClick = onToggleOpen)
                    .padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NoticeGlyphIcon(NoticeGlyph.sliders, design.inkMuted, 16.dp)
                Spacer(Modifier.width(9.dp))
                Text(
                    if (phase == null) "Filters" else "Filters · ${phaseLabel(phase)}",
                    style = design.body.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (phase == null) design.inkMuted else design.signal,
                    ),
                )
            }
        }
        if (open) {
            Spacer(Modifier.height(9.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChoice("All", phase == null) { onFilter(null) }
                FilterChoice("Needs review", phase == OperationPhase.uncertain) {
                    onFilter(if (phase == OperationPhase.uncertain) null else OperationPhase.uncertain)
                }
                FilterChoice("Failed", phase == OperationPhase.failed) {
                    onFilter(if (phase == OperationPhase.failed) null else OperationPhase.failed)
                }
            }
        }
    }
}

@Composable
private fun FilterChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    val design = homeDesign()
    val shape = RoundedCornerShape(999.dp)
    Text(
        label,
        style = design.body.copy(
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) design.signal else design.inkMuted,
        ),
        modifier = Modifier
            .clip(shape)
            .background(if (selected) design.signal.copy(alpha = 0.10f) else Color.Transparent)
            .border(1.dp, if (selected) design.signal.copy(alpha = 0.45f) else design.hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun SectionHeading(title: String) {
    val design = homeDesign()
    Text(
        title,
        style = design.title.copy(fontSize = 19.sp, lineHeight = 23.sp),
        modifier = Modifier.padding(bottom = 10.dp),
    )
}

@Composable
private fun AlertNotice(alert: Alert, active: Boolean) {
    val design = homeDesign()
    val severity = alert.code.severity
    val colour = severityColour(design, severity)
    HomePanelFrame(contentPadding = PaddingValues(horizontal = 26.dp, vertical = 18.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            NoticeGlyphIcon(
                when (severity) {
                    NotificationSeverity.Critical, NotificationSeverity.Warning -> NoticeGlyph.warning
                    NotificationSeverity.Information -> NoticeGlyph.info
                },
                colour,
                18.dp,
            )
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        alert.code.title,
                        style = design.title.copy(
                            fontSize = 16.sp,
                            lineHeight = 20.sp,
                            color = if (active) design.ink else design.inkMuted,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    SeverityPill(severity, colour)
                }
                if (alert.subject.isNotEmpty()) {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        alert.subject,
                        style = design.body.copy(color = design.inkMuted),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (alert.detail.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                alert.detail,
                style = design.body.copy(color = design.inkMuted),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            if (alert.active) {
                "Active since ${timeLabel(alert.at)}"
            } else {
                "Resolved ${timeLabel(alert.resolvedAt ?: alert.at)}"
            },
            style = design.unit.copy(color = design.inkMuted),
        )
    }
}

@Composable
private fun SeverityPill(severity: NotificationSeverity, colour: Color) {
    val design = homeDesign()
    val shape = RoundedCornerShape(999.dp)
    Text(
        severity.label,
        style = design.unit.copy(
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = colour,
        ),
        modifier = Modifier
            .background(colour.copy(alpha = 0.10f), shape)
            .border(1.dp, colour.copy(alpha = 0.25f), shape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        maxLines = 1,
    )
}

@Composable
private fun HistoryDay(day: String, count: Int, today: String) {
    val design = homeDesign()
    Row(
        Modifier.fillMaxWidth().padding(bottom = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (day == today) "Today · ${friendlyDay(day)}" else friendlyDay(day),
            style = design.label.copy(color = design.inkMuted),
        )
        Spacer(Modifier.width(10.dp))
        HomeHairline(Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        Text("$count ${if (count == 1) "event" else "events"}", style = design.unit)
    }
}

@Composable
private fun ReceiptTimelineRow(entry: HistoryEntry) {
    val design = homeDesign()
    val colour = phaseColour(design, entry.phase)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.width(24.dp).fillMaxHeight()) {
            Canvas(Modifier.fillMaxSize()) {
                val x = 10.dp.toPx()
                drawLine(
                    color = design.hairline,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 1.dp.toPx(),
                )
                drawCircle(colour, radius = 3.5.dp.toPx(), center = Offset(x, 18.dp.toPx()))
            }
        }
        Spacer(Modifier.width(6.dp))
        HomePanelFrame(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(utcTime(entry.at), style = design.mono.copy(fontSize = 10.5.sp))
                Spacer(Modifier.width(8.dp))
                PhasePill(entry.phase, colour)
                Spacer(Modifier.weight(1f))
                Text(
                    entry.serverName,
                    style = design.unit.copy(color = design.inkMuted),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(7.dp))
            Text(
                entry.summary,
                style = design.title.copy(fontSize = 16.sp, lineHeight = 20.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                entry.guestName,
                style = design.body.copy(fontSize = 12.sp, color = design.inkMuted),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            entry.message?.takeIf { it.isNotBlank() }?.let { message ->
                Spacer(Modifier.height(6.dp))
                Text(
                    message,
                    style = design.body.copy(fontSize = 11.5.sp, color = design.inkMuted),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ResolvedAlertTimelineRow(alert: Alert) {
    val design = homeDesign()
    val severity = alert.code.severity
    val colour = severityColour(design, severity)
    val at = alert.resolvedAt ?: alert.at
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.width(24.dp).fillMaxHeight()) {
            Canvas(Modifier.fillMaxSize()) {
                val x = 10.dp.toPx()
                drawLine(
                    color = design.hairline,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 1.dp.toPx(),
                )
                drawCircle(colour, radius = 3.5.dp.toPx(), center = Offset(x, 18.dp.toPx()))
            }
        }
        Spacer(Modifier.width(6.dp))
        HomePanelFrame(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(utcTime(at), style = design.mono.copy(fontSize = 10.5.sp))
                Spacer(Modifier.width(8.dp))
                Text(severity.label, style = design.unit.copy(color = colour))
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier
                        .size(5.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(colour),
                )
                Spacer(Modifier.weight(1f))
                Text(
                    alert.subject,
                    style = design.unit.copy(color = design.inkMuted),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(7.dp))
            Text(
                alert.code.title,
                style = design.title.copy(fontSize = 16.sp, lineHeight = 20.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (alert.detail.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    alert.detail,
                    style = design.body.copy(fontSize = 11.5.sp, color = design.inkMuted),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PhasePill(phase: OperationPhase, colour: Color) {
    val design = homeDesign()
    val shape = RoundedCornerShape(999.dp)
    Text(
        phaseLabel(phase),
        style = design.unit.copy(
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = colour,
        ),
        modifier = Modifier
            .background(colour.copy(alpha = 0.10f), shape)
            .border(1.dp, colour.copy(alpha = 0.22f), shape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        maxLines = 1,
    )
}

@Composable
private fun NotificationMessage(
    title: String,
    message: String,
    warning: Boolean = false,
    check: Boolean = false,
) {
    val design = homeDesign()
    val colour = when {
        warning -> design.warning
        check -> design.positive
        else -> design.signal
    }
    HomePanelFrame(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp),
    ) {
        NoticeGlyphIcon(
            if (warning) NoticeGlyph.warning else if (check) NoticeGlyph.check else NoticeGlyph.info,
            colour,
            19.dp,
        )
        Spacer(Modifier.height(10.dp))
        Text(title, style = design.title.copy(fontSize = 18.sp))
        Spacer(Modifier.height(6.dp))
        Text(message, style = design.body.copy(color = design.inkMuted))
    }
}

@Composable
private fun AboutNotifications() {
    val design = homeDesign()
    var open by rememberSaveable { mutableStateOf(false) }
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { open = !open }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("About notifications", style = design.label)
            Spacer(Modifier.weight(1f))
            Box(Modifier.rotate(if (open) 90f else -90f)) {
                GuestGlyphIcon(GuestGlyph.arrowLeft, tint = design.inkMuted, size = 15.dp)
            }
        }
        if (open) {
            Spacer(Modifier.height(5.dp))
            Text(
                "Alerts are evaluated while Proxmie is running. Android also schedules background checks; " +
                    "desktop and iOS evaluate only while the app is running. System notifications follow the " +
                    "opt-in and permission state.",
                style = design.body.copy(fontSize = 12.sp, color = design.inkMuted),
            )
            Spacer(Modifier.height(7.dp))
            Text(
                "Operation receipts stay here independently of alert preferences and retention.",
                style = design.body.copy(fontSize = 12.sp, color = design.inkMuted),
            )
        }
    }
}

private sealed interface HistoryItem {
    val at: Instant
    val key: String

    data class AlertItem(val alert: Alert) : HistoryItem {
        override val at: Instant get() = alert.resolvedAt ?: alert.at
        override val key: String get() = "alert-${alert.id}"
    }

    data class ReceiptItem(val entry: HistoryEntry) : HistoryItem {
        override val at: Instant get() = entry.at
        override val key: String get() = "receipt-${entry.id}"
    }
}

private enum class NoticeGlyph { warning, check, info, sliders }

@Composable
private fun NoticeGlyphIcon(glyph: NoticeGlyph, tint: Color, dimension: Dp) {
    Canvas(Modifier.size(dimension)) {
        val w = size.width
        val h = size.height
        val strokeWidth = (dimension.value / 10f).dp.toPx()
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (glyph) {
            NoticeGlyph.warning -> {
                val path = Path().apply {
                    moveTo(w * 0.5f, h * 0.06f)
                    lineTo(w * 0.96f, h * 0.91f)
                    lineTo(w * 0.04f, h * 0.91f)
                    close()
                }
                drawPath(path, tint, style = stroke)
                drawLine(
                    tint,
                    Offset(w * 0.5f, h * 0.36f),
                    Offset(w * 0.5f, h * 0.63f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawCircle(tint, radius = strokeWidth * 0.6f, center = Offset(w * 0.5f, h * 0.78f))
            }

            NoticeGlyph.check -> {
                drawCircle(tint, radius = w * 0.43f, style = stroke)
                val path = Path().apply {
                    moveTo(w * 0.29f, h * 0.52f)
                    lineTo(w * 0.44f, h * 0.67f)
                    lineTo(w * 0.72f, h * 0.35f)
                }
                drawPath(path, tint, style = stroke)
            }

            NoticeGlyph.info -> {
                drawCircle(tint, radius = w * 0.43f, style = stroke)
                drawLine(
                    tint,
                    Offset(w * 0.5f, h * 0.45f),
                    Offset(w * 0.5f, h * 0.7f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawCircle(tint, radius = strokeWidth * 0.6f, center = Offset(w * 0.5f, h * 0.3f))
            }

            NoticeGlyph.sliders -> {
                val lines = listOf(h * 0.24f, h * 0.5f, h * 0.76f)
                lines.forEach { y ->
                    drawLine(
                        tint,
                        Offset(w * 0.07f, y),
                        Offset(w * 0.93f, y),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round,
                    )
                }
                drawCircle(tint, radius = strokeWidth * 1.1f, center = Offset(w * 0.36f, lines[0]))
                drawCircle(tint, radius = strokeWidth * 1.1f, center = Offset(w * 0.64f, lines[1]))
                drawCircle(tint, radius = strokeWidth * 1.1f, center = Offset(w * 0.44f, lines[2]))
            }
        }
    }
}

private fun severityColour(design: HomeDesign, severity: NotificationSeverity): Color =
    when (severity) {
        NotificationSeverity.Critical -> design.negative
        NotificationSeverity.Warning -> design.warning
        NotificationSeverity.Information -> design.signal
    }

private fun phaseColour(design: HomeDesign, phase: OperationPhase): Color = when (phase) {
    OperationPhase.failed, OperationPhase.rejected -> design.negative
    OperationPhase.uncertain -> design.warning
    OperationPhase.succeeded, OperationPhase.resolved -> design.positive
    OperationPhase.running, OperationPhase.accepted, OperationPhase.submitting -> design.signal
}

private fun phaseLabel(phase: OperationPhase): String = when (phase) {
    OperationPhase.submitting -> "Submitting"
    OperationPhase.accepted -> "Accepted"
    OperationPhase.running -> "Running"
    OperationPhase.succeeded -> "Succeeded"
    OperationPhase.failed -> "Failed"
    OperationPhase.rejected -> "Rejected"
    OperationPhase.uncertain -> "Needs review"
    OperationPhase.resolved -> "Resolved"
}

private fun timeLabel(instant: Instant): String {
    val raw = instant.toString()
    val date = friendlyDay(raw.take(10))
    val time = raw.substringAfter('T', "").take(5)
    return if (time.length == 5) "$date · $time UTC" else date
}

private fun utcDay(instant: Instant): String = instant.toString().take(10)

private fun utcTime(instant: Instant): String =
    instant.toString().substringAfter('T', "").take(5).ifEmpty { "—" }

private fun friendlyDay(day: String): String {
    val parts = day.split('-')
    if (parts.size != 3) return day
    val month = parts[1].toIntOrNull()?.let { MONTHS.getOrNull(it - 1) } ?: return day
    val number = parts[2].toIntOrNull() ?: return day
    return "$month $number"
}

private val MONTHS = listOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
)

@FormFactorPreviews
@Composable
private fun NotificationsContentPreview() {
    ProxmieTheme {
        NotificationsContent(
            state = NotificationsUiState(),
            onFilter = {},
        )
    }
}
