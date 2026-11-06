package com.prady.proxmie.presentation.screens.maintenance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.domain.companion.MaintenanceStatus
import com.prady.proxmie.domain.companion.MaintenanceWindow
import com.prady.proxmie.domain.companion.maintenanceExpiryLabel
import com.prady.proxmie.presentation.theme.HomeDesign
import com.prady.proxmie.presentation.theme.homeDesign
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/**
 * Home's maintenance module, shared by Bento and Rack. Everything is
 * user-authored and lives on this device: an expired window is never hidden —
 * it says it expired and keeps its recovery checklist.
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
    val surface = if (design.isRack) {
        Modifier.border(1.dp, design.hairline, design.tileShape)
    } else {
        Modifier
    }
    Column(
        modifier
            .fillMaxWidth()
            .then(surface)
            .background(
                if (design.isRack) design.field else design.tileMuted,
                if (design.isRack) design.tileShape else design.panelShape,
            )
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Maintenance", style = design.title)
            Spacer(Modifier.weight(1f))
            Text(
                when {
                    state.loading -> "Reading…"
                    state.windows.isEmpty() -> "None planned"
                    state.windows.size == 1 -> "1 window"
                    else -> "${state.windows.size} windows"
                },
                style = design.mono.copy(fontSize = 10.sp),
            )
        }
        state.problem?.let { problem ->
            Text(
                problem,
                style = design.body.copy(fontSize = 12.sp),
                color = design.negative,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (!state.loading && state.windows.isEmpty() && state.problem == null) {
            Text(
                "No maintenance window is planned or running. A window carries " +
                    "its own expiry and a small recovery checklist, and lives on " +
                    "this device, for this connection only.",
                style = design.body,
                color = design.inkMuted,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        for (window in state.windows) {
            WindowRow(
                window = window,
                now = now,
                design = design,
                onRemove = { onRemove(window.id) },
                onToggleStep = { stepId -> onToggleStep(window.id, stepId) },
            )
        }
        HorizontalDivider(
            color = design.hairline,
            modifier = Modifier.padding(top = 12.dp, bottom = 12.dp),
        )
        OutlinedButton(
            onClick = { planning = true },
            shape = design.controlShape,
        ) {
            Text(
                if (state.windows.isEmpty()) "Plan a window" else "Add another",
                style = design.label,
            )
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

@Composable
private fun WindowRow(
    window: MaintenanceWindow,
    now: Instant,
    design: HomeDesign,
    onRemove: () -> Unit,
    onToggleStep: (String) -> Unit,
) {
    val status = window.statusAt(now)
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                window.title,
                style = design.title.copy(fontSize = 15.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                when (status) {
                    MaintenanceStatus.Active -> "ACTIVE NOW"
                    MaintenanceStatus.Scheduled -> "SCHEDULED"
                    MaintenanceStatus.Expired -> "EXPIRED"
                },
                style = design.mono.copy(fontSize = 9.sp),
                color = statusColor(status, design),
            )
        }
        Text(
            maintenanceExpiryLabel(window, now),
            style = design.body.copy(fontSize = 12.sp),
            color = if (status == MaintenanceStatus.Expired) {
                design.negative
            } else {
                design.inkMuted
            },
            modifier = Modifier.padding(top = 3.dp),
        )
        window.note?.let { note ->
            Text(
                note,
                style = design.body.copy(fontSize = 12.5.sp),
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (window.steps.isNotEmpty()) {
            Text(
                "Recovery checklist · ${window.doneSteps} of ${window.steps.size} done",
                style = design.mono.copy(fontSize = 10.sp),
                modifier = Modifier.padding(top = 10.dp),
            )
            for (step in window.steps) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onToggleStep(step.id) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (step.done) "[x]" else "[ ]",
                        style = design.mono.copy(fontSize = 11.sp),
                        color = if (step.done) design.inkMuted else design.signal,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        step.text,
                        style = design.body.copy(fontSize = 12.5.sp),
                        color = if (step.done) design.inkMuted else design.ink,
                        textDecoration = if (step.done) TextDecoration.LineThrough else null,
                    )
                }
            }
        }
        TextButton(onClick = onRemove, modifier = Modifier.padding(top = 2.dp)) {
            Text("Remove", style = design.label, color = design.inkMuted)
        }
    }
}

private fun statusColor(status: MaintenanceStatus, design: HomeDesign): Color = when (status) {
    MaintenanceStatus.Active -> design.positive
    MaintenanceStatus.Scheduled -> design.signal
    MaintenanceStatus.Expired -> design.negative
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
                    placeholder = { Text("One step per line\ne.g. Confirm backups ran") },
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
