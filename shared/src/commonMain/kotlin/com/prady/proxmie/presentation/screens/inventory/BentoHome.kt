package com.prady.proxmie.presentation.screens.inventory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.core.common.localMinuteOfDay
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.domain.companion.BriefTarget
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.services.ServiceLink
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.presentation.screens.brief.HomeLabBriefPanel
import com.prady.proxmie.presentation.screens.brief.LabBriefUiState
import com.prady.proxmie.presentation.screens.maintenance.HomeMaintenancePanel
import com.prady.proxmie.presentation.screens.maintenance.MaintenanceUiState
import com.prady.proxmie.presentation.theme.HomeDesign
import com.prady.proxmie.presentation.theme.homeDesign
import kotlin.time.Instant

/**
 * Home in the Bento style — Flutter's default: a soft editorial grid of tiles
 * on the field, one per concern. It reads the same [HomeModel] as Rack; only
 * the composition changes.
 */
@Composable
fun BentoHomeDashboard(
    model: HomeModel,
    title: String = "Home lab",
    connected: Boolean = model.fresh,
    onGuestClick: (LiveGuest) -> Unit,
    onStorage: () -> Unit,
    onServices: () -> Unit,
    onOpenService: (ServiceLink) -> Unit,
    maintenance: MaintenanceUiState = MaintenanceUiState(),
    onPlanMaintenance: (String, String?, Instant, List<String>) -> Boolean = { _, _, _, _ -> false },
    onRemoveMaintenance: (String) -> Unit = {},
    onToggleMaintenanceStep: (String, String) -> Unit = { _, _ -> },
    inventory: LiveInventory? = null,
    brief: LabBriefUiState = LabBriefUiState(),
    onTogglePin: (String) -> Unit = {},
    onClearVisit: () -> Unit = {},
    onOpenBriefTarget: (BriefTarget) -> Unit = {},
    connectionName: String = "Home lab",
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val horizontal = 36.dp
        // Flutter measures Bento's breakpoint after the page padding.
        val wide = maxWidth - horizontal * 2 >= 720.dp
        Column(
            Modifier
                .fillMaxSize()
                .background(design.field)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = horizontal, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(design.gap),
        ) {
            BentoHeader(model = model, connected = connected)
            if (wide) {
                BentoColumns(
                    gap = design.gap,
                    left = {
                        Column(verticalArrangement = Arrangement.spacedBy(design.gap)) {
                            RightNowPanel(model)
                            ServicesPanel(
                                model.services,
                                model.serviceIconBytes,
                                onServices,
                                onOpenService,
                            )
                        }
                    },
                    right = {
                        Column(verticalArrangement = Arrangement.spacedBy(design.gap)) {
                            GuestsPanel(model, onGuestClick)
                            // The brief band closes the column and takes whatever
                            // height the wider left column has left over.
                            NeedsYouPanel(
                                model = model,
                                onGuestClick = onGuestClick,
                                onStorage = onStorage,
                                onOpenBriefTarget = onOpenBriefTarget,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    },
                )
                HomeLabBriefPanel(
                    state = brief,
                    inventory = inventory,
                    connectionName = connectionName,
                    onTogglePin = onTogglePin,
                    onClearVisit = onClearVisit,
                    onOpenTarget = onOpenBriefTarget,
                    onOpenGuest = onGuestClick,
                )
                NodesPanel(model)
                StoragePanel(model.storages, onStorage)
                HomeMaintenancePanel(
                    state = maintenance,
                    onPlan = onPlanMaintenance,
                    onRemove = onRemoveMaintenance,
                    onToggleStep = onToggleMaintenanceStep,
                )
            } else {
                RightNowPanel(model)
                NeedsYouPanel(
                    model = model,
                    onGuestClick = onGuestClick,
                    onStorage = onStorage,
                    onOpenBriefTarget = onOpenBriefTarget,
                )
                ServicesPanel(
                    model.services,
                    model.serviceIconBytes,
                    onServices,
                    onOpenService,
                )
                GuestsPanel(model, onGuestClick)
                HomeLabBriefPanel(
                    state = brief,
                    inventory = inventory,
                    connectionName = connectionName,
                    onTogglePin = onTogglePin,
                    onClearVisit = onClearVisit,
                    onOpenTarget = onOpenBriefTarget,
                    onOpenGuest = onGuestClick,
                )
                NodesPanel(model)
                StoragePanel(model.storages, onStorage)
                HomeMaintenancePanel(
                    state = maintenance,
                    onPlan = onPlanMaintenance,
                    onRemove = onRemoveMaintenance,
                    onToggleStep = onToggleMaintenanceStep,
                )
            }
        }
    }
}

private enum class BentoColumn { Left, Right }

/**
 * The wide band's two columns. The left column is measured first, then the
 * right one is measured once at the taller of the two natural heights, so its
 * weighted brief band absorbs the leftover space instead of leaving the field
 * empty below it.
 *
 * This is a [SubcomposeLayout] rather than a plain `Layout` with `IntrinsicSize`
 * for two reasons: the service grid is a `BoxWithConstraints` feeding a
 * `FlowRow` (wider intrinsics are unavailable there), and Compose forbids
 * measuring the same measurable twice — so the left height has to exist before
 * the right column is composed at all. The right column is only asked for its
 * intrinsic height, never measured twice.
 */
@Composable
private fun BentoColumns(
    gap: Dp,
    left: @Composable () -> Unit,
    right: @Composable () -> Unit,
) {
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val gapPx = gap.roundToPx()
        val width = constraints.maxWidth
        val inner = (width - gapPx).coerceAtLeast(0)
        val leftWidth = (inner * 0.6f).toInt()
        val rightWidth = (inner - leftWidth).coerceAtLeast(0)

        val leftPlaceable = subcompose(BentoColumn.Left) { left() }
            .first()
            .measure(
                Constraints(
                    minWidth = leftWidth,
                    maxWidth = leftWidth,
                    minHeight = 0,
                    maxHeight = Constraints.Infinity,
                ),
            )
        val rightMeasurable = subcompose(BentoColumn.Right) { right() }.first()
        val naturalRight = runCatching { rightMeasurable.maxIntrinsicHeight(rightWidth) }
            .getOrDefault(0)
        val height = maxOf(leftPlaceable.height, naturalRight)
        val rightPlaceable = rightMeasurable.measure(
            Constraints(
                minWidth = rightWidth,
                maxWidth = rightWidth,
                minHeight = height,
                maxHeight = height,
            ),
        )
        layout(width, height) {
            leftPlaceable.placeRelative(0, 0)
            rightPlaceable.placeRelative(leftWidth + gapPx, 0)
        }
    }
}

