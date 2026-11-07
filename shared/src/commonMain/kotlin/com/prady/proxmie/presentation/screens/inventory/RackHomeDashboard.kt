package com.prady.proxmie.presentation.screens.inventory

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.domain.companion.BriefTarget
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.services.ServiceLink
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.presentation.components.ServiceIconBadge
import com.prady.proxmie.presentation.screens.brief.HomeLabBriefPanel
import com.prady.proxmie.presentation.screens.brief.LabBriefUiState
import com.prady.proxmie.presentation.screens.maintenance.HomeMaintenancePanel
import com.prady.proxmie.presentation.screens.maintenance.MaintenanceUiState
import com.prady.proxmie.presentation.theme.homeDesign
import kotlin.time.Instant

/**
 * Home in the Rack style: a guest elevation on the left, then hairline
 * instrument strips for vitals, services, nodes and storage. It reads the same
 * [HomeModel] as Bento; every surface, numeral and divider comes from the
 * HomeDesign token set, so it no longer leans on Material cards.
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
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(design.field),
    ) {
        val wide = maxWidth >= 900.dp
        if (wide) {
            Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
                RackChrome(model)
                Spacer(Modifier.height(design.gap))
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    GuestRack(
                        guests = model.guests,
                        onGuestClick = onGuestClick,
                        maxRows = 14,
                        modifier = Modifier.width(292.dp),
                    )
                    Spacer(Modifier.width(design.gap))
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(design.gap),
                    ) {
                        VitalsPanel(model)
                        ServicesPanel(
                            model.services,
                            model.serviceIconBytes,
                            onServices,
                            onOpenService,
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
                        model.failure?.let { message -> RackNotice(message) }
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
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(design.gap),
            ) {
                RackChrome(model)
                GuestRack(
                    guests = model.guests,
                    onGuestClick = onGuestClick,
                    maxRows = 6,
                )
                VitalsPanel(model)
                ServicesPanel(
                    model.services,
                    model.serviceIconBytes,
                    onServices,
                    onOpenService,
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
                model.failure?.let { message -> RackNotice(message) }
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

@Composable
private fun RackChrome(model: HomeModel) {
    HomeStatusLine(model, Modifier.fillMaxWidth())
}

@Composable
private fun GuestRack(
    guests: List<LiveGuest>,
    onGuestClick: (LiveGuest) -> Unit,
    maxRows: Int,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    val shown = guests.take(maxRows)
    HomePanelFrame(
        title = "Guests",
        meta = "${guests.size} units",
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (guests.isEmpty()) {
            Text(
                "No guests in this read.",
                style = design.body.copy(color = design.inkMuted),
            )
        } else {
            Column {
                shown.forEachIndexed { index, guest ->
                    RackGuestRow(guest, onClick = { onGuestClick(guest) })
                    if (index < shown.lastIndex) HomeHairline()
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${guests.count { it.status == GuestStatus.running }} RUN · " +
                        "${guests.count { it.status == GuestStatus.stopped }} STOP",
                    style = design.label,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                )
                if (guests.size > shown.size) {
                    Text("+${guests.size - shown.size} MORE", style = design.label.copy(color = design.signal))
                }
            }
        }
    }
}

@Composable
private fun RackGuestRow(guest: LiveGuest, onClick: () -> Unit) {
    val design = homeDesign()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(2.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(led(guest.status)))
        Spacer(Modifier.width(9.dp))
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
        Spacer(Modifier.width(8.dp))
        Text(
            when (guest.status) {
                GuestStatus.running -> "✓"
                GuestStatus.stopped -> "✕"
                GuestStatus.unknown -> "–"
            },
            style = design.mono.copy(color = led(guest.status)),
        )
    }
}

@Composable
private fun VitalsPanel(model: HomeModel) {
    val design = homeDesign()
    val vitals = model.vitals
    HomePanelFrame(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            HomeMetric(
                label = "Nodes",
                value = "${vitals.nodesOnline} / ${vitals.nodesTotal}",
                unit = "online",
                fraction = if (vitals.nodesTotal == 0) null else vitals.nodesOnline.toDouble() / vitals.nodesTotal,
                modifier = Modifier.weight(1f),
            )
            MetricRule()
            HomeMetric(
                label = "Guests",
                value = "${vitals.running}",
                unit = "running",
                fraction = if (vitals.guestsTotal == 0) null else vitals.running.toDouble() / vitals.guestsTotal,
                modifier = Modifier.weight(1f),
            )
            MetricRule()
            HomeMetric(
                label = "Load",
                value = percent(vitals.cpu),
                unit = null,
                fraction = vitals.cpu,
                modifier = Modifier.weight(1f),
            )
            MetricRule()
            HomeMetric(
                label = "Memory",
                value = usedValue(vitals.memoryUsed),
                unit = usedUnit(vitals.memoryUsed, vitals.memoryTotal),
                fraction = vitals.memoryFraction,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MetricRule() {
    val design = homeDesign()
    Box(Modifier.width(1.dp).height(62.dp).background(design.hairline))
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
        meta = if (links.isEmpty()) null else "${links.size}",
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        action = { HomeAction("Manage", onManage) },
    ) {
        if (links.isEmpty()) {
            Text(
                "No services yet. Add the addresses you open every day.",
                style = design.body.copy(color = design.inkMuted),
            )
        } else {
            Column {
                links.take(4).forEachIndexed { index, link ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(2.dp))
                            .clickable { onOpen(link) }
                            .padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ServiceIconBadge(
                            bytes = icons[link.id],
                            label = link.label,
                            variant = link.iconVariant,
                            size = 30.dp,
                        )
                        Spacer(Modifier.width(9.dp))
                        Text(
                            link.label,
                            style = design.body,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            link.addressLabel,
                            style = design.mono,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (index < links.take(4).lastIndex) HomeHairline()
                }
            }
        }
    }
}

@Composable
private fun NodesPanel(model: HomeModel) {
    val design = homeDesign()
    if (model.nodes.isEmpty()) return
    HomePanelFrame(
        title = "Nodes",
        meta = "${model.vitals.nodesOnline} online",
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column {
            model.nodes.forEachIndexed { index, entry ->
                val metrics = entry.node.metrics
                val disk = if (metrics.disk != null && metrics.maxDisk != null && metrics.maxDisk > 0) {
                    metrics.disk.toDouble() / metrics.maxDisk
                } else {
                    null
                }
                Column(Modifier.padding(vertical = 8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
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
                            RackNodeMetric("CPU", percent(metrics.cpu), metrics.cpu, Modifier.weight(1f))
                            RackNodeMetric("MEM", percent(metrics.memoryFraction), metrics.memoryFraction, Modifier.weight(1f))
                            RackNodeMetric("DISK", percent(disk), disk, Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(7.dp))
                        Text(
                            "${entry.guests.count { !it.template }} guests · uptime ${uptime(metrics.uptime)}",
                            style = design.mono,
                        )
                    } else {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Offline in this read. Metrics and guests are not current.",
                            style = design.body.copy(color = design.inkMuted),
                        )
                    }
                }
                if (index < model.nodes.lastIndex) HomeHairline()
            }
        }
    }
}

@Composable
private fun RackNodeMetric(value: String, text: String, fraction: Double?, modifier: Modifier = Modifier) {
    val design = homeDesign()
    Column(modifier) {
        Text(value, style = design.label)
        Text(text, style = design.mono.copy(color = design.ink), maxLines = 1)
        Spacer(Modifier.height(3.dp))
        HomeTrack(fraction, height = 2.dp)
    }
}

@Composable
private fun StoragePanel(storages: List<StorageMount>, onStorage: () -> Unit) {
    val design = homeDesign()
    HomePanelFrame(
        title = "Storage",
        meta = if (storages.size == 1) "1 datastore" else "${storages.size} datastores",
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 12.dp),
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
