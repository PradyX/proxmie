package com.prady.proxmie.presentation.screens.maintenance

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.domain.companion.MaintenanceStatus
import com.prady.proxmie.domain.companion.MaintenanceWindow
import com.prady.proxmie.presentation.theme.homeDesign
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/**
 * Home's compact maintenance module, matching Flutter's `HomeMaintenance`:
 * one next window, its expiry sentence and a plan/add action. Authoring and
 * storage stay local to this connection; an expired window is never hidden.
 */
@Composable
fun HomeMaintenancePanel(
    state: MaintenanceUiState,
    onPlan: (String, String?, Instant, List<String>) -> Boolean,
    onRemove: (String) -> Unit,
    onToggleStep: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    now: Instant = nowInstant(),
) {
    val design = homeDesign()
    var planning by remember { mutableStateOf(false) }
    val next = state.windows.firstOrNull()
    val shape = if (design.isRack) design.tileShape else design.panelShape

    Column(
        modifier
            .fillMaxWidth()
            .background(if (design.isRack) design.tile else design.tileMuted, shape)
            .border(1.dp, design.hairline, shape)
            .padding(
                horizontal = 14.dp,
                vertical = if (design.isRack) 12.dp else 16.dp,
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (design.isRack) "MAINTENANCE" else "Maintenance",
                style = if (design.isRack) design.label else design.title,
                modifier = Modifier.weight(1f),
            )
            Text(
                when {
                    state.loading -> "Reading…"
                    state.windows.isEmpty() -> "None planned"
                    state.windows.size == 1 -> "1 window"
                    else -> "${state.windows.size} windows"
                }.uppercase(),
                style = design.label,
            )
        }
        Spacer(Modifier.height(if (design.isRack) 10.dp else 16.dp))

        if (next == null) {
            Text(
                "The next window is empty. A window carries its own expiry and lives on this device.",
                style = design.body,
                color = design.inkMuted,
            )
        } else {
            Text(
                next.title,
                style = design.title.copy(fontSize = 15.sp),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                describeWindow(next, now),
                style = design.body,
                color = if (next.statusAt(now) == MaintenanceStatus.Expired) {
                    design.negative
                } else {
                    design.inkMuted
                },
            )
            if (next.steps.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "${next.steps.size} recovery step" +
                        (if (next.steps.size == 1) "" else "s"),
                    style = design.mono.copy(fontSize = 10.sp),
                )
            }
        }
        state.problem?.let { problem ->
            Spacer(Modifier.height(8.dp))
            Text(
                problem,
                style = design.body.copy(fontSize = 12.sp),
                color = design.negative,
            )
        }

        Spacer(Modifier.height(14.dp))
        Button(
            onClick = { planning = true },
            shape = RoundedCornerShape(if (design.isRack) 4.dp else 28.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = design.signal,
                contentColor = design.onSignal,
            ),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
            modifier = Modifier.heightIn(min = 40.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MaintenanceBuildGlyph(
                    tint = LocalContentColor.current,
                    size = 16.dp,
                )
                Text(
                    if (state.windows.isEmpty()) "Plan a window" else "Add another",
                    style = design.body.copy(
                        fontSize = 13.sp,
                        color = LocalContentColor.current,
                    ),
                )
            }
        }
    }
    if (planning) {
        PlanMaintenanceDialog(
            onDismiss = { planning = false },
            onPlan = { title, note, expiresAt, steps ->
                val planned = onPlan(title, note, expiresAt, steps)
                if (planned) planning = false
                planned
            },
        )
    }
}

/** Flutter's `_describeWindow`, with UTC made explicit in the shared layer. */
private fun describeWindow(window: MaintenanceWindow, now: Instant): String = when (window.statusAt(now)) {
    MaintenanceStatus.Active ->
        "Active now, expires ${stamp(window.expiresAt)}."
    MaintenanceStatus.Scheduled ->
        "Scheduled ${stamp(window.startsAt ?: window.expiresAt)}, " +
            "expires ${stamp(window.expiresAt)}."
    MaintenanceStatus.Expired ->
        "Expired ${stamp(window.expiresAt)}; kept for the record."
}

private fun stamp(instant: Instant): String {
    val text = instant.toString()
    val date = text.take(10)
    val day = date.substring(8, 10)
    val month = date.substring(5, 7)
    val time = text.substringAfter('T').take(5)
    return "$day/$month $time UTC"
}

@Composable
private fun MaintenanceBuildGlyph(tint: Color, size: Dp) {
    val path = remember {
        PathParser().parsePathString(
            "M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77" +
                "a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91" +
                "a6 6 0 0 1 7.94-7.94l-3.76 3.76z",
        ).toPath()
    }
    Canvas(Modifier.size(size)) {
        val factor = this.size.minDimension / 24f
        val stroke = Stroke(
            width = 2f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        scale(factor, factor, pivot = Offset.Zero) {
            drawPath(path, tint, style = stroke)
        }
    }
}

private enum class ExpiryPreset(val label: String, val duration: Duration) {
    H1("In 1 hour", 1.hours),
    H4("In 4 hours", 4.hours),
    H12("In 12 hours", 12.hours),
    D1("In 1 day", 1.days),
    D3("In 3 days", 3.days),
}

@Composable
private fun PlanMaintenanceDialog(
    onDismiss: () -> Unit,
    onPlan: (String, String?, Instant, List<String>) -> Boolean,
) {
    val design = homeDesign()
    var title by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var steps by remember { mutableStateOf("") }
    var preset by remember { mutableStateOf(ExpiryPreset.H4) }
    var error by remember { mutableStateOf<String?>(null) }
    val presets = ExpiryPreset.entries

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Plan a maintenance window") },
        text = {
            Column(
                Modifier.widthIn(max = 460.dp).verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("What is this window for?") },
                    placeholder = { Text("Upgrade pve1 and reboot") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note (optional)") },
                    placeholder = { Text("Anything to remember while it runs") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Text("Expires", style = design.label)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (option in presets.take(3)) {
                        FilterChip(
                            selected = preset == option,
                            onClick = { preset = option },
                            label = { Text(option.label) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (option in presets.drop(3)) {
                        FilterChip(
                            selected = preset == option,
                            onClick = { preset = option },
                            label = { Text(option.label) },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = steps,
                    onValueChange = { steps = it },
                    label = { Text("Recovery checklist (optional)") },
                    placeholder = { Text("One step per line\\ne.g. Confirm backups ran") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { message ->
                    Spacer(Modifier.height(10.dp))
                    Text(message, color = design.negative, style = design.body)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val planned = onPlan(
                    title,
                    note.trim().ifEmpty { null },
                    nowInstant() + preset.duration,
                    steps.lines(),
                )
                if (!planned) {
                    error = "A window needs a name (80 characters or less), a " +
                        "note under 400 characters and at most 10 steps of 120 " +
                        "characters each."
                }
            }) { Text("Start tracking") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
