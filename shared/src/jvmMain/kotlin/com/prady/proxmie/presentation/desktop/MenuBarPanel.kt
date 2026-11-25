package com.prady.proxmie.presentation.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.companion.GuestPinStore
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.inventory.InventoryReadCoordinator
import com.prady.proxmie.data.notifications.AlertMonitor
import com.prady.proxmie.domain.companion.resolvePins
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.connections.LivePhase
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.presentation.theme.homeDesign
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import kotlin.time.Instant

/**
 * What a click on the menu bar icon opens: the connection line, three counts,
 * the pinned guests, the newest backup, the active alert count and when the
 * inventory was last read — everything read from the same singletons the app
 * screens use, so the panel never runs a read of its own.
 */
@Composable
fun MenuBarPanel(
    onOpen: () -> Unit,
    onQuit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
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
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 11.dp),
    ) {
        Header(connection)
        Spacer(Modifier.height(11.dp))
        Counts(
            running = inventoryNow?.running,
            stopped = inventoryNow?.stopped,
            onlineNodes = inventoryNow?.nodes?.count { it.status == NodeStatus.online },
            nodes = inventoryNow?.nodes?.size,
        )
        Spacer(Modifier.height(13.dp))
        SectionLabel("Pinned")
        if (pinned.isEmpty()) {
            Text(
                text = if (connectionId == null) {
                    "No saved server yet."
                } else {
                    "Pin guests from Home to see them here."
                },
                style = design.body.copy(fontSize = 12.sp, color = design.inkMuted),
                modifier = Modifier.padding(horizontal = 2.dp, vertical = 7.dp),
            )
        } else {
            pinned.forEach { guest ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        guest.kind.shortLabel,
                        style = design.mono.copy(fontSize = 9.5.sp),
                        modifier = Modifier.width(30.dp),
                    )
                    Text(
                        guest.name,
                        style = design.body.copy(fontSize = 12.5.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.size(5.dp).clip(CircleShape).background(
                            if (guest.status == GuestStatus.running) design.positive
                            else design.inkMuted,
                        ),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        if (guest.status == GuestStatus.running) "running" else "stopped",
                        style = design.body.copy(fontSize = 10.5.sp, color = design.inkMuted),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        "${guest.id}",
                        style = design.mono.copy(fontSize = 9.5.sp),
                    )
                }
            }
        }
        Spacer(Modifier.height(9.dp))
        HorizontalDivider(color = design.hairline)
        InfoRow(
            label = "Backups",
            value = latestBackup?.let { "${it.result.replaceFirstChar { c -> c.uppercase() }} · ${ago(it.startedAt, now)}" }
                ?: "No recent task",
            tone = Color.Unspecified,
        )
        InfoRow(
            label = "Alerts",
            value = when {
                activeAlerts == 0 -> "None active"
                activeAlerts == 1 -> "1 active"
                else -> "$activeAlerts active"
            },
            tone = if (activeAlerts > 0) design.negative else Color.Unspecified,
        )
        InfoRow(
            label = "Checked",
            value = checkedAt?.let {
                if (snapshot?.stale == true) "${ago(it, now)} · last known" else ago(it, now)
            } ?: "Not yet",
            tone = Color.Unspecified,
        )
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            PanelButton(
                label = "Open Proxmie",
                onClick = onOpen,
                primary = true,
                modifier = Modifier.weight(1f),
            )
            PanelButton(label = "Quit", onClick = onQuit, primary = false)
        }
    }
}

@Composable
private fun Header(connection: LiveConnectionState) {
    val design = homeDesign()
    val saved = connection.saved
    val (dot, tone) = when {
        connection.connected -> design.positive to Color.Unspecified
        connection.busy || connection.phase == LivePhase.secondFactor -> design.warning to Color.Unspecified
        saved == null -> design.inkMuted to Color.Unspecified
        else -> design.negative to Color.Unspecified
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(29.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(design.signal),
        ) {
            Text(
                "P",
                style = design.body.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = design.onSignal,
                ),
                modifier = Modifier.align(Alignment.Center),
            )
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "Proxmie",
                style = design.body.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            )
            Text(
                text = saved?.let { profile ->
                    val host = profile.primary.url
                        .removePrefix("https://")
                        .substringBefore('/')
                    "${profile.name} · $host"
                } ?: "No saved server",
                style = design.body.copy(fontSize = 11.sp, color = design.inkMuted),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(5.dp))
            Text(
                connection.label,
                style = design.body.copy(fontSize = 10.5.sp, color = tone),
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
    val design = homeDesign()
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
    Column(
        modifier
            .clip(RoundedCornerShape(9.dp))
            .background(design.tile)
            .padding(horizontal = 9.dp, vertical = 7.dp),
    ) {
        Text(
            text = value?.let { "$it${suffix.orEmpty()}" } ?: "—",
            style = design.numeral.copy(fontSize = 18.sp, lineHeight = 20.sp),
        )
        Spacer(Modifier.height(2.dp))
        Text(label, style = design.body.copy(fontSize = 10.sp, color = design.inkMuted))
    }
}

@Composable
private fun SectionLabel(text: String) {
    val design = homeDesign()
    Text(
        text = text.uppercase(),
        style = design.label.copy(fontSize = 9.5.sp, letterSpacing = 1.1.sp),
        modifier = Modifier.padding(start = 2.dp, bottom = 2.dp),
    )
}

@Composable
private fun InfoRow(label: String, value: String, tone: Color) {
    val design = homeDesign()
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = design.body.copy(fontSize = 12.sp, color = design.inkMuted))
        Spacer(Modifier.weight(1f))
        Text(
            value,
            style = design.body.copy(fontSize = 11.5.sp, color = tone),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PanelButton(
    label: String,
    onClick: () -> Unit,
    primary: Boolean,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    Box(
        modifier
            .height(34.dp)
            .clip(RoundedCornerShape(design.controlRadius))
            .background(if (primary) design.signal else design.tile)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = design.body.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (primary) design.onSignal else design.ink,
            ),
        )
    }
}

/** Compact "2 min ago" wording; the panel never shows a full timestamp. */
private fun ago(at: Instant, now: Instant): String {
    val minutes = (now - at).inWholeMinutes
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 60 * 24 -> "${minutes / 60} h ago"
        else -> "${minutes / (60 * 24)} d ago"
    }
}
