package com.prady.proxmie.presentation.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.appearance.AppearanceRepository
import com.prady.proxmie.data.companion.GuestPinStore
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.inventory.InventoryReadCoordinator
import com.prady.proxmie.data.notifications.AlertMonitor
import com.prady.proxmie.data.services.ServiceIconLibrary
import com.prady.proxmie.data.services.ServiceLinkStore
import com.prady.proxmie.domain.appearance.isDark
import com.prady.proxmie.domain.companion.resolvePins
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.connections.LivePhase
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.services.ServiceLink
import com.prady.proxmie.presentation.components.ServiceIconBadge
import com.prady.proxmie.presentation.theme.HomeDesign
import com.prady.proxmie.presentation.theme.drawProxmieAppIcon
import com.prady.proxmie.presentation.theme.homeDesign
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import kotlin.time.Instant

/**
 * The popover palette, read from the app's design tokens rather than kept as
 * its own set: the panel uses the same field, tiles, hairlines, ink and signal
 * as the window, so switching theme, home style or accent repaints the panel
 * with everything else instead of leaving it on the palette it was drawn with.
 *
 * The tints are opaque blends of those tokens (never a token's alpha replaced),
 * so a wash over a tile still reads as a wash in either appearance.
 */
private class PanelPalette(design: HomeDesign) {
    val surface = design.field
    val card = design.tile
    val line = design.hairline
    val text = design.ink
    val muted = lerp(design.ink, design.inkMuted, 0.45f)
    val dim = design.inkMuted
    val green = design.positive
    val greenWash = lerp(design.tile, design.positive, 0.16f)
    val greenEdge = lerp(design.tile, design.positive, 0.38f)
    val amber = design.warning
    val red = design.negative
    val neutralWash = lerp(design.tile, design.inkMuted, 0.14f)
    val buttonTop = design.signal
    val buttonBottom = lerp(design.signal, Color.Black, 0.18f)
    val onButton = design.onSignal
}

@Composable
private fun panelPalette(): PanelPalette = PanelPalette(homeDesign())

/**
 * What a click on the menu bar icon opens: the connection line and phase chip,
 * three counts, the pinned guests with their run state, the newest backup, the
 * alert count and when the inventory was last read. Every value comes from the
 * same singletons the app screens use, so the panel never runs a read of its
 * own.
 */