@Composable
private fun BentoHeader(model: HomeModel, connected: Boolean) {
    val design = homeDesign()
    Column(Modifier.padding(bottom = 4.dp)) {
        Text(
            greeting(),
            style = design.display,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(design.tile)
                    .border(1.dp, design.hairline, RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (connected) design.positive else design.negative),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    if (connected) "Online" else "Offline",
                    style = design.body.copy(
                        fontSize = 11.5.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                "Read ${clockOf(localMinuteOfDay(model.checkedAt))}",
                style = design.mono.copy(color = design.inkMuted),
            )
        }
    }
}

private fun greeting(): String = when (localMinuteOfDay(nowInstant()) / 60) {
    in 0..4 -> "Good night."
    in 5..11 -> "Good morning."
    in 12..17 -> "Good afternoon."
    else -> "Good evening."
}

private fun clockOf(minuteOfDay: Int): String {
    val hour = (minuteOfDay / 60).toString().padStart(2, '0')
    val minute = (minuteOfDay % 60).toString().padStart(2, '0')
    return "$hour:$minute"
}

private enum class NeedsTarget { guest, storage, nodes, guests }

private data class NeedsIssue(
    val detail: String,
    val action: String,
    val target: NeedsTarget,
    val guest: LiveGuest? = null,
)

/**
 * Flutter chooses the single highest real signal: a hot guest, a nearly full
 * datastore, then an offline node. Nothing is inferred beyond this read.
 */
