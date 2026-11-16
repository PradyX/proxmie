package com.prady.proxmie.presentation.screens.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.notifications.Alert
import com.prady.proxmie.domain.notifications.NotificationSeverity
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.screens.inventory.HomeHairline
import com.prady.proxmie.presentation.screens.operations.GuestGlyph
import com.prady.proxmie.presentation.screens.operations.GuestGlyphIcon
import com.prady.proxmie.presentation.theme.HomeDesign
import com.prady.proxmie.presentation.theme.ProxmieTheme
import com.prady.proxmie.presentation.theme.homeDesign
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Instant

/**
 * One list, newest first: what needs attention, then the history under an
 * "Earlier" rule. The header clears everything, a row's × clears that row, and
 * both are display state the monitor persists — no audit record is deleted and
 * a condition that fires again arrives as a new episode.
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
        onBack = onBack,
        onPreferences = onPreferences,
        onDismissAlert = viewModel::dismissAlert,
        onDismissReceipt = viewModel::dismissReceipt,
        onClearAll = viewModel::clearAll,
    )
}

@Composable
fun NotificationsContent(
    state: NotificationsUiState,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onPreferences: () -> Unit = {},
    onDismissAlert: (String) -> Unit = {},
    onDismissReceipt: (String) -> Unit = {},
    onClearAll: () -> Unit = {},
) {
    val design = homeDesign()
    val attention = state.activeAlerts.sortedByDescending { it.at }
    val earlier: List<Notice> = buildList {
        state.resolvedAlerts.forEach { add(Notice.AlertItem(it)) }
        state.receipts.forEach { add(Notice.ReceiptItem(it)) }
    }.sortedByDescending { it.at }
    val nothingToShow = attention.isEmpty() && earlier.isEmpty()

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
                    clearable = !nothingToShow,
                    onBack = onBack,
                    onPreferences = onPreferences,
                    onClearAll = onClearAll,
                )
                Spacer(Modifier.height(18.dp))
            }

            if (state.saved == null) {
                item(key = "not connected") {
                    NoticeText(
                        title = "Connect your server.",
                        message = "Alerts are evaluated after a server is connected and preferences are loaded.",
                    )
                }
            } else if (state.loading) {
                item(key = "loading") {
                    NoticesLoading()
                }
            } else {
                state.problem?.let { problem ->
                    item(key = "problem") {
                        NoticeText(
                            title = "Alerts could not be refreshed.",
                            message = problem,
                            warning = true,
                        )
                    }
                }

                if (nothingToShow) {
                    item(key = "all clear") { AllClearRow() }
                }

                attention.forEach { alert ->
                    item(key = "alert-${alert.id}") {
                        AlertLine(alert = alert) { onDismissAlert(alert.id) }
                    }
                }

                if (earlier.isNotEmpty()) {
                    item(key = "earlier") { EarlierRule() }
                    earlier.forEach { notice ->
                        item(key = "history-${notice.key}") {
                            when (notice) {
                                is Notice.AlertItem -> AlertLine(alert = notice.alert) {
                                    onDismissAlert(notice.alert.id)
                                }
                                is Notice.ReceiptItem -> ReceiptLine(entry = notice.entry) {
                                    onDismissReceipt(notice.entry.id)
                                }
                            }
                        }
                    }
                }

                state.evaluatedAt?.let { at ->
                    item(key = "checked") {
                        Spacer(Modifier.height(22.dp))
                        Text(
                            "Updated ${utcTime(at)} UTC",
                            style = design.unit.copy(color = design.inkMuted),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationsHeader(
    clearable: Boolean,
    onBack: () -> Unit,
    onPreferences: () -> Unit,
    onClearAll: () -> Unit,
) {
    val design = homeDesign()
    Column {
        Row(
            Modifier
                .clip(design.controlShape)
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
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Notifications",
                style = design.display.copy(fontSize = 32.sp, lineHeight = 36.sp),
            )
            Spacer(Modifier.weight(1f))
            if (clearable) {
                Text(
                    "Clear all",
                    style = design.body.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = design.ink,
                    ),
                    modifier = Modifier
                        .clip(design.controlShape)
                        .border(1.dp, design.hairline, design.controlShape)
                        .clickable(onClick = onClearAll)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
                Spacer(Modifier.width(6.dp))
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
}

@Composable
private fun AlertLine(alert: Alert, onDismiss: () -> Unit) {
    val design = homeDesign()
    val severity = alert.code.severity
    val colour = severityColour(design, severity)
    NotificationLine(
        dotColour = colour,
        label = severity.label,
        labelColour = colour,
        title = alert.code.title,
        meta = alert.subject,
        at = if (alert.active) alert.at else alert.resolvedAt ?: alert.at,
        onDismiss = onDismiss,
    )
}

@Composable
private fun ReceiptLine(entry: HistoryEntry, onDismiss: () -> Unit) {
    val design = homeDesign()
    NotificationLine(
        dotColour = phaseColour(design, entry.phase),
        label = phaseLabel(entry.phase),
        labelColour = phaseColour(design, entry.phase),
        title = entry.summary,
        meta = listOf(entry.guestName, entry.serverName)
            .filter { it.isNotBlank() }
            .joinToString(" · "),
        at = entry.at,
        onDismiss = onDismiss,
    )
}

@Composable
private fun NotificationLine(
    dotColour: Color,
    label: String,
    labelColour: Color,
    title: String,
    meta: String,
    at: Instant,
    onDismiss: () -> Unit,
) {
    val design = homeDesign()
    Row(
        Modifier.fillMaxWidth().padding(vertical = 14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 7.dp)
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColour),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = design.title.copy(fontSize = 14.5.sp, lineHeight = 20.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (meta.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        label.uppercase(),
                        style = design.unit.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = labelColour,
                        ),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        meta,
                        style = design.body.copy(fontSize = 12.5.sp, color = design.inkMuted),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            utcTime(at),
            style = design.mono.copy(fontSize = 11.5.sp, color = design.inkMuted),
            modifier = Modifier.padding(top = 2.dp),
        )
        Spacer(Modifier.width(2.dp))
        Box(
            Modifier
                .clip(design.controlShape)
                .clickable(onClick = onDismiss)
                .semantics { contentDescription = "Clear this notification" }
                .padding(horizontal = 8.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "×",
                style = design.body.copy(fontSize = 16.sp, color = design.inkMuted),
            )
        }
    }
    HomeHairline()
}

@Composable
private fun EarlierRule() {
    val design = homeDesign()
    Row(
        Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Earlier", style = design.label.copy(color = design.inkMuted))
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f).height(1.dp).background(design.hairline))
    }
}

@Composable
private fun AllClearRow() {
    val design = homeDesign()
    Row(
        Modifier.fillMaxWidth().padding(top = 30.dp, bottom = 26.dp),
        verticalAlignment = Alignment.Top,
    ) {
        NoticeGlyphIcon(NoticeGlyph.check, design.positive, 18.dp)
        Spacer(Modifier.width(12.dp))
        Column {
            Text("You're all clear", style = design.title.copy(fontSize = 16.sp))
            Spacer(Modifier.height(5.dp))
            Text(
                "No alert matches your preferences. New ones will show up here.",
                style = design.body.copy(fontSize = 13.sp, color = design.inkMuted),
            )
        }
    }
}

@Composable
private fun NoticesLoading() {
    val design = homeDesign()
    Text(
        "Reading alerts and preferences…",
        style = design.body.copy(color = design.inkMuted),
    )
}

@Composable
private fun NoticeText(title: String, message: String, warning: Boolean = false) {
    val design = homeDesign()
    Column(Modifier.padding(vertical = 10.dp)) {
        Text(
            title,
            style = design.title.copy(
                fontSize = 16.sp,
                color = if (warning) design.warning else design.ink,
            ),
        )
        Spacer(Modifier.height(5.dp))
        Text(message, style = design.body.copy(color = design.inkMuted))
    }
}

private sealed interface Notice {
    val at: Instant
    val key: String

    data class AlertItem(val alert: Alert) : Notice {
        override val at: Instant get() = alert.resolvedAt ?: alert.at
        override val key: String get() = "alert-${alert.id}"
    }

    data class ReceiptItem(val entry: HistoryEntry) : Notice {
        override val at: Instant get() = entry.at
        override val key: String get() = "receipt-${entry.id}"
    }
}

private enum class NoticeGlyph { check, sliders }

@Composable
private fun NoticeGlyphIcon(glyph: NoticeGlyph, tint: Color, dimension: Dp) {
    Canvas(Modifier.size(dimension)) {
        val w = size.width
        val h = size.height
        val strokeWidth = (dimension.value / 10f).dp.toPx()
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (glyph) {
            NoticeGlyph.check -> {
                drawCircle(tint, radius = w * 0.43f, style = stroke)
                val path = Path().apply {
                    moveTo(w * 0.29f, h * 0.52f)
                    lineTo(w * 0.44f, h * 0.67f)
                    lineTo(w * 0.72f, h * 0.35f)
                }
                drawPath(path, tint, style = stroke)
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

private fun utcTime(instant: Instant): String =
    instant.toString().substringAfter('T', "").take(5).ifEmpty { "—" }

@FormFactorPreviews
@Composable
private fun NotificationsContentPreview() {
    ProxmieTheme {
        NotificationsContent(state = NotificationsUiState())
    }
}
