package com.prady.proxmie.presentation.screens.inventory

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.core.common.localMinuteOfDay
import com.prady.proxmie.domain.companion.BriefBackupTask
import com.prady.proxmie.domain.companion.BriefTarget
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.services.ServiceLink
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.presentation.adaptive.LocalWindowWidthClass
import com.prady.proxmie.presentation.adaptive.WindowWidthClass
import com.prady.proxmie.presentation.screens.brief.HomeBriefActivityRows
import com.prady.proxmie.presentation.screens.brief.LabBriefUiState
import com.prady.proxmie.presentation.screens.maintenance.HomeMaintenancePanel
import com.prady.proxmie.presentation.screens.maintenance.MaintenanceUiState
import com.prady.proxmie.presentation.theme.homeDesign
import kotlin.time.Instant

/**
 * Home in the Rack style, following Flutter's `RackHome`: the server caption,
 * an eight-row guest elevation, then the instrument panels in the same order.
 * The page owns one scroll; the guest elevation is not fixed beside it.
 */
@Composable
fun RackHomeDashboard(
    model: HomeModel,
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
    val compact = LocalWindowWidthClass.current == WindowWidthClass.Compact
    val horizontal = if (compact) 20.dp else 36.dp
    Box(
        modifier.fillMaxSize().background(design.field),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .widthIn(max = 1240.dp)
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = horizontal,
                    vertical = if (compact) 20.dp else 36.dp,
                ),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // The guest column and the main stack fit from ~820dp, and the
                // default desktop window leaves ~965dp here; 1020dp collapsed
                // Rack into single bands at that size.
                val wide = maxWidth >= 820.dp
                Column(Modifier.fillMaxWidth()) {
                    if (wide) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(design.gap),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            Modifier.width(292.dp),
                            verticalArrangement = Arrangement.spacedBy(design.gap),
                        ) {
                            GuestRack(
                                guests = model.guests,
                                onGuestClick = onGuestClick,
                                onAllGuests = { onOpenBriefTarget(BriefTarget.guests) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            HomeMaintenancePanel(
                                state = maintenance,
                                onPlan = onPlanMaintenance,
                                onRemove = onRemoveMaintenance,
                                onToggleStep = onToggleMaintenanceStep,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        RackMain(
                            model = model,
                            connectionName = connectionName,
                            includeMaintenance = false,
                            onStorage = onStorage,
                            onServices = onServices,
                            onOpenService = onOpenService,
                            maintenance = maintenance,
                            onPlanMaintenance = onPlanMaintenance,
                            onRemoveMaintenance = onRemoveMaintenance,
                            onToggleMaintenanceStep = onToggleMaintenanceStep,
                            inventory = inventory,
                            brief = brief,
                            onTogglePin = onTogglePin,
                            onClearVisit = onClearVisit,
                            onOpenBriefTarget = onOpenBriefTarget,
                            onGuestClick = onGuestClick,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(design.gap)) {
                        GuestRack(
                            guests = model.guests,
                            onGuestClick = onGuestClick,
                            maxRows = 8,
                            onAllGuests = { onOpenBriefTarget(BriefTarget.guests) },
                        )
                        RackMain(
                            model = model,
                            connectionName = connectionName,
                            onStorage = onStorage,
                            onServices = onServices,
                            onOpenService = onOpenService,
                            maintenance = maintenance,
                            onPlanMaintenance = onPlanMaintenance,
                            onRemoveMaintenance = onRemoveMaintenance,
                            onToggleMaintenanceStep = onToggleMaintenanceStep,
                            inventory = inventory,
                            brief = brief,
                            onTogglePin = onTogglePin,
                            onClearVisit = onClearVisit,
                            onOpenBriefTarget = onOpenBriefTarget,
                            onGuestClick = onGuestClick,
                        )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RackMain(
    model: HomeModel,
    connectionName: String,
    includeMaintenance: Boolean = true,
    onStorage: () -> Unit,
    onServices: () -> Unit,
    onOpenService: (ServiceLink) -> Unit,
    maintenance: MaintenanceUiState,
    onPlanMaintenance: (String, String?, Instant, List<String>) -> Boolean,
    onRemoveMaintenance: (String) -> Unit,
    onToggleMaintenanceStep: (String, String) -> Unit,
    inventory: LiveInventory?,
    brief: LabBriefUiState,
    onTogglePin: (String) -> Unit,
    onClearVisit: () -> Unit,
    onOpenBriefTarget: (BriefTarget) -> Unit,
    onGuestClick: (LiveGuest) -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(design.gap)) {
        VitalsPanel(model)
        ServicesPanel(
            links = model.services,
            icons = model.serviceIconBytes,
            onManage = onServices,
            onOpen = onOpenService,
        )
        RecentTasksPanel(tasks = brief.backupTasks)
        if (!includeMaintenance) {
            // The wide band keeps maintenance under the guest column, so storage
            // takes the main column on its own.
            StoragePanel(model.storages, onStorage)
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Each card needs room for its header, so the band only splits when
                // both halves can hold one without wrapping their labels.
                val two = maxWidth >= 760.dp
                if (two) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(design.gap),
                        verticalAlignment = Alignment.Top,
                    ) {
                        StoragePanel(model.storages, onStorage, Modifier.weight(1f))
                        HomeMaintenancePanel(
                            state = maintenance,
                            onPlan = onPlanMaintenance,
                            onRemove = onRemoveMaintenance,
                            onToggleStep = onToggleMaintenanceStep,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(design.gap)) {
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
        HomePanelFrame(title = "Recent activity", meta = "This visit") {
            HomeBriefActivityRows(
                state = brief,
                connectionName = connectionName,
                onOpenTarget = onOpenBriefTarget,
            )
        }
        model.failure?.let { message -> RackNotice(message) }
        Spacer(Modifier.height(2.dp))
        HomeFooterStrip(model)
    }
}

@Composable
private fun GuestRack(
    guests: List<LiveGuest>,
    onGuestClick: (LiveGuest) -> Unit,
    onAllGuests: () -> Unit,
    maxRows: Int? = null,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    // The guest column has room for every row on tab-sized windows; only the
    // compact stack shortens the list.
    val shown = if (maxRows == null) guests else guests.take(maxRows)
    HomePanelFrame(
        title = "Guests",
        meta = "${guests.size} units",
        modifier = modifier,
    ) {
        if (guests.isEmpty()) {
            Text(
                "No guests in this read.",
                style = design.body.copy(color = design.inkMuted),
            )
        } else {
            Column {
                shown.forEach { guest ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(27.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .clickable { onGuestClick(guest) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(led(guest.status)),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            guest.name,
                            style = design.body.copy(fontSize = 12.5.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${guest.kind.shortLabel} ${guest.id}",
                            style = design.mono.copy(fontSize = 10.sp),
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            when (guest.status) {
                                GuestStatus.running -> "✓"
                                GuestStatus.stopped -> "✕"
                                GuestStatus.unknown -> "–"
                            },
                            style = design.mono.copy(
                                fontSize = 12.sp,
                                lineHeight = 14.sp,
                                color = led(guest.status),
                            ),
                        )
                    }
                    HomeHairline()
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${guests.count { it.status == GuestStatus.running }} RUN · " +
                    "${guests.count { it.status == GuestStatus.stopped }} STOP",
                style = design.label.copy(fontSize = 9.sp),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (guests.isEmpty()) "ALL GUESTS" else "ALL ${guests.size} GUESTS",
                style = design.label.copy(fontSize = 9.sp, color = design.signal),
                maxLines = 1,
                modifier = Modifier
                    .heightIn(min = 32.dp)
                    .clip(design.controlShape)
                    .clickable(onClick = onAllGuests)
                    .padding(horizontal = 6.dp, vertical = 8.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun VitalsPanel(model: HomeModel) {
    val vitals = model.vitals
    val metrics = listOf<@Composable (Modifier) -> Unit>(
        { modifier ->
            HomeMetric(
                label = "Nodes",
                value = "${vitals.nodesOnline} / ${vitals.nodesTotal}",
                unit = "online",
                fraction = if (vitals.nodesTotal == 0) null else vitals.nodesOnline.toDouble() / vitals.nodesTotal,
                modifier = modifier,
            )
        },
        { modifier ->
            HomeMetric(
                label = "Guests",
                value = "${vitals.running}",
                unit = "running",
                fraction = if (vitals.guestsTotal == 0) null else vitals.running.toDouble() / vitals.guestsTotal,
                modifier = modifier,
            )
        },
        { modifier ->
            HomeMetric(
                label = "Load",
                value = percent(vitals.cpu).replace("%", ""),
                unit = if (percent(vitals.cpu) == "—") null else "%",
                fraction = vitals.cpu,
                modifier = modifier,
            )
        },
        { modifier ->
            HomeMetric(
                label = "Memory",
                value = usedValue(vitals.memoryUsed),
                unit = usedUnit(vitals.memoryUsed, vitals.memoryTotal),
                fraction = vitals.memoryFraction,
                modifier = modifier,
            )
        },
    )
    HomePanelFrame(
        contentPadding = PaddingValues(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 16.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 560.dp) {
                Column(Modifier.fillMaxWidth()) {
                    metrics.forEachIndexed { index, metric ->
                        if (index > 0) HomeHairline(Modifier.padding(vertical = 9.dp))
                        metric(Modifier.fillMaxWidth())
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    metrics.forEachIndexed { index, metric ->
                        if (index > 0) {
                            Box(
                                Modifier
                                    .fillMaxHeight()
                                    .width(1.dp)
                                    .background(homeDesign().hairline),
                            )
                        }
                        metric(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ServicesPanel(
    links: List<ServiceLink>,
    icons: Map<String, ByteArray>,
    onManage: () -> Unit,
    onOpen: (ServiceLink) -> Unit,
) {
    val design = homeDesign()
    HomePanelFrame(
        title = "Your services",
        meta = "${links.size} saved",
        action = { HomeAction("Edit", onManage) },
    ) {
        if (links.isEmpty()) {
            Text(
                "No services yet. Add the addresses you open every day.",
                style = design.body.copy(color = design.inkMuted),
            )
        } else {
            HomeServiceGrid(
                links = links,
                icons = icons,
                artwork = 58.dp,
                gap = 6.dp,
                minCell = 100.dp,
                corner = design.tileRadius,
                tileBackground = Color.Transparent,
                tilePadding = PaddingValues(horizontal = 8.dp, vertical = 14.dp),
                labelStyle = design.body.copy(fontSize = 12.5.sp),
                labelWeight = FontWeight.Normal,
                labelGap = 9.dp,
                onOpen = onOpen,
            )
        }
    }
}

@Composable
private fun RecentTasksPanel(tasks: List<BriefBackupTask>) {
    val design = homeDesign()
    val shown = tasks.sortedByDescending { it.startedAt }.take(4)
    HomePanelFrame(title = "Recent tasks", meta = "${tasks.size} tracked") {
        if (shown.isEmpty()) {
            Text(
                "No backup tasks have been observed for this connection yet.",
                style = design.body.copy(color = design.inkMuted),
            )
            return@HomePanelFrame
        }
        Column {
            shown.forEachIndexed { index, task ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        rackClock(localMinuteOfDay(task.startedAt)),
                        style = design.mono.copy(fontSize = 10.sp),
                    )
                    Spacer(Modifier.width(14.dp))
                    Text(
                        "vzdump · ${task.guestId?.toString() ?: "node"} on ${task.node}",
                        style = design.body.copy(fontSize = 12.5.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    task.durationSeconds?.takeIf { it >= 0 }?.let { seconds ->
                        Text(
                            if (seconds < 90) "${seconds}s" else "${(seconds + 59) / 60}m",
                            style = design.mono.copy(fontSize = 10.sp),
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    val (label, color) = when (task.result) {
                        "succeeded" -> "OK" to design.positive
                        "warning" -> "WARN" to design.warning
                        "failed" -> "FAILED" to design.negative
                        "running" -> "RUN" to design.signal
                        else -> "?" to design.inkMuted
                    }
                    Text(
                        label,
                        style = design.label.copy(fontSize = 9.5.sp, color = color),
                    )
                }
                if (index < shown.lastIndex) HomeHairline()
            }
        }
    }
}

@Composable
private fun StoragePanel(
    storages: List<StorageMount>,
    onStorage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    HomePanelFrame(
        title = "Storage",
        meta = if (storages.size == 1) "1 datastore" else "${storages.size} datastores",
        modifier = modifier,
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
                Column(Modifier.padding(vertical = 7.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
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
                    Spacer(Modifier.height(5.dp))
                    HomeTrack(storage.fraction, height = 3.dp)
                }
                if (index < storages.take(4).lastIndex) HomeHairline()
            }
        }
    }
}

@Composable
private fun HomeFooterStrip(model: HomeModel) {
    val design = homeDesign()
    val read = "LAST SYNC ${rackClock(localMinuteOfDay(model.checkedAt))}".uppercase()
    val facts = listOf(
        read,
        "${model.guests.count { it.status == GuestStatus.running }} RUNNING · " +
            "${model.guests.count { it.status == GuestStatus.stopped }} STOPPED",
        "${model.nodes.size} NODES · ${model.guests.size} GUESTS",
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val style = design.mono.copy(
            fontSize = 9.5.sp,
            letterSpacing = 0.8.sp,
            color = design.inkMuted,
        )
        if (maxWidth >= 620.dp) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                facts.forEachIndexed { index, fact ->
                    if (index > 0) Spacer(Modifier.weight(1f))
                    Text(fact, style = style, maxLines = 1)
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                facts.forEach { fact -> Text(fact, style = style) }
            }
        }
    }
}

@Composable
private fun RackNotice(message: String) {
    val design = homeDesign()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(design.tileShape)
            .background(design.tileMuted)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text("REFRESH FAILED", style = design.label.copy(color = design.warning))
        Spacer(Modifier.height(4.dp))
        Text(message, style = design.body.copy(color = design.inkMuted))
    }
}

private fun rackClock(minuteOfDay: Int): String {
    val hour = (minuteOfDay / 60).toString().padStart(2, '0')
    val minute = (minuteOfDay % 60).toString().padStart(2, '0')
    return "$hour:$minute"
}