private fun needsIssue(model: HomeModel): NeedsIssue? {
    val hot = model.guests.maxByOrNull { it.metrics.memoryFraction ?: -1.0 }
    val hotFraction = hot?.metrics?.memoryFraction
    if (hot != null && hotFraction != null && hotFraction >= 0.8) {
        val used = hot.metrics.memory
        val total = hot.metrics.maxMemory
        return NeedsIssue(
            detail = if (used != null && total != null) {
                "${hot.name} holds ${bytes(used)} of ${bytes(total)} (${percent(hotFraction)})."
            } else {
                "${hot.name} memory is at ${percent(hotFraction)}."
            },
            action = "Inspect guest",
            target = NeedsTarget.guest,
            guest = hot,
        )
    }
    val mount = model.storages.maxByOrNull { it.fraction ?: -1.0 }
    val mountFraction = mount?.fraction
    if (mount != null && mountFraction != null && mountFraction >= 0.85) {
        return NeedsIssue(
            detail = "${mount.target.storage} is ${percent(mountFraction)} full.",
            action = "Open storage",
            target = NeedsTarget.storage,
        )
    }
    if (model.vitals.nodesOffline > 0) {
        return NeedsIssue(
            detail = "${model.vitals.nodesOffline} of ${model.vitals.nodesTotal} nodes are offline in this read.",
            action = "Open nodes",
            target = NeedsTarget.nodes,
        )
    }
    if (model.failure != null) {
        return NeedsIssue(
            detail = model.failure,
            action = "Open nodes",
            target = NeedsTarget.nodes,
        )
    }
    return null
}

@Composable
private fun NeedsYouPanel(
    model: HomeModel,
    onGuestClick: (LiveGuest) -> Unit,
    onStorage: () -> Unit,
    onOpenBriefTarget: (BriefTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    val issue = needsIssue(model)
    Column(
        modifier
            .clip(RoundedCornerShape(design.panelCorner))
            .background(design.inkTile)
            .padding(24.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "NEEDS YOU",
                style = design.label.copy(color = design.onInkTile.copy(alpha = 0.58f)),
                modifier = Modifier.weight(1f),
            )
            Text(
                if (issue == null) "ALL CLEAR" else "1 ISSUE",
                style = design.label.copy(color = design.onInkTile.copy(alpha = 0.58f)),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            issue?.detail
                ?: "Every visible node is online and no guest or datastore is above its threshold.",
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            style = design.title.copy(
                color = design.onInkTile,
                fontSize = 17.sp,
                lineHeight = 23.sp,
            ),
        )
        Spacer(Modifier.height(16.dp))
        Row(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(design.onInkTile.copy(alpha = 0.10f))
                .clickable {
                    when (issue?.target) {
                        NeedsTarget.guest -> issue.guest?.let(onGuestClick)
                        NeedsTarget.storage -> onStorage()
                        NeedsTarget.nodes -> onOpenBriefTarget(BriefTarget.nodes)
                        NeedsTarget.guests, null -> onOpenBriefTarget(BriefTarget.guests)
                    }
                }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                issue?.action ?: "Open guests",
                style = design.body.copy(color = design.onInkTile),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                if (issue == null) "→" else "↗",
                style = design.body.copy(color = design.onInkTile),
            )
        }
    }
}

