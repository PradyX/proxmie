package com.prady.proxmie.presentation.screens.inventory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import com.prady.proxmie.presentation.components.ServiceIconBadge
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
        val wide = maxWidth >= 720.dp
        val padding = if (wide) 24.dp else 16.dp
        Column(
            Modifier
                .fillMaxSize()
                .background(design.field)
                .verticalScroll(rememberScrollState())
                .padding(padding),
            verticalArrangement = Arrangement.spacedBy(design.gap),
        ) {
            BentoHeader(model = model, title = title)
            model.failure?.let { message -> NeedsYouTile(message) }
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(design.gap)) {
                    RightNowPanel(model, Modifier.weight(3f))
                    GuestsPanel(model, onGuestClick, Modifier.weight(2f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(design.gap)) {
                    ServicesPanel(
                        model.services,
                        model.serviceIconBytes,
                        onServices,
                        onOpenService,
                        Modifier.weight(1f),
                    )
                    NodesPanel(model, Modifier.weight(1f))
                }
                HomeLabBriefPanel(
                    state = brief,
                    inventory = inventory,
                    connectionName = connectionName,
                    onTogglePin = onTogglePin,
                    onClearVisit = onClearVisit,
                    onOpenTarget = onOpenBriefTarget,
                    onOpenGuest = onGuestClick,
                )
                StoragePanel(model.storages, onStorage)
                HomeMaintenancePanel(
                    state = maintenance,
                    onPlan = onPlanMaintenance,
                    onRemove = onRemoveMaintenance,
                    onToggleStep = onToggleMaintenanceStep,
                )
            } else {
                RightNowPanel(model)
                GuestsPanel(model, onGuestClick)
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
private fun BentoHeader(model: HomeModel, title: String) {
    val design = homeDesign()
    Column {
        Text(
            title,
            style = design.display,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        HomeStatusLine(model, Modifier.fillMaxWidth())
    }
}

@Composable
private fun NeedsYouTile(message: String) {
    val design = homeDesign()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(design.panelShape)
            .background(design.inkTile)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(design.warning))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "Needs you",
                style = design.title.copy(color = design.onInkTile),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                message,
                style = design.body.copy(color = design.onInkTile.copy(alpha = 0.78f)),
            )
        }
    }
}

@Composable
private fun RightNowPanel(model: HomeModel, modifier: Modifier = Modifier) {
    val design = homeDesign()
    val vitals = model.vitals
    val nodeName = when {
        vitals.nodesTotal == 0 -> "No nodes"
        vitals.nodesTotal == 1 -> "1 node"
        else -> "${vitals.nodesTotal} nodes"
    }
    HomePanelFrame(
        title = "Right now",
        meta = nodeName,
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
    ) {
        BoxWithConstraints {
            val oneRow = maxWidth >= 460.dp
            if (oneRow) {
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    BentoVitals(vitals, Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        BentoMetric("Nodes", "${vitals.nodesOnline}/${vitals.nodesTotal}", "online",
                            if (vitals.nodesTotal == 0) null else vitals.nodesOnline.toDouble() / vitals.nodesTotal,
                            Modifier.weight(1f))
                        BentoMetric("Guests", "${vitals.running}", "running",
                            if (vitals.guestsTotal == 0) null else vitals.running.toDouble() / vitals.guestsTotal,
                            Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        BentoMetric("Load", percent(vitals.cpu), null, vitals.cpu, Modifier.weight(1f))
                        BentoMetric("Memory", usedValue(vitals.memoryUsed),
                            usedUnit(vitals.memoryUsed, vitals.memoryTotal), vitals.memoryFraction,
                            Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "${vitals.running} guests running, ${vitals.stopped} stopped. " +
                "Read ${relative(model.checkedAt, nowInstant())}.",
            style = design.body.copy(color = design.inkMuted),
        )
    }
}

@Composable
private fun BentoVitals(vitals: com.prady.proxmie.presentation.screens.inventory.HomeVitals, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        BentoMetric("Nodes", "${vitals.nodesOnline}/${vitals.nodesTotal}", "online",
            if (vitals.nodesTotal == 0) null else vitals.nodesOnline.toDouble() / vitals.nodesTotal,
            Modifier.weight(1f))
        BentoMetric("Guests", "${vitals.running}", "running",
            if (vitals.guestsTotal == 0) null else vitals.running.toDouble() / vitals.guestsTotal,
            Modifier.weight(1f))
        BentoMetric("Load", percent(vitals.cpu), null, vitals.cpu, Modifier.weight(1f))
        BentoMetric("Memory", usedValue(vitals.memoryUsed),
            usedUnit(vitals.memoryUsed, vitals.memoryTotal), vitals.memoryFraction,
            Modifier.weight(1f))
    }
}

@Composable
private fun BentoMetric(
    label: String,
    value: String,
    unit: String?,
    fraction: Double?,
    modifier: Modifier = Modifier,
) {
    HomeMetric(label, value, unit, fraction, modifier)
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
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "${guest.kind.shortLabel} ${guest.id}",
            style = design.mono,
            maxLines = 1,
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
            Column {
                links.take(5).forEachIndexed { index, link ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onOpen(link) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ServiceIconBadge(
                            bytes = icons[link.id],
                            label = link.label,
                            variant = link.iconVariant,
                            size = 34.dp,
                        )
                        Spacer(Modifier.width(9.dp))
                        Text(
                            link.label,
                            style = design.body,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            link.addressLabel,
                            style = design.mono,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (index < links.take(5).lastIndex) HomeHairline()
                }
            }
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
