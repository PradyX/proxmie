package com.prady.proxmie.presentation.screens.inventory

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.services.ServiceLink
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.presentation.theme.PanelShape
import kotlin.math.roundToInt

/**
 * The post-login Home composition. At desktop width it follows the companion
 * Rack layout: a fixed guest elevation on the left, then a scrollable column of
 * cluster vitals, services, node health and storage. Narrow windows use the
 * same modules in one scrollable column.
 */
@Composable
fun RackHomeDashboard(
    state: InventoryUiState,
    serviceLinks: List<ServiceLink>,
    onGuestClick: (LiveGuest) -> Unit,
    onStorage: () -> Unit,
    onBackups: () -> Unit,
    onServices: () -> Unit,
    onOpenService: (ServiceLink) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot = state.snapshot ?: return
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        if (wide) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                HomeToolbar(
                    state = state,
                    onStorage = onStorage,
                    onBackups = onBackups,
                    compact = false,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    GuestElevation(
                        guests = snapshot.guests,
                        onGuestClick = onGuestClick,
                        maxRows = 14,
                        modifier = Modifier.width(292.dp),
                    )
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        VitalsPanel(snapshot)
                        ServicesPanel(
                            links = serviceLinks,
                            onManage = onServices,
                            onOpen = onOpenService,
                        )
                        state.failure?.let { failure ->
                            HomeNotice(
                                title = "Refresh failed",
                                message = failure.message ?: "The read did not finish.",
                            )
                        }
                        NodesPanel(snapshot)
                        StoragePanel(snapshot.storages, onStorage)
                    }
                }
            }
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HomeToolbar(
                    state = state,
                    onStorage = onStorage,
                    onBackups = onBackups,
                    compact = true,
                )
                GuestElevation(
                    guests = snapshot.guests,
                    onGuestClick = onGuestClick,
                    maxRows = 6,
                )
                VitalsPanel(snapshot)
                ServicesPanel(
                    links = serviceLinks,
                    onManage = onServices,
                    onOpen = onOpenService,
                )
                state.failure?.let { failure ->
                    HomeNotice(
                        title = "Refresh failed",
                        message = failure.message ?: "The read did not finish.",
                    )
                }
                NodesPanel(snapshot)
                StoragePanel(snapshot.storages, onStorage)
            }
        }
    }
}

@Composable
private fun HomeToolbar(
    state: InventoryUiState,
    onStorage: () -> Unit,
    onBackups: () -> Unit,
    compact: Boolean,
) {
    val actions: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onStorage,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                modifier = Modifier.height(36.dp),
            ) { Text("Storage") }
            OutlinedButton(
                onClick = onBackups,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                modifier = Modifier.height(36.dp),
            ) { Text("Backup schedules") }
        }
    }
    if (compact) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FreshnessBanner(state)
            actions()
        }
    } else {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FreshnessBanner(state)
            Spacer(Modifier.weight(1f))
            actions()
        }
    }
}

