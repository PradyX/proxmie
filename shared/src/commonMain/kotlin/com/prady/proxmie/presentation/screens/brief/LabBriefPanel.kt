package com.prady.proxmie.presentation.screens.brief

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.domain.companion.BriefEntry
import com.prady.proxmie.domain.companion.BriefKind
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
            for (guest in pins.guests.take(4)) {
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
                        (if (pins.stale.size == 1) "" else "s") +
                        " are not visible in the current inventory.",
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
            BriefEntries(
                state = state,
                design = design,
                onWhy = { entry -> explaining = entry },
                onDetails = { target -> onOpenTarget(target) },
            )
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
        BriefExplainerDialog(
            entry = entry,
            connectionName = connectionName,
            onDismiss = { explaining = null },
        )
    }
}

/**
 * The evidence rows alone, without pins or the glance surface. This is the
 * same feed Flutter's `HomeActivity` puts inside its "Recent activity" panel.
 */
@Composable
fun HomeBriefActivityRows(
    state: LabBriefUiState,
    connectionName: String,
    onOpenTarget: (BriefTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    var explaining by remember { mutableStateOf<BriefEntry?>(null) }

    Column(modifier.fillMaxWidth()) {
        BriefEntries(
            state = state,
            design = design,
            onWhy = { entry -> explaining = entry },
            onDetails = { target -> onOpenTarget(target) },
        )
        state.problem?.let { problem ->
            Text(
                problem,
                style = design.body.copy(fontSize = 11.5.sp),
                color = design.negative,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }

    explaining?.let { entry ->
        BriefExplainerDialog(
            entry = entry,
            connectionName = connectionName,
            onDismiss = { explaining = null },
        )
    }
}

@Composable
private fun BriefEntries(
    state: LabBriefUiState,
    design: HomeDesign,
    onWhy: (BriefEntry) -> Unit,
    onDetails: (BriefTarget) -> Unit,
) {
    val entries = state.brief?.entries.orEmpty()
    if (entries.isEmpty()) {
        Text(
            "Open a node or a guest to start collecting evidence the brief can summarize.",
            style = design.body.copy(fontSize = 12.5.sp),
            color = design.inkMuted,
        )
    }
    for (entry in entries) {
        BriefRow(
            entry = entry,
            design = design,
            onWhy = { onWhy(entry) },
            onDetails = entry.target?.let { target -> { onDetails(target) } },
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
    val alert = design.isRack && entry.kind == BriefKind.attention
    val ink = if (alert) MaterialTheme.colorScheme.onSecondaryContainer else design.ink
    val detailInk = if (alert) {
        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.82f)
    } else {
        design.inkMuted
    }
    val iconColor = when {
        alert -> ink
        entry.kind == BriefKind.attention -> design.negative
        entry.kind == BriefKind.journal -> design.inkMuted
        else -> design.signal
    }
    val outer = Modifier
        .fillMaxWidth()
        .padding(bottom = if (alert) 6.dp else 0.dp)
    val surface = if (alert) {
        Modifier.background(
            MaterialTheme.colorScheme.secondaryContainer,
            RoundedCornerShape(3.dp),
        )
    } else {
        Modifier
    }

    Column(
        outer
            .then(surface)
            .padding(
                horizontal = if (alert) 12.dp else 0.dp,
                vertical = if (design.isRack) 8.dp else 10.dp,
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BriefGlyphIcon(
                glyph = entry.kind.glyph,
                tint = iconColor,
                size = 20.dp,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                entry.headline,
                style = design.title.copy(fontSize = 13.5.sp, color = ink),
                modifier = Modifier.weight(1f),
            )
            if (entry.lastKnown) {
                Spacer(Modifier.width(8.dp))
                BriefGlyphIcon(
                    glyph = BriefGlyph.history,
                    tint = ink.copy(alpha = 0.68f),
                    size = 16.dp,
                )
            }
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(onClick = onWhy),
                contentAlignment = Alignment.Center,
            ) {
                BriefGlyphIcon(
                    glyph = BriefGlyph.help,
                    tint = ink.copy(alpha = 0.68f),
                    size = 18.dp,
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Column(Modifier.padding(start = 30.dp)) {
            Text(
                entry.detail,
                style = design.body.copy(fontSize = 12.sp, color = detailInk),
            )
            if (onDetails != null) {
                TextButton(
                    onClick = onDetails,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.heightIn(min = 36.dp),
                ) {
                    Text(
                        "See details",
                        style = design.body.copy(
                            fontSize = 12.5.sp,
                            color = if (alert) ink else design.signal,
                        ),
                    )
                }
            }
        }
    }

    if (!alert) {
        Spacer(Modifier.height(2.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(design.hairline))
    }
}

@Composable
private fun BriefExplainerDialog(
    entry: BriefEntry,
    connectionName: String,
    onDismiss: () -> Unit,
) {
    val checked = entry.checkedAt?.let { "${clock(it)} UTC" }
        ?: "no timestamp recorded"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Why am I seeing this?") },
        text = {
            Text(
                entry.why + "\n\nConnection: $connectionName. Evidence checked " +
                    "at: $checked" +
                    (if (entry.lastKnown) " · last-known, not fresh" else "") + ".",
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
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

private val BriefKind.glyph: BriefGlyph
    get() = when (this) {
        BriefKind.changes -> BriefGlyph.changes
        BriefKind.backup -> BriefGlyph.backup
        BriefKind.attention -> BriefGlyph.attention
        BriefKind.journal -> BriefGlyph.journal
    }

/** Small line glyphs matching Flutter's Material outline set without adding an icon artifact. */
private enum class BriefGlyph(vararg val paths: String) {
    changes("M22 12h-4l-3 9L9 3l-3 9H2"),
    backup(
        "M3 8v13h18V8",
        "M2 3h20v5H2z",
        "M10 12h4",
    ),
    attention(
        "M5 22V3",
        "M5 3h14l-2 4 2 4H5",
    ),
    journal(
        "M6 2h12v20l-3-2-3 2-3-2-3 2z",
        "M9 7h6",
        "M9 11h6",
    ),
    history(
        "M3 12a9 9 0 1 0 3-6.7L3 8",
        "M3 3v5h5",
        "M12 7v5l3 2",
    ),
    help(
        "M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20z",
        "M9.1 9a3 3 0 1 1 4.8 2.4c-.9.7-1.4 1.2-1.4 2.1",
    ),
}

@Composable
private fun BriefGlyphIcon(
    glyph: BriefGlyph,
    tint: Color,
    size: Dp,
) {
    val parsed = remember(glyph) {
        glyph.paths.map { PathParser().parsePathString(it).toPath() }
    }
    Canvas(Modifier.size(size)) {
        val factor = this.size.minDimension / 24f
        val stroke = Stroke(
            width = 2f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        scale(factor, factor, pivot = Offset.Zero) {
            parsed.forEach { path ->
                drawPath(path, tint, style = stroke)
            }
            if (glyph == BriefGlyph.help) {
                drawCircle(tint, radius = 1.1f, center = Offset(12f, 17f))
            }
        }
    }
}