@Composable
fun MenuBarPanel(
    onOpen: () -> Unit,
    onQuit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    val palette = panelPalette()
    val live = koinInject<LiveConnectionController>()
    val inventory = koinInject<InventoryReadCoordinator>()
    val alerts = koinInject<AlertMonitor>()
    val pinStore = koinInject<GuestPinStore>()

    val connection by live.state.collectAsState()
    val snapshot by inventory.latest.collectAsState()
    val alertState by alerts.state.collectAsState()

    val connectionId = connection.saved?.id
    var pins by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(connectionId) {
        pins = connectionId?.let { pinStore.load(it) } ?: emptySet()
    }
    LaunchedEffect(connectionId, pinStore) {
        pinStore.updates.collect { change ->
            if (change.connectionId == connectionId) pins = change.pins
        }
    }

    // The same saved links the Services screen manages, reloaded whenever they
    // are edited, with the artwork already downloaded for them.
    val linkStore = koinInject<ServiceLinkStore>()
    val iconLibrary = koinInject<ServiceIconLibrary>()
    val iconState by iconLibrary.state.collectAsState()
    LaunchedEffect(Unit) { iconLibrary.ensureLoaded() }
    val linksRevision by linkStore.revision.collectAsState()
    var services by remember { mutableStateOf(emptyList<ServiceLink>()) }
    LaunchedEffect(connectionId, linksRevision) {
        services = connectionId?.let { linkStore.load(it) } ?: emptyList()
    }
    val serviceIcons = remember(services, iconState.icons) {
        services.mapNotNull { link ->
            iconState.bytesFor(link.icon, link.iconVariant)?.let { link.id to it }
        }.toMap()
    }
    val uriHandler = LocalUriHandler.current

    // Only the clock moves while the panel is open, so "2 min ago" stays true.
    var now by remember { mutableStateOf(nowInstant()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = nowInstant()
            delay(20_000)
        }
    }

    val inventoryNow = snapshot?.inventory
    val pinned = remember(pins, inventoryNow, connectionId) {
        resolvePins(
            pins = pins,
            connectionId = connectionId,
            guests = inventoryNow?.guests.orEmpty(),
        ).guests.take(3)
    }
    val activeAlerts = alertState.alerts.count { it.active }
    val latestBackup = alertState.backup
        ?.takeIf { it.connectionId == connectionId }
        ?.tasks
        ?.maxByOrNull { it.startedAt }
    val checkedAt = snapshot?.let { Instant.fromEpochMilliseconds(it.cachedAtMillis) }

    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
    ) {
        PanelHeader(connection)
        Spacer(Modifier.height(10.dp))
        Counts(
            running = inventoryNow?.running,
            stopped = inventoryNow?.stopped,
            onlineNodes = inventoryNow?.nodes?.count { it.status == NodeStatus.online },
            nodes = inventoryNow?.nodes?.size,
        )
        Spacer(Modifier.height(10.dp))
        SectionLabel("Services")
        val shownServices = services.take(8)
        if (shownServices.isEmpty()) {
            Text(
                text = "Add services on Home to see them here.",
                style = design.body.copy(fontSize = 12.sp, color = palette.dim),
                modifier = Modifier.padding(start = 2.dp, top = 6.dp, bottom = 6.dp),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                shownServices.chunked(4).forEach { rowLinks ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        rowLinks.forEach { link ->
                            ServiceTile(
                                link = link,
                                bytes = serviceIcons[link.id],
                                modifier = Modifier.weight(1f),
                                onClick = { runCatching { uriHandler.openUri(link.url) } },
                            )
                        }
                        repeat(4 - rowLinks.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        SectionLabel("Pinned")
        if (pinned.isEmpty()) {
            Text(
                text = if (connectionId == null) {
                    "No saved server yet."
                } else {
                    "Pin guests from Home to see them here."
                },
                style = design.body.copy(fontSize = 12.sp, color = palette.dim),
                modifier = Modifier.padding(start = 2.dp, top = 6.dp, bottom = 6.dp),
            )
        } else {
            pinned.forEach { guest -> PinnedRow(guest) }
        }
        Separator()
        SectionLabel("History")
        // One card on a thin rail: the dots line up along it, so the three
        // lines read as a recent sequence and the times form a right column.
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(palette.card)
                // The rail is drawn, not laid out: matchParentSize hands its
                // child fixed constraints, so a 1.dp box would be stretched into
                // a wash across the whole card instead of staying a hairline.
                .drawBehind {
                    val x = 13.dp.toPx()
                    drawLine(
                        color = palette.line,
                        start = Offset(x, 16.dp.toPx()),
                        end = Offset(x, size.height - 16.dp.toPx()),
                        strokeWidth = 1.dp.toPx(),
                    )
                },
        ) {
            Column(Modifier.padding(horizontal = 10.dp)) {
                HistoryRow(
                    dot = palette.backupTone(latestBackup?.result),
                    label = backupLabel(latestBackup?.result),
                    age = latestBackup?.let { agoShort(it.startedAt, now) }.orEmpty(),
                )
                HistoryRow(
                    dot = if (activeAlerts > 0) palette.amber else palette.dim,
                    label = when {
                        activeAlerts == 0 -> "No alerts since last visit"
                        activeAlerts == 1 -> "1 alert since last visit"
                        else -> "$activeAlerts alerts since last visit"
                    },
                    age = "",
                )
                HistoryRow(
                    dot = when {
                        checkedAt == null -> palette.dim
                        snapshot?.stale == true -> palette.amber
                        else -> palette.green
                    },
                    label = when {
                        checkedAt == null -> "Not checked yet"
                        snapshot?.stale == true -> "Inventory read · last known"
                        else -> "Inventory read"
                    },
                    age = checkedAt?.let { agoShort(it, now) }.orEmpty(),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelButton(
                label = "Open Proxmie",
                onClick = onOpen,
                primary = true,
                modifier = Modifier.weight(1f),
            )
            PanelButton(
                label = "Quit",
                onClick = onQuit,
                primary = false,
                modifier = Modifier.width(52.dp),
            )
        }
    }
}

@Composable
private fun PanelHeader(connection: LiveConnectionState) {
    val design = homeDesign()
    val palette = panelPalette()
    val saved = connection.saved
    val phaseDot = when {
        connection.connected -> palette.green
        connection.busy || connection.phase == LivePhase.secondFactor -> palette.amber
        saved == null -> palette.dim
        else -> palette.red
    }
    val appearance = koinInject<AppearanceRepository>()
    val preferences by appearance.state.collectAsState()
    val dark = preferences.isDark(isSystemInDarkTheme())
    Row(verticalAlignment = Alignment.CenterVertically) {
        // The same tile the dock and the menu bar show, not a stand-in.
        Canvas(Modifier.size(30.dp)) {
            drawProxmieAppIcon(dark = dark, radiusFraction = 0.225f)
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "Proxmie",
                style = design.body.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.text,
                ),
            )
            Text(
                text = saved?.let { profile ->
                    val host = profile.primary.url
                        .removePrefix("https://")
                        .substringBefore('/')
                    "${profile.name} · $host"
                } ?: "No saved server",
                style = design.body.copy(fontSize = 11.5.sp, color = palette.dim),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(
            Modifier
                .clip(RoundedCornerShape(99.dp))
                .background(palette.greenWash)
                .border(1.dp, palette.greenEdge, RoundedCornerShape(99.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(phaseDot))
            Spacer(Modifier.width(5.dp))
            Text(
                connection.label,
                style = design.body.copy(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.green,
                ),
            )
        }
    }
}

@Composable
private fun Counts(
    running: Int?,
    stopped: Int?,
    onlineNodes: Int?,
    nodes: Int?,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Count(label = "running", value = running, modifier = Modifier.weight(1f))
        Count(label = "stopped", value = stopped, modifier = Modifier.weight(1f))
        Count(
            label = "nodes online",
            value = onlineNodes,
            suffix = nodes?.let { "/$it" },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun Count(
    label: String,
    value: Int?,
    modifier: Modifier,
    suffix: String? = null,
) {
    val design = homeDesign()
    val palette = panelPalette()
    Column(
        modifier
            .clip(RoundedCornerShape(9.dp))
            .background(palette.card)
            .border(1.dp, palette.line, RoundedCornerShape(9.dp))
            .padding(horizontal = 9.dp, vertical = 7.dp),
    ) {
        Text(
            text = value?.let { "$it${suffix.orEmpty()}" } ?: "—",
            style = design.body.copy(
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.text,
            ),
        )
        Text(label, style = design.body.copy(fontSize = 10.5.sp, color = palette.dim))
    }
}

@Composable
private fun SectionLabel(text: String) {
    val design = homeDesign()
    Text(
        text = text.uppercase(),
        style = design.body.copy(
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.1.sp,
            color = panelPalette().dim,
        ),
        modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 4.dp),
    )
}

/** One saved service: its artwork and name, the whole tile opens the link. */
@Composable
private fun ServiceTile(
    link: ServiceLink,
    bytes: ByteArray?,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val design = homeDesign()
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ServiceIconBadge(
            bytes = bytes,
            label = link.label,
            variant = link.iconVariant,
            size = 34.dp,
        )
        Spacer(Modifier.height(5.dp))
        Text(
            link.label,
            style = design.body.copy(fontSize = 10.5.sp, color = panelPalette().muted),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PinnedRow(guest: LiveGuest) {
    val design = homeDesign()
    val palette = panelPalette()
    val running = guest.status == GuestStatus.running
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            guest.kind.shortLabel,
            style = design.body.copy(fontSize = 10.sp, fontWeight = FontWeight.Medium, color = palette.muted),
            modifier = Modifier.width(28.dp),
        )
        Text(
            guest.name,
            style = design.body.copy(fontSize = 12.5.sp, color = palette.text),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(99.dp))
                .background(if (running) palette.greenWash else palette.neutralWash)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Text(
                if (running) "running" else "stopped",
                style = design.body.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (running) palette.green else palette.muted,
                ),
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "${guest.kind.shortLabel} ${guest.id}",
            style = design.body.copy(fontSize = 11.sp, color = palette.dim),
        )
    }
}

/**
 * One line of the history card: the dot sitting on the card's rail, what
 * happened on the left, and how long ago on the right. The outcome is in the
 * sentence ("Backup failed") and in the dot's colour, never only in colour.
 */
@Composable
private fun HistoryRow(
    dot: Color,
    label: String,
    age: String,
) {
    val design = homeDesign()
    val palette = panelPalette()
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            style = design.body.copy(fontSize = 12.sp, color = palette.text),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (age.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(
                age,
                style = design.body.copy(fontSize = 11.sp, color = palette.dim),
            )
        }
    }
}

/** Succeeded, failed or not run: the dot colours the outcome. */
private fun PanelPalette.backupTone(result: String?): Color = when (result?.lowercase()) {
    null -> dim
    "succeeded" -> green
    "failed" -> red
    else -> amber
}

/** "Backup succeeded" reads as an event; the outcome word stays in the line. */
private fun backupLabel(result: String?): String =
    result?.let { "Backup ${it.lowercase()}" } ?: "No backup yet"

@Composable
private fun Separator() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 6.dp)
            .height(1.dp)
            .background(panelPalette().line),
    )
}

@Composable
private fun PanelButton(
    label: String,
    onClick: () -> Unit,
    primary: Boolean,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    val palette = panelPalette()
    val shape = RoundedCornerShape(8.dp)
    val fill = if (primary) {
        Modifier.background(Brush.linearGradient(listOf(palette.buttonTop, palette.buttonBottom)), shape)
    } else {
        Modifier.border(1.dp, palette.line, shape)
    }
    Box(
        modifier
            .height(30.dp)
            .clip(shape)
            .then(fill)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = design.body.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (primary) palette.onButton else palette.muted,
            ),
        )
    }
}

/**
 * The timeline's right column: "now", "3 min", "19 h", "2 d". Shorter than
 * the sentence form, so it stays a column and never competes with the label.
 */
private fun agoShort(at: Instant, now: Instant): String {
    val minutes = (now - at).inWholeMinutes
    return when {
        minutes < 1 -> "now"
        minutes < 60 -> "$minutes min"
        minutes < 60 * 24 -> "${minutes / 60} h"
        else -> "${minutes / (60 * 24)} d"
    }
}
