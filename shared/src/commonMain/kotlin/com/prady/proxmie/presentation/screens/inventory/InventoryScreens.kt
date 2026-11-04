package com.prady.proxmie.presentation.screens.inventory

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.services.ServiceLink
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.adaptive.LocalWindowWidthClass
import com.prady.proxmie.presentation.adaptive.WindowWidthClass
import com.prady.proxmie.presentation.adaptive.gridMinCellWidth
import com.prady.proxmie.presentation.adaptive.rememberSaveableLazyGridState
import com.prady.proxmie.presentation.adaptive.rememberSaveableLazyListState
import com.prady.proxmie.presentation.screens.services.ServiceLinksViewModel
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Duration.Companion.seconds

/** Rack: the cluster as nodes holding their guests. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RackScreen(
    onSignOut: () -> Unit,
    onNotifications: () -> Unit,
    onStorage: () -> Unit,
    onBackups: () -> Unit,
    onServices: () -> Unit,
    onGuestClick: (LiveGuest) -> Unit,
    viewModel: InventoryViewModel = koinViewModel(),
    serviceLinks: ServiceLinksViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val links by serviceLinks.state.collectAsStateWithLifecycle()
    val connection by live.state.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    MonitorWhileVisible(viewModel)
    LaunchedEffect(connection.saved?.id, connection.saved?.name) {
        serviceLinks.attach(
            connection.saved?.id,
            connection.saved?.name.orEmpty(),
            connection.saved?.primary?.url,
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Your home lab") },
                actions = {
                    TextButton(onClick = onServices) { Text("Services") }
                    TextButton(onClick = onNotifications) { Text("Alerts") }
                    TextButton(onClick = onSignOut) { Text("Disconnect") }
                },
            )
        },
    ) { padding ->
        RackContent(
            state = state,
            onRefresh = viewModel::refreshNow,
            onStorage = onStorage,
            onBackups = onBackups,
            serviceLinks = links.links,
            onManageServices = onServices,
            onOpenService = { link ->
                runCatching { uriHandler.openUri(link.url) }
            },
            onGuestClick = onGuestClick,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun RackContent(
    state: InventoryUiState,
    onRefresh: () -> Unit,
    onGuestClick: (LiveGuest) -> Unit,
    onStorage: () -> Unit = {},
    onBackups: () -> Unit = {},
    serviceLinks: List<ServiceLink> = emptyList(),
    onManageServices: () -> Unit = {},
    onOpenService: (ServiceLink) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val snapshot = state.snapshot
    if (snapshot == null) {
        if (state.loading) {
            Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            EmptyCluster(state, onRefresh, modifier)
        }
        return
    }
    val byNode = snapshot.guests.groupBy { it.node }
    val widthClass = LocalWindowWidthClass.current
    // One column on a phone, as many node cards as fit from Medium up. The span
    // items keep banners and section titles full width at every size.
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = widthClass.gridMinCellWidth),
        state = rememberSaveableLazyGridState(),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { FreshnessBanner(state) }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onStorage) { Text("Storage") }
                OutlinedButton(onClick = onBackups) { Text("Backup schedules") }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { ClusterTotals(snapshot) }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Your services", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onManageServices) { Text("Manage") }
                }
                if (serviceLinks.isEmpty()) {
                    Text(
                        "No services yet. Manage services to add one or discover guest services.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        serviceLinks.forEach { link ->
                            OutlinedButton(onClick = { onOpenService(link) }) {
                                Text(link.label)
                            }
                        }
                    }
                }
            }
        }
        state.failure?.let { failure ->
            item(span = { GridItemSpan(maxLineSpan) }) {
                Notice("Refresh failed", failure.message ?: "The read did not finish.")
            }
        }
        if (snapshot.nodes.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Notice(
                    "No nodes reported",
                    "The cluster returned no nodes. Check the connection before acting on anything.",
                )
            }
        }
        val singleNode = snapshot.nodes.size == 1
        snapshot.nodes.forEach { node ->
            item(
                key = "rack-${node.name}",
                span = {
                    GridItemSpan(if (singleNode) maxLineSpan else 1)
                },
            ) {
                NodeRackCard(
                    node = node,
                    guests = byNode[node.name].orEmpty(),
                    onGuestClick = onGuestClick,
                )
            }
        }
        val orphaned = snapshot.guests.filter { guest ->
            snapshot.nodes.none { it.name == guest.node }
        }
        if (orphaned.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Guests on unknown nodes") }
            items(orphaned, key = { "orphan-${it.key}" }) { guest ->
                GuestRow(guest, onClick = { onGuestClick(guest) })
            }
        }
    }
}

/** Starts the shared read while the screen is on screen, and stops after. */
@Composable
private fun MonitorWhileVisible(viewModel: InventoryViewModel) {
    DisposableEffect(viewModel) {
        viewModel.startMonitoring()
        onDispose { viewModel.stopMonitoring() }
    }
}

@Composable
private fun EmptyCluster(state: InventoryUiState, onRefresh: () -> Unit, modifier: Modifier) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            state.failure?.message ?: "I have not read your cluster yet.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onRefresh) { Text("Read my cluster now") }
    }
}