@Composable
private fun RightNowPanel(model: HomeModel, modifier: Modifier = Modifier) {
    val design = homeDesign()
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val vitals = model.vitals
    val nodeName = when {
        vitals.nodesTotal == 0 -> "No nodes"
        vitals.nodesTotal == 1 -> model.nodes.singleOrNull()?.node?.name ?: "1 node"
        else -> "${vitals.nodesTotal} nodes"
    }
    val metrics = listOf(
        HomeMetricSpec(
            label = "Nodes",
            value = "${vitals.nodesOnline} / ${vitals.nodesTotal}",
            unit = "online",
            fraction = if (vitals.nodesTotal == 0) null else vitals.nodesOnline.toDouble() / vitals.nodesTotal,
            detail = "${vitals.nodesOffline} offline · ${vitals.nodesUnknown} unknown",
        ),
        HomeMetricSpec(
            label = "Guests",
            value = "${vitals.running}",
            unit = "running",
            fraction = if (vitals.guestsTotal == 0) null else vitals.running.toDouble() / vitals.guestsTotal,
            detail = "${vitals.stopped} stopped · ${vitals.guestsUnknown} unknown · ${vitals.templates} templates",
        ),
        HomeMetricSpec(
            label = "Load",
            value = percent(vitals.cpu),
            unit = if (vitals.cpu == null) null else "%",
            fraction = vitals.cpu,
            detail = "Online nodes · CPU weighted",
        ),
        HomeMetricSpec(
            label = "Memory",
            value = usedValue(vitals.memoryUsed),
            unit = usedUnit(vitals.memoryUsed, vitals.memoryTotal),
            fraction = vitals.memoryFraction,
            detail = "Online nodes with complete memory data",
        ),
    )
    HomePanelFrame(
        title = "Right now",
        meta = nodeName,
        modifier = modifier,
        contentPadding = PaddingValues(start = 24.dp, top = 24.dp, end = 24.dp, bottom = 18.dp),
    ) {
        BoxWithConstraints {
            val oneRow = maxWidth >= 760.dp
            if (oneRow) {
                Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    metrics.forEach { metric ->
                        BentoMetric(metric, Modifier.weight(1f))
                    }
                }
            } else if (largeText) {
                // At 200% text the two-column readout turns each label into an
                // ellipsis. Keep one full-width metric per row so the value,
                // unit and detail all remain readable.
                Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    metrics.forEach { metric ->
                        BentoMetric(metric, Modifier.fillMaxWidth())
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
                    metrics.chunked(2).forEach { line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            line.forEach { metric ->
                                BentoMetric(metric, Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(21.dp))
        Text(
            "${vitals.running} guests running, ${vitals.stopped} stopped. " +
                "Read at ${clockOf(localMinuteOfDay(model.checkedAt))}.",
            style = design.body.copy(color = design.inkMuted),
        )
    }
}

private data class HomeMetricSpec(
    val label: String,
    val value: String,
    val unit: String?,
    val fraction: Double?,
    val detail: String,
)

@Composable
private fun BentoMetric(metric: HomeMetricSpec, modifier: Modifier = Modifier) {
    HomeMetric(
        label = metric.label,
        value = metric.value,
        unit = metric.unit,
        fraction = metric.fraction,
        modifier = modifier.padding(vertical = 8.dp),
        detail = metric.detail,
    )
}

@Composable
private fun GuestsPanel(
    model: HomeModel,
    onGuestClick: (LiveGuest) -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    val active = model.guests
    val shown = active.take(6)
    HomePanelFrame(
        title = "Guests",
        meta = "${active.size} units",
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
    ) {
        if (active.isEmpty()) {
            Text(
                "No guests in this read.",
                style = design.body.copy(color = design.inkMuted),
            )
        } else {
            Column {
                shown.forEachIndexed { index, guest ->
                    BentoGuestRow(guest, onClick = { onGuestClick(guest) })
                    if (index < shown.lastIndex) HomeHairline()
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${active.count { it.status == GuestStatus.running }} running · " +
                    "${active.count { it.status == GuestStatus.stopped }} stopped",
                style = design.body.copy(color = design.inkMuted),
                modifier = Modifier.weight(1f),
            )
            if (active.size > shown.size) {
                Text("+${active.size - shown.size} more", style = design.label)
            }
        }
    }
}

@Composable
private fun BentoGuestRow(guest: LiveGuest, onClick: () -> Unit) {
    val design = homeDesign()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(led(guest.status)))
        Spacer(Modifier.width(10.dp))
        Text(
            guest.name,
            style = design.body,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "${guest.kind.shortLabel} ${guest.id}",
            style = design.mono,
        )
    }
}

@Composable
private fun ServicesPanel(
    links: List<ServiceLink>,
    icons: Map<String, ByteArray>,
    onManage: () -> Unit,
    onOpen: (ServiceLink) -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    HomePanelFrame(
        title = "Your services",
        meta = if (links.isEmpty()) null else "${links.size}",
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        action = { HomeAction("Manage", onManage) },
    ) {
        if (links.isEmpty()) {
            Text(
                "Add the addresses you open every day.",
                style = design.body.copy(color = design.inkMuted),
            )
        } else {
            HomeServiceGrid(
                links = links,
                icons = icons,
                artwork = 56.dp,
                gap = 10.dp,
                minCell = 92.dp,
                corner = design.tileRadius,
                tileBackground = design.tileMuted,
                tilePadding = PaddingValues(horizontal = 10.dp, vertical = 16.dp),
                labelStyle = design.body.copy(fontSize = 12.5.sp),
                labelWeight = FontWeight.Medium,
                labelGap = 10.dp,
                onOpen = onOpen,
            )
        }
    }
}

@Composable
private fun NodesPanel(model: HomeModel, modifier: Modifier = Modifier) {
    val design = homeDesign()
    HomePanelFrame(
        title = "Nodes",
        meta = "${model.vitals.nodesOnline} online",
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
    ) {
        if (model.nodes.isEmpty()) {
            Text(
                "The cluster returned no nodes.",
                style = design.body.copy(color = design.inkMuted),
            )
        } else {
            Column {
                model.nodes.forEachIndexed { index, entry ->
                    val metrics = entry.node.metrics
                    val disk = if (metrics.disk != null && metrics.maxDisk != null && metrics.maxDisk > 0) {
                        metrics.disk.toDouble() / metrics.maxDisk
                    } else {
                        null
                    }
                    Column(Modifier.padding(vertical = 9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                entry.node.name,
                                style = design.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                entry.node.status.name.uppercase(),
                                style = design.label.copy(
                                    color = when (entry.node.status) {
                                        NodeStatus.online -> design.positive
                                        NodeStatus.offline -> design.negative
                                        NodeStatus.unknown -> design.inkMuted
                                    },
                                ),
                            )
                        }
                        if (entry.node.status == NodeStatus.online) {
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                NodeStat("CPU", percent(metrics.cpu), metrics.cpu, Modifier.weight(1f))
                                NodeStat("MEM", percent(metrics.memoryFraction), metrics.memoryFraction, Modifier.weight(1f))
                                NodeStat("DISK", percent(disk), disk, Modifier.weight(1f))
                            }
                            Spacer(Modifier.height(7.dp))
                            Text(
                                "${entry.guests.count { !it.template }} guests · uptime ${uptime(metrics.uptime)}",
                                style = design.mono,
                            )
                        } else {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Offline in this read — values are not current.",
                                style = design.body.copy(color = design.inkMuted),
                            )
                        }
                    }
                    if (index < model.nodes.lastIndex) HomeHairline()
                }
            }
        }
    }
}

