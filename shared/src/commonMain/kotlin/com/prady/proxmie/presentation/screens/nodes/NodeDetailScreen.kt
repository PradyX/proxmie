package com.prady.proxmie.presentation.screens.nodes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.monitoring.NodeStatusDetail
import com.prady.proxmie.domain.monitoring.RrdTimeframe
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestActionRules
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.operations.label
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.screens.inventory.HomeHairline
import com.prady.proxmie.presentation.screens.inventory.HomeTrack
import com.prady.proxmie.presentation.screens.inventory.InventoryUiState
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.screens.inventory.UNAVAILABLE
import com.prady.proxmie.presentation.screens.inventory.bytes
import com.prady.proxmie.presentation.screens.inventory.memory
import com.prady.proxmie.presentation.screens.inventory.percent
import com.prady.proxmie.presentation.screens.inventory.uptime
import com.prady.proxmie.presentation.screens.monitoring.HistoryAutoRefresh
import com.prady.proxmie.presentation.screens.monitoring.HistoryUiState
import com.prady.proxmie.presentation.screens.monitoring.HistoryViewModel
import com.prady.proxmie.presentation.screens.monitoring.RrdHistoryPanel
import com.prady.proxmie.presentation.screens.operations.GuestActionConfirmationDialog
import com.prady.proxmie.presentation.screens.operations.GuestDetailPanel
import com.prady.proxmie.presentation.screens.operations.GuestActionsUiState
import com.prady.proxmie.presentation.screens.operations.GuestActionsViewModel
import com.prady.proxmie.presentation.screens.operations.GuestOperationReceipt
import com.prady.proxmie.presentation.screens.operations.GuestTextAction
import com.prady.proxmie.presentation.theme.ProxmieTheme
import com.prady.proxmie.presentation.theme.homeDesign
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * A node's status detail: CPU, memory, swap, root filesystem and load, with a
 * partial-read warning whenever the server omitted values. Nothing missing is
 * rendered as zero.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeDetailScreen(
    node: String,
    onBack: () -> Unit,
    onJournal: () -> Unit,
    onGuestClick: (String) -> Unit = {},
    onGuests: () -> Unit = {},
    onStorage: (String) -> Unit = {},
    onAllStorage: () -> Unit = {},
    viewModel: NodeDetailViewModel = koinViewModel(),
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    actionsViewModel: GuestActionsViewModel = koinViewModel(),
    historyViewModel: HistoryViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val actions by actionsViewModel.uiState.collectAsStateWithLifecycle()
    val history by historyViewModel.state.collectAsStateWithLifecycle()
    val liveState by live.state.collectAsStateWithLifecycle()

    LaunchedEffect(node) { viewModel.load(node) }
    LaunchedEffect(node) { historyViewModel.showNode(node) }
    // A chart left open on screen must keep reading the server.
    HistoryAutoRefresh(onRefresh = historyViewModel::refreshQuietly, target = node)
    DisposableEffect(inventoryViewModel) {
        inventoryViewModel.startMonitoring()
        onDispose { inventoryViewModel.stopMonitoring() }
    }
    // Flutter refreshes the inventory when a followed task settles so the
    // roster and its running/stopped counts stop showing the old power state.
    LaunchedEffect(actions.operation?.phase) {
        if (actions.operation?.phase == OperationPhase.succeeded ||
            actions.operation?.phase == OperationPhase.failed
        ) {
            inventoryViewModel.refreshNow()
        }
    }

    PushedPage(
        title = node,
        onBack = onBack,
        showTitle = false,
    ) { padding ->
        NodeDetailContent(
            state = state,
            inventory = inventory,
            onRetry = { viewModel.load(node, force = true) },
            onRefreshInventory = inventoryViewModel::refreshNow,
            onJournal = onJournal,
            onGuestClick = onGuestClick,
            onGuests = onGuests,
            onStorage = onStorage,
            onAllStorage = onAllStorage,
            actions = actions,
            hasPowerFor = { guestId ->
                GuestActionRules.powerGranted(liveState.verification, guestId)
            },
            onAction = { guest, action ->
                actionsViewModel.requestAction(guest, action, inventory.fresh)
            },
            onConfirm = actionsViewModel::confirm,
            onDismissPreparation = actionsViewModel::dismissPreparation,
            onDismissReceipt = actionsViewModel::dismissReceipt,
            history = history,
            onSelectHistoryTimeframe = historyViewModel::selectTimeframe,
            onRetryHistory = historyViewModel::refresh,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun NodeDetailContent(
    state: NodeDetailUiState,
    inventory: InventoryUiState = InventoryUiState(),
    history: HistoryUiState = HistoryUiState(),
    onSelectHistoryTimeframe: (RrdTimeframe) -> Unit = {},
    onRetryHistory: () -> Unit = {},
    onRetry: () -> Unit,
    onRefreshInventory: () -> Unit = {},
    onJournal: () -> Unit = {},
    onGuestClick: (String) -> Unit = {},
    onGuests: () -> Unit = {},
    onStorage: (String) -> Unit = {},
    onAllStorage: () -> Unit = {},
    actions: GuestActionsUiState = GuestActionsUiState(),
    hasPowerFor: (Long) -> Boolean = { false },
    onAction: (LiveGuest, GuestAction) -> Unit = { _, _ -> },
    onConfirm: () -> Unit = {},
    onDismissPreparation: () -> Unit = {},
    onDismissReceipt: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val detail = state.detail
    if (detail == null) {
        if (state.loading) {
            Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            Column(
                modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    state.failure ?: "This node has not been read yet.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onRetry) { Text("Read the node now") }
            }
        }
        return
    }

    val nodeInventory = NodeDetailInventory.from(detail.node, inventory.snapshot, inventory.fresh)
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NodeIdentityPanel(
            nodeName = detail.node,
            status = nodeInventory?.node?.status ?: NodeStatus.unknown,
            guestCount = nodeInventory?.guests?.size ?: 0,
            running = nodeInventory?.running ?: 0,
            stopped = nodeInventory?.stopped ?: 0,
            visible = nodeInventory?.allVisibleGuests ?: 0,
            onGuests = onGuests,
        )
        if (state.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        state.failure?.let { message ->
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("Not current", style = MaterialTheme.typography.titleSmall)
                    Text(message, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onRetry) { Text("Try again") }
                }
            }
        }
        actions.failure?.let { message ->
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("This action did not complete", style = MaterialTheme.typography.titleSmall)
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (detail.partial) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "Some values were not readable and are left out, not shown as zero.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        NodeVitalBand(
            cpu = detail.cpu,
            cpus = detail.cpus,
            memoryUsed = detail.memoryUsed,
            memoryTotal = detail.memoryTotal,
            memoryFraction = detail.memoryFraction,
            diskUsed = detail.rootUsed,
            diskTotal = detail.rootTotal,
            uptimeSeconds = detail.uptimeSeconds,
        )

        RrdHistoryPanel(
            state = history,
            onSelectTimeframe = onSelectHistoryTimeframe,
            onRetry = onRetryHistory,
            modifier = Modifier.fillMaxWidth(),
        )

        when {
            nodeInventory == null -> NodeInventoryUnavailableCard(
                inventory = inventory,
                onRefresh = onRefreshInventory,
            )

            !nodeInventory.nodeVisible -> NodeNotVisibleCard()

            else -> {
                NodeInventoryNotice(nodeInventory, inventory)
                NodeStorageCard(
                    inventory = nodeInventory,
                    onStorage = onStorage,
                    onAllStorage = onAllStorage,
                )
                NodeGuestsCard(
                    inventory = nodeInventory,
                    actions = actions,
                    hasPowerFor = hasPowerFor,
                    onGuests = onGuests,
                    onGuestClick = onGuestClick,
                    onAction = onAction,
                )
            }
        }

        GuestDetailPanel(title = "Software", modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NodeRow("Kernel", detail.kernelVersion ?: UNAVAILABLE)
                NodeRow("Proxmox VE", detail.pveVersion ?: UNAVAILABLE)
            }
        }

        actions.operation?.let { operation ->
            GuestOperationReceipt(operation, onDismiss = onDismissReceipt)
        }

        GuestDetailPanel(title = "Journal", modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Reviewed system log observations for this host. The read is bounded; " +
                        "missing journal permission is shown as not monitored, never as zero errors.",
                    style = homeDesign().body.copy(color = homeDesign().inkMuted),
                )
                GuestTextAction("View journal", onJournal)
            }
        }
    }

    actions.prepared?.let { prepared ->
        GuestActionConfirmationDialog(
            prepared = prepared,
            onConfirm = onConfirm,
            onDismiss = onDismissPreparation,
        )
    }
}

