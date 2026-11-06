package com.prady.proxmie.presentation.screens.brief

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.domain.companion.BriefEntry
import com.prady.proxmie.domain.companion.BriefTarget
import com.prady.proxmie.domain.companion.clock
import com.prady.proxmie.domain.companion.resolvePins
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.presentation.theme.HomeDesign
import com.prady.proxmie.presentation.theme.homeDesign

/**
 * Pinned guests and the lab brief, shared by Bento and Rack. Every brief line
 * comes from evidence the app already collected; a line says it is last-known
 * when its source was not fresh, and "Why am I seeing this?" carries the full
 * provenance. A pin whose guest is gone stays listed and can be unpinned.
 */
@Composable
fun HomeLabBriefPanel(
    state: LabBriefUiState,
    inventory: LiveInventory?,
    connectionName: String,
    onTogglePin: (String) -> Unit,
    onClearVisit: () -> Unit,
    onOpenTarget: (BriefTarget) -> Unit,
    onOpenGuest: (LiveGuest) -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    var explaining by remember { mutableStateOf<BriefEntry?>(null) }
    val pins = resolvePins(state.pins, state.connectionId, inventory?.guests.orEmpty())

    Column(modifier.fillMaxWidth()) {
        BriefSurface(design) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Pinned guests", style = design.title)
                Spacer(Modifier.weight(1f))
                Text(
                    if (pins.guests.isEmpty()) "None yet" else "${pins.running} running",
                    style = design.mono.copy(fontSize = 10.sp),
                )
            }
            if (pins.guests.isEmpty() && pins.stale.isEmpty()) {
                Text(
                    "Pin a guest to keep it on Home. Pins live on this device, " +
                        "for this connection only.",
                    style = design.body.copy(fontSize = 12.5.sp),
                    color = design.inkMuted,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            for (guest in pins.guests) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StateTag(guest.status, design)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            guest.name,
                            style = design.body.copy(fontSize = 13.5.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${guest.kind.shortLabel} ${guest.id} on ${guest.node}",
                            style = design.mono.copy(fontSize = 10.sp),
                            color = design.inkMuted,
                        )
                    }
                    TextButton(onClick = { onOpenGuest(guest) }) {
                        Text("Open", style = design.label)
                    }
                    TextButton(onClick = { onTogglePin(guest.key) }) {
                        Text("Unpin", style = design.label, color = design.inkMuted)
                    }
                }
            }
            if (pins.stale.isNotEmpty()) {
                Text(
                    "${pins.stale.size} pinned guest" +
                        (if (pins.stale.size == 1) " is" else "s are") +
                        " not visible in the current inventory.",
                    style = design.body.copy(fontSize = 12.5.sp),
                    color = design.inkMuted,
                    modifier = Modifier.padding(top = 10.dp),
                )
                for (pin in pins.stale) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            pin.routeId,
                            style = design.mono.copy(fontSize = 10.sp),
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onTogglePin(pin.key) }) {
                            Text("Unpin", style = design.label, color = design.inkMuted)
                        }
                    }
                }
            }
            Text(
                "Pins live on this device, for this connection only.",
                style = design.body.copy(fontSize = 11.sp),
                color = design.inkMuted,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        Spacer(Modifier.height(design.gap))

        BriefSurface(design) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Your lab at a glance", style = design.title)
                Spacer(Modifier.weight(1f))
                val count = state.brief?.entries?.size ?: 0
                if (count > 0) {
                    Text("$count", style = design.mono.copy(fontSize = 10.sp))
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.previousVisit?.let {
                        "Last visit ${clock(it.checkedAt)} UTC"
                    } ?: "No previous visit recorded",
                    style = design.body.copy(fontSize = 11.5.sp),
                    color = design.inkMuted,
                    modifier = Modifier.weight(1f),
                )
                if (state.previousVisit != null) {
                    TextButton(onClick = onClearVisit) {
                        Text("Clear visit marker", style = design.label, color = design.inkMuted)
                    }
                }
            }
            val entries = state.brief?.entries.orEmpty()
            if (entries.isEmpty()) {
                Text(
                    "Open a node or a guest to start collecting evidence the " +
                        "brief can summarize.",
                    style = design.body.copy(fontSize = 12.5.sp),
                    color = design.inkMuted,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            for (entry in entries) {
                BriefRow(
                    entry = entry,
                    design = design,
                    onWhy = { explaining = entry },
                    onDetails = entry.target?.let { target ->
                        { onOpenTarget(target) }
                    },
                )
            }
            state.problem?.let { problem ->
                Text(
                    problem,
                    style = design.body.copy(fontSize = 11.5.sp),
                    color = design.negative,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }

    explaining?.let { entry ->
        val checked = entry.checkedAt?.let { "${clock(it)} UTC" }
            ?: "no timestamp recorded"
        AlertDialog(
            onDismissRequest = { explaining = null },
            title = { Text("Why am I seeing this?") },
            text = {
                Text(
                    entry.why + "\n\nConnection: $connectionName. Evidence checked " +
                        "at: $checked" +
                        (if (entry.lastKnown) " · last-known, not fresh" else "") + ".",
                )
            },
            confirmButton = {
                TextButton(onClick = { explaining = null }) { Text("Close") }
            },
        )
    }
}

@Composable
private fun BriefSurface(
    design: HomeDesign,
    content: @Composable () -> Unit,
) {
    val surface = if (design.isRack) {
        Modifier.border(1.dp, design.hairline, design.tileShape)
    } else {
        Modifier
    }
    Column(
        surface
            .fillMaxWidth()
            .background(
                if (design.isRack) design.field else design.tileMuted,
                if (design.isRack) design.tileShape else design.panelShape,
            )
            .padding(16.dp),
    ) {
        content()
    }
}

@Composable
private fun BriefRow(
    entry: BriefEntry,
    design: HomeDesign,
    onWhy: () -> Unit,
    onDetails: (() -> Unit)?,
) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                entry.headline,
                style = design.title.copy(fontSize = 13.5.sp),
                modifier = Modifier.weight(1f),
            )
            if (entry.lastKnown) {
                Text(
                    "Last-known, not fresh",
                    style = design.mono.copy(fontSize = 9.sp),
                    color = design.warning,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        Text(
            entry.detail,
            style = design.body.copy(fontSize = 12.sp),
            color = design.inkMuted,
            modifier = Modifier.padding(top = 2.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onWhy) {
                Text("Why am I seeing this?", style = design.label, color = design.inkMuted)
            }
            if (onDetails != null) {
                TextButton(onClick = onDetails) {
                    Text("See details", style = design.label, color = design.signal)
                }
            }
        }
    }
}

@Composable
private fun StateTag(status: GuestStatus, design: HomeDesign) {
    val (label, color) = when (status) {
        GuestStatus.running -> "UP" to design.positive
        GuestStatus.stopped -> "OFF" to design.negative
        GuestStatus.unknown -> "?" to design.inkMuted
    }
    Text(
        label,
        style = design.mono.copy(fontSize = 9.sp),
        color = color,
        modifier = Modifier
            .border(1.dp, color.copy(alpha = 0.5f), design.controlShape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