@Composable
private fun NodeStat(label: String, text: String, fraction: Double?, modifier: Modifier = Modifier) {
    val design = homeDesign()
    Column(modifier) {
        Text(label, style = design.label)
        Text(text, style = design.mono.copy(color = design.ink), maxLines = 1)
        Spacer(Modifier.height(3.dp))
        HomeTrack(fraction, height = 2.dp)
    }
}

@Composable
private fun StoragePanel(storages: List<StorageMount>, onStorage: () -> Unit, modifier: Modifier = Modifier) {
    val design = homeDesign()
    HomePanelFrame(
        title = "Storage",
        meta = if (storages.size == 1) "1 datastore" else "${storages.size} datastores",
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        action = { HomeAction("Storage and backups", onStorage) },
    ) {
        if (storages.isEmpty()) {
            Text(
                "No storage is visible yet.",
                style = design.body.copy(color = design.inkMuted),
            )
            return@HomePanelFrame
        }
        Column {
            storages.take(4).forEachIndexed { index, storage ->
                Column(Modifier.padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            storage.target.storage,
                            style = design.title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (storage.status == StorageStatus.available) percent(storage.fraction) else storage.status.name,
                            style = design.label.copy(
                                color = if (storage.status == StorageStatus.available) design.inkMuted else design.negative,
                            ),
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "${storage.target.node} · ${storage.content.joinToString(" · ")} · " +
                            if (storage.status == StorageStatus.available) {
                                "${bytes(storage.used)} / ${bytes(storage.total)}"
                            } else {
                                "usage is not current"
                            },
                        style = design.mono,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    HomeTrack(storage.fraction, height = 4.dp)
                }
                if (index < storages.take(4).lastIndex) HomeHairline()
            }
        }
    }
}

/** Running is a positive LED; stopped is negative; unknown stays muted. */
@Composable
internal fun led(status: GuestStatus): androidx.compose.ui.graphics.Color {
    val design: HomeDesign = homeDesign()
    return when (status) {
        GuestStatus.running -> design.positive
        GuestStatus.stopped -> design.negative
        GuestStatus.unknown -> design.inkMuted
    }
}