@Composable
private fun GuestElevation(
    guests: List<LiveGuest>,
    onGuestClick: (LiveGuest) -> Unit,
    maxRows: Int,
    modifier: Modifier = Modifier,
) {
    val active = guests.filter { !it.template }.sortedBy { it.id }
    val shown = active.take(maxRows)
    HomePanel(
        title = "Guests",
        action = {
            Text(
                "${active.size} units",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        modifier = modifier,
    ) {
        if (active.isEmpty()) {
            Text(
                "No guests in this read.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(Modifier.fillMaxWidth()) {
                shown.forEachIndexed { index, guest ->
                    GuestElevationRow(guest, onClick = { onGuestClick(guest) })
                    if (index < shown.lastIndex) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            thickness = 0.5.dp,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${active.count { it.status == GuestStatus.running }} running · " +
                        "${active.count { it.status == GuestStatus.stopped }} stopped",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (active.size > shown.size) {
                    Text(
                        "+${active.size - shown.size} more",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun GuestElevationRow(guest: LiveGuest, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(statusColor(guest.status)),
        )
        Spacer(Modifier.width(9.dp))
        Text(
            guest.name,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "${guest.kind.shortLabel} ${guest.id}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            when (guest.status) {
                GuestStatus.running -> "✓"
                GuestStatus.stopped -> "✕"
                GuestStatus.unknown -> "–"
            },
            style = MaterialTheme.typography.labelSmall,
            color = statusColor(guest.status),
        )
    }
}

@Composable
private fun statusColor(status: GuestStatus) = when (status) {
    GuestStatus.running -> MaterialTheme.colorScheme.primary
    GuestStatus.stopped -> MaterialTheme.colorScheme.error
    GuestStatus.unknown -> MaterialTheme.colorScheme.tertiary
}

@Composable
private fun VitalsPanel(snapshot: LiveInventory) {
    val online = snapshot.nodes.count { it.status == NodeStatus.online }
    val totals = snapshot.onlineTotals
    val cpu = totals.cpu
    val cpuValue = cpu?.let { "${(it * 100).roundToInt()}%" } ?: "—"
    val usedMemory = bytes(totals.memory)
    val limitMemory = bytes(totals.maxMemory)
    val memoryValue = if (usedMemory == UNAVAILABLE) "—" else usedMemory.substringBefore(' ')
    val memoryUnit = if (limitMemory == UNAVAILABLE) null else "of $limitMemory"
    val guests = snapshot.guests.count { !it.template }

    HomePanel(padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        BoxWithConstraints {
            val stacked = maxWidth < 560.dp
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    MetricCell(
                        label = "Nodes",
                        value = "$online / ${snapshot.nodes.size}",
                        suffix = "online",
                        fraction = if (snapshot.nodes.isEmpty()) null else online.toDouble() / snapshot.nodes.size,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    MetricCell(
                        label = "Guests",
                        value = "${snapshot.running}",
                        suffix = "running",
                        fraction = if (guests == 0) null else snapshot.running.toDouble() / guests,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    MetricCell(
                        label = "Load",
                        value = cpuValue,
                        suffix = null,
                        fraction = cpu,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    MetricCell(
                        label = "Memory",
                        value = memoryValue,
                        suffix = memoryUnit,
                        fraction = totals.memoryFraction,
                    )
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    MetricCell(
                        label = "Nodes",
                        value = "$online / ${snapshot.nodes.size}",
                        suffix = "online",
                        fraction = if (snapshot.nodes.isEmpty()) null else online.toDouble() / snapshot.nodes.size,
                        modifier = Modifier.weight(1f),
                    )
                    MetricDivider()
                    MetricCell(
                        label = "Guests",
                        value = "${snapshot.running}",
                        suffix = "running",
                        fraction = if (guests == 0) null else snapshot.running.toDouble() / guests,
                        modifier = Modifier.weight(1f),
                    )
                    MetricDivider()
                    MetricCell(
                        label = "Load",
                        value = cpuValue,
                        suffix = null,
                        fraction = cpu,
                        modifier = Modifier.weight(1f),
                    )
                    MetricDivider()
                    MetricCell(
                        label = "Memory",
                        value = memoryValue,
                        suffix = memoryUnit,
                        fraction = totals.memoryFraction,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricDivider() {
    Box(
        Modifier
            .width(1.dp)
            .height(62.dp)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

@Composable
private fun MetricCell(
    label: String,
    value: String,
    suffix: String?,
    fraction: Double?,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(5.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            if (suffix != null) {
                Spacer(Modifier.width(5.dp))
                Text(
                    suffix,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
        }
        Spacer(Modifier.height(9.dp))
        LinearProgressIndicator(
            progress = { (fraction ?: 0.0).coerceIn(0.0, 1.0).toFloat() },
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp)),
        )
    }
}

@Composable
private fun ServicesPanel(
    links: List<ServiceLink>,
    onManage: () -> Unit,
    onOpen: (ServiceLink) -> Unit,
) {
    HomePanel(
        title = "Your services",
        action = {
            TextButton(
                onClick = onManage,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(28.dp),
            ) { Text("Manage") }
        },
    ) {
        if (links.isEmpty()) {
            Text(
                "No services yet. Add the addresses you open every day.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            BoxWithConstraints {
                val columns = if (maxWidth >= 520.dp) 2 else 1
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    links.chunked(columns).forEach { rowLinks ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowLinks.forEach { link ->
                                ServiceTile(
                                    link = link,
                                    onClick = { onOpen(link) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (rowLinks.size < columns) {
                                Spacer(Modifier.weight((columns - rowLinks.size).toFloat()))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServiceTile(link: ServiceLink, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    link.label.trim().take(1).uppercase().ifEmpty { "?" },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                link.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                link.addressLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun NodesPanel(snapshot: LiveInventory) {
    if (snapshot.nodes.isEmpty()) {
        HomeNotice(
            title = "No nodes reported",
            message = "The cluster returned no nodes. Check the connection before acting on anything.",
        )
        return
    }
    val byNode = snapshot.guests.groupBy { it.node }
    val columns = if (snapshot.nodes.size == 1) 1 else 2
    HomePanel(
        title = "Nodes",
        action = {
            Text(
                "${snapshot.nodes.count { it.status == NodeStatus.online }} online",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            snapshot.nodes.chunked(columns).forEach { rowNodes ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val spansRow = rowNodes.size == 1 && snapshot.nodes.size > 1
                    rowNodes.forEach { node ->
                        NodeHealthCard(
                            node = node,
                            guests = byNode[node.name].orEmpty(),
                            modifier = Modifier.weight(if (spansRow) columns.toFloat() else 1f),
                        )
                    }
                    if (!spansRow && rowNodes.size < columns) {
                        Spacer(Modifier.weight((columns - rowNodes.size).toFloat()))
                    }
                }
            }
        }
    }
}

@Composable
private fun NodeHealthCard(
    node: LiveNode,
    guests: List<LiveGuest>,
    modifier: Modifier = Modifier,
) {
    val metrics = node.metrics
    val diskFraction = metrics.disk?.let { used ->
        metrics.maxDisk?.takeIf { it > 0 }?.let { total -> used.toDouble() / total }
    }
    Card(
        modifier = modifier.heightIn(
            min = if (node.status == NodeStatus.online) 108.dp else 78.dp,
        ),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    node.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    node.status.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = when (node.status) {
                        NodeStatus.online -> MaterialTheme.colorScheme.primary
                        NodeStatus.offline -> MaterialTheme.colorScheme.error
                        NodeStatus.unknown -> MaterialTheme.colorScheme.outline
                    },
                )
            }
            if (node.status == NodeStatus.online) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    NodeMetric(
                        label = "CPU",
                        value = percent(metrics.cpu),
                        detail = metrics.cpus?.let { "$it vCPU" } ?: "CPU",
                        fraction = metrics.cpu,
                        modifier = Modifier.weight(1f),
                    )
                    NodeMetric(
                        label = "Memory",
                        value = percent(metrics.memoryFraction),
                        detail = nodePair(metrics.memory, metrics.maxMemory),
                        fraction = metrics.memoryFraction,
                        modifier = Modifier.weight(1f),
                    )
                    NodeMetric(
                        label = "Disk",
                        value = percent(diskFraction),
                        detail = nodePair(metrics.disk, metrics.maxDisk),
                        fraction = diskFraction,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    "${guests.count { !it.template }} guests · uptime ${uptime(metrics.uptime)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    if (node.status == NodeStatus.offline) {
                        "Offline in this read. Metrics and guests are not current."
                    } else {
                        "This node did not report current metrics."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun NodeMetric(
    label: String,
    value: String,
    detail: String,
    fraction: Double?,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
        Text(
            detail,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0.0, 1.0).toFloat() },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 3.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp)),
            )
        }
    }
}

private fun nodePair(used: Long?, total: Long?): String {
    if (used == null || total == null) return UNAVAILABLE
    val usedParts = bytes(used).split(' ')
    val totalParts = bytes(total).split(' ')
    return if (usedParts.size == 2 && totalParts.size == 2 && usedParts[1] == totalParts[1]) {
        "${usedParts[0].removeSuffix(".0")} / " +
            "${totalParts[0].removeSuffix(".0")} ${usedParts[1]}"
    } else {
        "${bytes(used)} / ${bytes(total)}"
    }
}

@Composable
private fun StoragePanel(storages: List<StorageMount>, onStorage: () -> Unit) {
    if (storages.isEmpty()) return
    HomePanel(
        title = "Storage",
        action = {
            TextButton(
                onClick = onStorage,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(28.dp),
            ) { Text("All storage") }
        },
    ) {
        BoxWithConstraints {
            val columns = if (maxWidth >= 520.dp) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                storages.take(4).chunked(columns).forEach { rowStorages ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowStorages.forEach { storage ->
                            StorageTile(storage, Modifier.weight(1f))
                        }
                        if (rowStorages.size < columns) {
                            Spacer(Modifier.weight((columns - rowStorages.size).toFloat()))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageTile(storage: StorageMount, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    storage.target.storage,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (storage.status == StorageStatus.available) {
                        percent(storage.fraction)
                    } else {
                        storage.status.name
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (storage.status == StorageStatus.available) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
            Text(
                "${storage.target.node} · ${storage.content.joinToString(" · ")} · " +
                    if (storage.status == StorageStatus.available) {
                        "${bytes(storage.used)} / ${bytes(storage.total)}"
                    } else {
                        "usage is not current"
                    },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            storage.fraction?.takeIf { storage.status == StorageStatus.available }?.let { fraction ->
                LinearProgressIndicator(
                    progress = { fraction.coerceIn(0.0, 1.0).toFloat() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 1.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                )
            }
        }
    }
}

@Composable
private fun HomeNotice(title: String, message: String) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(message, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun HomePanel(
    title: String? = null,
    action: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier,
        shape = PanelShape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(padding)) {
            if (title != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    action?.invoke()
                }
                Spacer(Modifier.height(4.dp))
            }
            content()
        }
    }
}