@Composable
private fun NodeInventoryUnavailableCard(
    inventory: InventoryUiState,
    onRefresh: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Storage and guests", style = MaterialTheme.typography.titleMedium)
            Text(
                if (inventory.loading) {
                    "Reading the cluster inventory…"
                } else {
                    "The cluster inventory is not available, so this node's mounts and " +
                        "guests are unknown."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            inventory.failure?.message?.let { message ->
                Text(message, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onRefresh) { Text("Read my cluster now") }
        }
    }
}

@Composable
private fun NodeNotVisibleCard() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Node not visible.", style = MaterialTheme.typography.titleSmall)
            Text(
                "This node is absent from the selected server’s current inventory. It may " +
                    "be removed or outside this sign-in’s access.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun NodeInventoryNotice(
    inventory: NodeDetailInventory,
    state: InventoryUiState,
) {
    val snapshot = state.snapshot ?: return
    val offline = inventory.node?.status != NodeStatus.online
    val message = when {
        state.failure != null && !state.fresh ->
            "The cluster inventory refresh failed, so storage and guests are last " +
                "known, not live."

        offline -> "This node is ${inventory.node?.status?.name ?: "unknown"}; its " +
            "storage and guests are last known, not live."

        !state.fresh -> "Last known cluster inventory. Storage and guest counts are not live."
        snapshot.partial ->
            "Some cluster rows were not readable; only the visible rows are listed."

        else -> null
    } ?: return
    Card(Modifier.fillMaxWidth()) {
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Composable
private fun NodeStorageCard(
    inventory: NodeDetailInventory,
    onStorage: (String) -> Unit,
    onAllStorage: () -> Unit,
) {
    val design = homeDesign()
    GuestDetailPanel(title = "Storage", modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${inventory.mounts.size} " +
                        if (inventory.mounts.size == 1) "mount" else "mounts",
                    style = design.body.copy(fontSize = 10.5.sp, color = design.inkMuted),
                    modifier = Modifier.weight(1f),
                )
                GuestTextAction("All storage", onAllStorage)
            }
            if (inventory.mounts.isEmpty()) {
                Text(
                    "No storage mounts are visible for this node.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            inventory.mounts.forEachIndexed { index, mount ->
                if (index > 0) HorizontalDivider()
                NodeStorageRow(mount, onClick = { onStorage(mount.target.storage) })
            }
        }
    }
}

@Composable
private fun NodeStorageRow(mount: StorageMount, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = mount.target.valid, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(mount.target.storage, style = MaterialTheme.typography.titleSmall)
            Text(
                if (mount.content.isEmpty()) {
                    "Content unavailable"
                } else {
                    mount.content.sorted().joinToString(", ")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(Modifier.width(116.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                percent(mount.fraction),
                style = MaterialTheme.typography.bodySmall,
            )
            mount.fraction?.let { fraction ->
                LinearProgressIndicator(
                    progress = { fraction.coerceIn(0.0, 1.0).toFloat() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(
                "${bytes(mount.used)} / ${bytes(mount.total)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text("›", style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun NodeGuestsCard(
    inventory: NodeDetailInventory,
    actions: GuestActionsUiState,
    hasPowerFor: (Long) -> Boolean,
    onGuests: () -> Unit,
    onGuestClick: (String) -> Unit,
    onAction: (LiveGuest, GuestAction) -> Unit,
) {
    val design = homeDesign()
    GuestDetailPanel(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "${inventory.guests.size} visible VMs & LXCs on this node",
                style = design.title,
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${inventory.running} running · ${inventory.stopped} stopped",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                GuestTextAction(
                    "View all ${inventory.allVisibleGuests} guests",
                    onGuests,
                )
            }
            if (inventory.guests.isEmpty()) {
                Text(
                    "No VMs or LXCs are visible to this sign-in on this host.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            inventory.guests.forEachIndexed { index, guest ->
                if (index > 0) HorizontalDivider()
                NodeGuestRow(
                    guest = guest,
                    fresh = inventory.actionsFresh,
                    hasPower = hasPowerFor(guest.id),
                    actions = actions,
                    onClick = { onGuestClick(guest.key) },
                    onAction = { onAction(guest, it) },
                )
            }
        }
    }
}

@Composable
private fun NodeGuestRow(
    guest: LiveGuest,
    fresh: Boolean,
    hasPower: Boolean,
    actions: GuestActionsUiState,
    onClick: () -> Unit,
    onAction: (GuestAction) -> Unit,
) {
    val active = !guest.template && guest.status == GuestStatus.running
    val warning = !guest.template && guest.status == GuestStatus.unknown
    val status = if (guest.template) "template" else guest.status.name
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(guest.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${guest.kind.shortLabel} ${guest.id} · ${guest.node}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    status,
                    style = MaterialTheme.typography.labelSmall,
                    color = when {
                        warning -> MaterialTheme.colorScheme.error
                        active -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Text("›", style = MaterialTheme.typography.bodyLarge)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NodeGuestStat(
                    label = "CPU",
                    value = if (active) percent(guest.metrics.cpu) else "—",
                    modifier = Modifier.weight(1f),
                )
                NodeGuestStat(
                    label = "Memory",
                    value = if (active) memory(guest.metrics) else "Inactive",
                    fraction = if (active) guest.metrics.memoryFraction else null,
                    modifier = Modifier.weight(1f),
                )
                NodeGuestStat(
                    label = "Root disk",
                    value = bytes(guest.metrics.maxDisk),
                    modifier = Modifier.weight(1f),
                )
            }
            if (!fresh) {
                Text(
                    "Last known values; this guest is not reporting live.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        NodeGuestQuickActions(
            guest = guest,
            fresh = fresh,
            hasPower = hasPower,
            actions = actions,
            onAction = onAction,
        )
    }
}

/** The compact Start / graceful shutdown / restart row from Flutter's node page. */
@Composable
private fun NodeGuestQuickActions(
    guest: LiveGuest,
    fresh: Boolean,
    hasPower: Boolean,
    actions: GuestActionsUiState,
    onAction: (GuestAction) -> Unit,
) {
    val blocker = GuestActionRules.blocker(
        guest = guest,
        fresh = fresh,
        hasPower = hasPower,
        busy = actions.busy,
        blocked = actions.blocks,
    )
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GuestAction.entries.forEach { action ->
            val availability = GuestActionRules.availability(
                guest = guest,
                action = action,
                fresh = fresh,
                hasPower = hasPower,
                busy = actions.busy,
                blocked = actions.blocks,
            )
            val spinner = actions.inFlightFor(GuestTarget.fromGuest(guest).key) &&
                (actions.pendingAction == action || actions.operation?.action == action)
            OutlinedButton(
                onClick = { onAction(action) },
                enabled = availability.enabled,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                modifier = Modifier.semantics { contentDescription = availability.hint },
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (spinner) {
                        CircularProgressIndicator(
                            modifier = Modifier.width(16.dp).height(16.dp),
                            strokeWidth = 2.dp,
                        )
                    }
                    Text(action.label, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
    blocker?.let {
        Text(
            it,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NodeGuestStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    fraction: Double? = null,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodySmall)
        fraction?.let {
            LinearProgressIndicator(
                progress = { it.coerceIn(0.0, 1.0).toFloat() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun NodeIdentityPanel(
    nodeName: String,
    status: NodeStatus,
    guestCount: Int,
    running: Int,
    stopped: Int,
    visible: Int,
    onGuests: () -> Unit,
) {
    GuestDetailPanel(modifier = Modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 620.dp) {
                Column {
                    NodeIdentityMain(
                        nodeName = nodeName,
                        status = status,
                        guestCount = guestCount,
                        running = running,
                        stopped = stopped,
                    )
                    Spacer(Modifier.height(14.dp))
                    NodeIdentityAction(
                        label = "View all $visible",
                        onGuests = onGuests,
                    )
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        NodeIdentityMain(
                            nodeName = nodeName,
                            status = status,
                            guestCount = guestCount,
                            running = running,
                            stopped = stopped,
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    NodeIdentityAction(
                        label = "View all $visible guests",
                        onGuests = onGuests,
                    )
                }
            }
        }
    }
}

@Composable
private fun NodeIdentityMain(
    nodeName: String,
    status: NodeStatus,
    guestCount: Int,
    running: Int,
    stopped: Int,
) {
    val design = homeDesign()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(if (design.isRack) 48.dp else 56.dp)
                .clip(design.tileShape)
                .background(design.tileMuted),
            contentAlignment = Alignment.Center,
        ) {
            NodeGlyph(
                tint = design.signal,
                glyphSize = if (design.isRack) 24.dp else 28.dp,
            )
        }
        Spacer(Modifier.width(if (design.isRack) 14.dp else 16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth < 280.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            nodeName,
                            style = design.display.copy(
                                fontSize = if (design.isRack) 30.sp else 40.sp,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        NodeStatusPill(status)
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            nodeName,
                            style = design.display.copy(
                                fontSize = if (design.isRack) 30.sp else 40.sp,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(12.dp))
                        NodeStatusPill(status)
                    }
                }
            }
            Text(
                "$guestCount ${if (guestCount == 1) "VM/LXC" else "VMs & LXCs"} · " +
                    "$running running · $stopped stopped",
                style = design.body.copy(color = design.inkMuted),
            )
        }
    }
}

@Composable
private fun NodeIdentityAction(
    label: String,
    onGuests: () -> Unit,
) {
    val design = homeDesign()
    Button(
        onClick = onGuests,
        shape = design.controlShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = design.signal,
            contentColor = Color.White,
        ),
        contentPadding = PaddingValues(horizontal = 18.dp),
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GridGlyph(color = Color.White)
            Text(
                label,
                style = design.body.copy(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                ),
            )
        }
    }
}

@Composable
private fun NodeVitalBand(
    cpu: Double?,
    cpus: Long?,
    memoryUsed: Long?,
    memoryTotal: Long?,
    memoryFraction: Double?,
    diskUsed: Long?,
    diskTotal: Long?,
    uptimeSeconds: Long?,
) {
    val design = homeDesign()
    val cells = listOf(
        NodeVitalSpec(
            label = "CPU load",
            value = percent(cpu),
            detail = cpus?.let { "$it logical CPUs" } ?: "CPU count unavailable",
            fraction = cpu,
        ),
        NodeVitalSpec(
            label = "Memory",
            value = if (memoryUsed != null && memoryTotal != null) {
                "${bytes(memoryUsed)} / ${bytes(memoryTotal)}"
            } else {
                UNAVAILABLE
            },
            detail = "Server-reported use / capacity",
            fraction = memoryFraction,
        ),
        NodeVitalSpec(
            label = "Root filesystem",
            value = if (diskUsed != null && diskTotal != null) {
                "${bytes(diskUsed)} / ${bytes(diskTotal)}"
            } else {
                UNAVAILABLE
            },
            detail = if (diskUsed != null) {
                "${bytes(diskUsed)} used · root volume"
            } else {
                "Used space unavailable"
            },
            fraction = if (diskUsed != null && diskTotal != null && diskTotal != 0L) {
                diskUsed.toDouble() / diskTotal
            } else {
                null
            },
        ),
        NodeVitalSpec(
            label = "Uptime",
            value = uptime(uptimeSeconds),
            detail = "Server-reported duration",
        ),
    )
    GuestDetailPanel(
        title = if (design.isRack) null else "Node vitals",
        meta = if (design.isRack) null else "Live · server-reported",
        modifier = Modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = when {
                maxWidth >= 640.dp -> 4
                maxWidth >= 320.dp -> 2
                else -> 1
            }
            Column {
                cells.chunked(columns).forEachIndexed { rowIndex, row ->
                    if (rowIndex > 0) {
                        HomeHairline(Modifier.padding(vertical = 10.dp))
                    }
                    Row(Modifier.fillMaxWidth()) {
                        row.forEachIndexed { index, cell ->
                            if (index > 0) Spacer(Modifier.width(14.dp))
                            Box(Modifier.weight(1f)) {
                                NodeVitalCell(cell, columns)
                            }
                        }
                        repeat(columns - row.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

private data class NodeVitalSpec(
    val label: String,
    val value: String,
    val detail: String,
    val fraction: Double? = null,
)

@Composable
private fun NodeVitalCell(cell: NodeVitalSpec, columns: Int) {
    val design = homeDesign()
    val valueSize = when (columns) {
        4 -> 16.sp
        2 -> 24.sp
        else -> 28.sp
    }
    Column(Modifier.fillMaxWidth()) {
        Text(
            cell.label.uppercase(),
            style = design.label.copy(fontSize = 9.sp),
            maxLines = 1,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            cell.value,
            style = design.numeral.copy(fontSize = valueSize),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        if (cell.fraction != null) {
            HomeTrack(cell.fraction, height = 3.dp)
        } else {
            HomeHairline()
        }
        Spacer(Modifier.height(8.dp))
        Text(
            cell.detail,
            style = design.unit.copy(fontSize = 10.5.sp, color = design.inkMuted),
        )
    }
}

@Composable
private fun GridGlyph(color: Color) {
    Column(
        modifier = Modifier.size(13.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        repeat(3) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                repeat(3) {
                    Box(Modifier.size(3.dp).background(color))
                }
            }
        }
    }
}

@Composable
private fun NodeRow(label: String, value: String) {
    val design = homeDesign()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = design.body.copy(color = design.inkMuted))
        Text(value, style = design.mono.copy(color = design.ink))
    }
}

/** Two decimals without a platform formatter, matching Proxmox's load display. */
private fun formatLoad(value: Double): String {
    val scaled = (value * 100).toLong()
    val whole = scaled / 100
    val hundredths = (scaled % 100).toString().padStart(2, '0')
    return "$whole.$hundredths"
}

@FormFactorPreviews
@Composable
private fun NodeDetailPreview() {
    ProxmieTheme {
        NodeDetailContent(
            state = NodeDetailUiState(node = "pve", detail = NodeStatusDetail(node = "pve")),
            onRetry = {},
        )
    }
}
