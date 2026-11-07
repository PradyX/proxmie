package com.prady.proxmie.presentation.screens.nodes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.monitoring.NodeStatusDetail
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestActionRules
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.operations.label
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.screens.inventory.InventoryUiState
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.screens.inventory.UNAVAILABLE
import com.prady.proxmie.presentation.screens.inventory.bytes
import com.prady.proxmie.presentation.screens.inventory.memory
import com.prady.proxmie.presentation.screens.inventory.percent
import com.prady.proxmie.presentation.screens.inventory.uptime
import com.prady.proxmie.presentation.screens.operations.GuestActionConfirmationDialog
import com.prady.proxmie.presentation.screens.operations.GuestActionsUiState
import com.prady.proxmie.presentation.screens.operations.GuestActionsViewModel
import com.prady.proxmie.presentation.screens.operations.GuestOperationReceipt
import com.prady.proxmie.presentation.theme.ProxmieTheme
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
    live: LiveConnectionController = koinInject(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val actions by actionsViewModel.uiState.collectAsStateWithLifecycle()
    val liveState by live.state.collectAsStateWithLifecycle()

    LaunchedEffect(node) { viewModel.load(node) }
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
        actions = {
            TextButton(onClick = { viewModel.load(node, force = true) }) {
                Text("Refresh")
            }
        },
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
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun NodeDetailContent(
    state: NodeDetailUiState,
    inventory: InventoryUiState = InventoryUiState(),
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

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Readings", style = MaterialTheme.typography.titleMedium)
                NodeRow("CPU", percent(detail.cpu))
                if (detail.cpu != null) {
                    LinearProgressIndicator(
                        progress = { detail.cpu.coerceIn(0.0, 1.0).toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                NodeRow("Cores", detail.cpus?.toString() ?: UNAVAILABLE)
                NodeRow(
                    "Load average",
                    if (detail.loadAverage.isEmpty()) {
                        UNAVAILABLE
                    } else {
                        detail.loadAverage.joinToString(" · ") { formatLoad(it) }
                    },
                )
                HorizontalDivider()
                NodeRow(
                    "Memory",
                    if (detail.memoryUsed == null || detail.memoryTotal == null) {
                        UNAVAILABLE
                    } else {
                        "${bytes(detail.memoryUsed)} / ${bytes(detail.memoryTotal)}"
                    },
                )
                detail.memoryFraction?.let { fraction ->
                    LinearProgressIndicator(
                        progress = { fraction.coerceIn(0.0, 1.0).toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                NodeRow(
                    "Swap",
                    if (detail.swapUsed == null || detail.swapTotal == null) {
                        UNAVAILABLE
                    } else {
                        "${bytes(detail.swapUsed)} / ${bytes(detail.swapTotal)}"
                    },
                )
                HorizontalDivider()
                NodeRow(
                    "Root filesystem",
                    if (detail.rootUsed == null || detail.rootTotal == null) {
                        UNAVAILABLE
                    } else {
                        "${bytes(detail.rootUsed)} / ${bytes(detail.rootTotal)}"
                    },
                )
                NodeRow("Uptime", uptime(detail.uptimeSeconds))
            }
        }

        val nodeInventory = NodeDetailInventory.from(detail.node, inventory.snapshot, inventory.fresh)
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

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Software", style = MaterialTheme.typography.titleMedium)
                NodeRow("Kernel", detail.kernelVersion ?: UNAVAILABLE)
                NodeRow("Proxmox VE", detail.pveVersion ?: UNAVAILABLE)
            }
        }

        actions.operation?.let { operation ->
            GuestOperationReceipt(operation, onDismiss = onDismissReceipt)
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Journal", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Reviewed system log observations for this host. The read is bounded; " +
                        "missing journal permission is shown as not monitored, never as zero errors.",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = onJournal) { Text("View journal") }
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
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Storage",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onAllStorage) { Text("All storage") }
            }
            Text(
                "${inventory.mounts.size} " +
                    if (inventory.mounts.size == 1) "mount" else "mounts",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "${inventory.guests.size} visible VMs & LXCs on this node",
                style = MaterialTheme.typography.titleMedium,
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
                TextButton(onClick = onGuests) {
                    Text("View all ${inventory.allVisibleGuests} guests")
                }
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
private fun NodeRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Text(value, style = MaterialTheme.typography.bodySmall)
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
