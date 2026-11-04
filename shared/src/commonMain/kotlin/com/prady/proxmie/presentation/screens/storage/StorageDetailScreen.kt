package com.prady.proxmie.presentation.screens.storage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.monitoring.StorageVolume
import com.prady.proxmie.domain.storage.RestoreKind
import com.prady.proxmie.domain.storage.RestoreRecord
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.domain.storage.backupBytes
import com.prady.proxmie.domain.storage.backupVolumes
import com.prady.proxmie.domain.storage.restoreKindFor
import com.prady.proxmie.domain.storage.timestampLabel
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.screens.inventory.InventoryUiState
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.screens.inventory.UNAVAILABLE
import com.prady.proxmie.presentation.screens.inventory.bytes
import com.prady.proxmie.presentation.screens.inventory.percent
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.viewmodel.koinViewModel

/**
 * One storage mount: identity, capacity and its backup files. Content is read
 * on open; a failed refresh keeps the previous list explicitly marked as last
 * known, and unreadable rows are counted by the parser, not hidden.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageDetailScreen(
    node: String,
    storage: String,
    onBack: () -> Unit,
    onSmart: (String, String) -> Unit,
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    detailViewModel: StorageDetailViewModel = koinViewModel(),
    restoreViewModel: RestoreViewModel = koinViewModel(),
    taskLogViewModel: TaskLogViewModel = koinViewModel(),
) {
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val detail by detailViewModel.state.collectAsStateWithLifecycle()
    val restore by restoreViewModel.state.collectAsStateWithLifecycle()
    val taskLog by taskLogViewModel.state.collectAsStateWithLifecycle()
    var restoreArchive by remember { mutableStateOf<StorageVolume?>(null) }

    LaunchedEffect(node, storage) {
        restoreArchive = null
        detailViewModel.load(node, storage)
    }
    LaunchedEffect(Unit) { restoreViewModel.setVisible(true) }
    LaunchedEffect(restore.refreshRevision) {
        if (restore.refreshRevision > 0) {
            inventoryViewModel.refreshNow()
            detailViewModel.refresh()
        }
    }
    DisposableEffect(inventoryViewModel) {
        inventoryViewModel.startMonitoring()
        onDispose { inventoryViewModel.stopMonitoring() }
    }
    DisposableEffect(restoreViewModel) {
        onDispose { restoreViewModel.setVisible(false) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Storage") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    TextButton(onClick = {
                        inventoryViewModel.refreshNow()
                        detailViewModel.refresh()
                    }) { Text("Refresh") }
                },
            )
        },
    ) { padding ->
        val mount = inventory.snapshot?.storages?.firstOrNull {
            it.target.node == node && it.target.storage == storage
        }
        if (mount == null) {
            if (inventory.loading) {
                Box(
                    Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }
            } else {
                Column(
                    Modifier.fillMaxSize().padding(padding).padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("This storage is not visible.", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "It may have been removed, moved, or hidden by your sign-in's permissions. Return to All storage and refresh.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            return@Scaffold
        }
        val nodeOnline = inventory.snapshot?.nodes?.any {
            it.name == node && it.status.name == "online"
        } == true
        val fresh = inventory.fresh && nodeOnline
        StorageDetailContent(
            mount = mount,
            detail = detail,
            fresh = fresh,
            restore = restore,
            onRefresh = detailViewModel::refresh,
            onSmart = { onSmart(node, storage) },
            onRestore = { restoreArchive = it },
            onCheckRestore = restoreViewModel::check,
            onResolveRestore = restoreViewModel::resolve,
            onOpenTaskLog = { record ->
                record.taskId?.let { taskId ->
                    taskLogViewModel.open(
                        node = record.node,
                        taskId = taskId,
                        title = "Restore ${record.kind.label} ${record.vmid}",
                    )
                }
            },
            modifier = Modifier.padding(padding),
        )
        restoreArchive?.let { archive ->
            RestoreDialog(
                target = mount.target,
                archive = archive,
                inventory = inventory.snapshot,
                fresh = fresh,
                viewModel = restoreViewModel,
                onDismiss = { restoreArchive = null },
            )
        }
        if (taskLog.visible) {
            TaskLogDialog(
                state = taskLog,
                onRefresh = taskLogViewModel::refresh,
                onLoadMore = taskLogViewModel::loadMore,
                onDismiss = taskLogViewModel::close,
            )
        }
    }
}

@Composable
fun StorageDetailContent(
    mount: StorageMount,
    detail: StorageDetailUiState,
    fresh: Boolean,
    restore: RestoreUiState = RestoreUiState(),
    onRefresh: () -> Unit,
    onSmart: () -> Unit,
    onRestore: (StorageVolume) -> Unit = {},
    onCheckRestore: (String) -> Unit = {},
    onResolveRestore: (String) -> Unit = {},
    onOpenTaskLog: (RestoreRecord) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                mount.target.storage,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "Storage on ${mount.target.node} · read-only",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!fresh) {
            Text(
                "This reading is last known, not current. Refresh when the node is reachable.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        mount.target.storage,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (fresh) mount.status.name else "${mount.status.name} · last reported",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Text(
                    "${mount.target.node} · ${mount.backend ?: "Backend unavailable"} · ${sharing(mount)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Content · ${if (mount.content.isEmpty()) UNAVAILABLE else mount.content.sorted().joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = onSmart) { Text("SMART data") }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Capacity", style = MaterialTheme.typography.titleMedium)
                Text(
                    "${if (fresh) "Used" else "Last reported use"} ${bytes(mount.used)} of ${bytes(mount.total)}",
                    style = MaterialTheme.typography.titleLarge,
                )
                mount.fraction?.let { fraction ->
                    LinearProgressIndicator(
                        progress = { fraction.coerceIn(0.0, 1.0).toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    "${bytes(mount.free)} free · ${percent(mount.fraction)} used",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    if (mount.supportsBackups) {
                        "Backup content visible to this sign-in"
                    } else {
                        "Content visible to this sign-in"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider()
                DetailRow("Content", if (mount.content.isEmpty()) UNAVAILABLE else mount.content.size.toString())
                DetailRow("Backend", mount.backend ?: UNAVAILABLE)
                DetailRow("Sharing", sharing(mount))
                DetailRow("Status", if (fresh) mount.status.name else "${mount.status.name} · last reported")
            }
        }

        if (mount.supportsBackups) {
            BackupFilesCard(
                connectionId = mount.target.connectionId,
                detail = detail,
                fresh = fresh,
                restore = restore,
                onRefresh = onRefresh,
                onRestore = onRestore,
                onCheckRestore = onCheckRestore,
                onResolveRestore = onResolveRestore,
                onOpenTaskLog = onOpenTaskLog,
            )
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("This storage is for other content.", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Backup content is not enabled on this mount. Choose a storage with the backup category to browse backup files.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun BackupFilesCard(
    connectionId: String,
    detail: StorageDetailUiState,
    fresh: Boolean,
    restore: RestoreUiState,
    onRefresh: () -> Unit,
    onRestore: (StorageVolume) -> Unit,
    onCheckRestore: (String) -> Unit,
    onResolveRestore: (String) -> Unit,
    onOpenTaskLog: (RestoreRecord) -> Unit,
) {
    val content = detail.content
    val files = content?.backupVolumes().orEmpty()
    val blocking = restore.blocking(connectionId)
    val commonBlocked = when {
        !restore.ready -> restore.failure ?: "The restore journal could not be verified."
        !fresh -> "Refresh this storage before restoring an archive."
        blocking != null -> "Finish or resolve the restore already in progress."
        else -> null
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Backups", style = MaterialTheme.typography.titleMedium)
                Text(
                    "${files.size} file${if (files.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            detail.checkedAt?.let {
                Text(
                    "Read ${it.toString().substringBefore('.').removeSuffix("Z").replace('T', ' ')} UTC",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (detail.loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            detail.failure?.let { message ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            if (detail.showingLastKnown) "Backup data is not current." else "Backups could not be read.",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(message, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onRefresh) { Text("Try again") }
                    }
                }
            }
            restore.failure?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            val orphaned = restore.records.filter {
                it.connectionId == connectionId &&
                    it.blocks &&
                    files.none { file -> file.volumeId == it.volume }
            }
            if (orphaned.isNotEmpty()) {
                Text("Tracked restore", style = MaterialTheme.typography.titleSmall)
                orphaned.forEach { record ->
                    RestoreRecordLine(
                        record = record,
                        onCheck = { onCheckRestore(record.id) },
                        onResolve = { onResolveRestore(record.id) },
                        onOpenLog = { onOpenTaskLog(record) },
                    )
                }
                HorizontalDivider()
            }
            content?.takeIf { it.partial }?.let {
                Text(
                    "Some backup information is incomplete. ${it.skippedRows} row(s) could not be read.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                "Known backup size · ${bytes(content?.backupBytes())}",
                style = MaterialTheme.typography.bodySmall,
            )
            if (content == null && !detail.loading) {
                Text(
                    "Backup content has not been read yet.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else if (files.isEmpty() && !detail.loading) {
                Text(
                    "No backup files are visible in this mount.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            files.forEachIndexed { index, volume ->
                if (index > 0) HorizontalDivider()
                BackupFileRow(
                    volume = volume,
                    record = restore.active(connectionId, volume.node, volume.volumeId),
                    kind = restoreKindFor(volume),
                    blocked = commonBlocked,
                    onRestore = { onRestore(volume) },
                    onCheckRestore = onCheckRestore,
                    onResolveRestore = onResolveRestore,
                    onOpenTaskLog = onOpenTaskLog,
                )
            }
        }
    }
}

@Composable
private fun BackupFileRow(
    volume: StorageVolume,
    record: RestoreRecord?,
    kind: RestoreKind?,
    blocked: String?,
    onRestore: () -> Unit,
    onCheckRestore: (String) -> Unit,
    onResolveRestore: (String) -> Unit,
    onOpenTaskLog: (RestoreRecord) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(volume.displayName, style = MaterialTheme.typography.bodyMedium)
        Text(
            buildString {
                append("Guest ")
                append(volume.guestId ?: UNAVAILABLE)
                append(" · ")
                append(bytes(volume.size))
                append(" · ")
                append(volume.format ?: UNAVAILABLE)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Created ${timestampLabel(volume.createdAt)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (kind == null) {
            Text(
                "This archive’s format cannot be classified as a VM or LXC, so it is not offered for restore.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(enabled = blocked == null, onClick = onRestore) {
                    Text(if (blocked == null) "Restore…" else "Unavailable")
                }
                Text(
                    "as ${kind.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            blocked?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        record?.let {
            RestoreRecordLine(
                record = it,
                onCheck = { onCheckRestore(it.id) },
                onResolve = { onResolveRestore(it.id) },
                onOpenLog = { onOpenTaskLog(it) },
            )
        }
    }
}

@Composable
private fun RestoreRecordLine(
    record: RestoreRecord,
    onCheck: () -> Unit,
    onResolve: () -> Unit,
    onOpenLog: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text(
            record.label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = if (record.warning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            "As ${record.kind.label} ${record.vmid} on ${record.storage}",
            style = MaterialTheme.typography.labelSmall,
        )
        record.message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
        if (record.blocks && record.taskId != null) {
            TextButton(onClick = onCheck) { Text("Check the server now") }
        }
        if (record.taskId != null) {
            TextButton(onClick = onOpenLog) { Text("View task log") }
        }
        if (record.phase == com.prady.proxmie.domain.operations.OperationPhase.uncertain) {
            TextButton(onClick = onResolve) { Text("I checked this in Proxmox") }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

private fun sharing(mount: StorageMount): String = when (mount.shared) {
    true -> "Shared"
    false -> "Node-local"
    null -> "Sharing unknown"
}

@FormFactorPreviews
@Composable
private fun StorageDetailPreview() {
    ProxmieTheme {
        StorageDetailContent(
            mount = StorageMount(
                target = com.prady.proxmie.domain.storage.StorageTarget("server", "pve", "local"),
                status = StorageStatus.available,
            ),
            detail = StorageDetailUiState(node = "pve", storage = "local"),
            fresh = true,
            onRefresh = {},
            onSmart = {},
        )
    }
}