/**
 * The one place freshness is stated. "Live" is only claimed while the last
 * read is inside the policy window; otherwise the exact age is shown.
 */
@Composable
fun FreshnessBanner(state: InventoryUiState) {
    var now by remember { mutableStateOf(nowInstant()) }
    LaunchedEffect(state.snapshot, state.fresh) {
        while (true) {
            now = nowInstant()
            kotlinx.coroutines.delay(10.seconds)
        }
    }
    val snapshot = state.snapshot
    val text = when {
        snapshot == null -> "Not read yet"
        state.fresh -> "Live · updated ${relative(snapshot.checkedAt, now)}"
        else -> "Last known · ${relative(snapshot.checkedAt, now)}"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(
                    if (state.fresh) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline,
                ),
        )
        Spacer(Modifier.widthIn(min = 8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall)
        if (state.loading) {
            Spacer(Modifier.widthIn(min = 8.dp))
            Text("· reading…", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ClusterTotals(snapshot: LiveInventory) {
    val totals = snapshot.onlineTotals
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Online nodes", style = MaterialTheme.typography.labelMedium)
            Text(
                "${snapshot.guests.count { !it.template && it.status == GuestStatus.running }} running · " +
                    "${snapshot.guests.count { !it.template && it.status == GuestStatus.stopped }} stopped · " +
                    "${snapshot.guests.count { !it.template && it.status == GuestStatus.unknown }} unknown",
                style = MaterialTheme.typography.bodyMedium,
            )
            HorizontalDivider()
            MetricLine("CPU", percent(totals.cpu), totals.cpu)
            MetricLine(
                "Memory",
                if (totals.memory == null || totals.maxMemory == null) {
                    UNAVAILABLE
                } else {
                    "${bytes(totals.memory)} / ${bytes(totals.maxMemory)}"
                },
                totals.memory?.let { used ->
                    totals.maxMemory?.takeIf { it > 0 }?.let { used.toDouble() / it }
                },
            )
        }
    }
}

@Composable
private fun MetricLine(label: String, value: String, fraction: Double?) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(value, style = MaterialTheme.typography.bodySmall)
        }
        if (fraction != null) {
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0.0, 1.0).toFloat() },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun NodeCard(node: LiveNode) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(node.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(node.status.name, style = MaterialTheme.typography.labelMedium)
            }
            if (node.status == NodeStatus.online) {
                MetricLine("CPU", percent(node.metrics.cpu), node.metrics.cpu)
                MetricLine(
                    "Memory",
                    memory(node.metrics),
                    node.metrics.memoryFraction,
                )
                Text(
                    "Uptime ${uptime(node.metrics.uptime)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text(
                    "This node is ${node.status.name}; its readings are not current.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun NodeRackCard(node: LiveNode, guests: List<LiveGuest>, onGuestClick: (LiveGuest) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(node.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    if (node.status == NodeStatus.online) {
                        "${percent(node.metrics.cpu)} CPU"
                    } else {
                        node.status.name
                    },
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            if (guests.isEmpty()) {
                Text(
                    "No guests on this node.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                return@Column
            }
            Spacer(Modifier.height(4.dp))
            guests.forEach { guest ->
                GuestRow(guest, onClick = { onGuestClick(guest) }, inset = true)
            }
        }
    }
}

@Composable
private fun GuestRow(guest: LiveGuest, onClick: () -> Unit, inset: Boolean = false) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = if (inset) 16.dp else 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (guest.kind == GuestKind.vm) "VM" else "LXC",
                style = MaterialTheme.typography.labelSmall,
            )
        }
        Spacer(Modifier.widthIn(min = 12.dp))
        Column(Modifier.weight(1f)) {
            Text(guest.name, style = MaterialTheme.typography.bodyMedium)
            Text(
                "${guest.id} · ${guest.status.name}" +
                    (if (guest.template) " · template" else "") +
                    (guest.lock?.let { " · locked: $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (!guest.template && guest.status == GuestStatus.running) {
            Text(percent(guest.metrics.cpu), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun StorageCard(storage: StorageMount) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "${storage.target.storage} · ${storage.target.node}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(storage.status.name, style = MaterialTheme.typography.labelSmall)
            }
            if (storage.status != StorageStatus.available) {
                Text(
                    "This mount is ${storage.status.name}; its usage is not current.",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                MetricLine(
                    "Used",
                    if (storage.used == null || storage.total == null) {
                        UNAVAILABLE
                    } else {
                        "${bytes(storage.used)} / ${bytes(storage.total)}"
                    },
                    storage.fraction,
                )
            }
            if (storage.content.isNotEmpty()) {
                Text(storage.content.joinToString(", "), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Notice(title: String, message: String) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** "12s ago", "4m ago", "2h ago" — never a fake "just now". */
internal fun relative(from: kotlin.time.Instant, now: kotlin.time.Instant): String {
    val seconds = (now - from).inWholeSeconds
    return when {
        seconds < 0 -> "in the future"
        seconds < 60 -> "${seconds}s ago"
        seconds < 3600 -> "${seconds / 60}m ago"
        seconds < 86400 -> "${seconds / 3600}h ago"
        else -> "${seconds / 86400}d ago"
    }
}
