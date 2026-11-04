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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.monitoring.StorageVolume
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.domain.storage.backupBytes
import com.prady.proxmie.domain.storage.backupVolumes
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
) {
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val detail by detailViewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(node, storage) { detailViewModel.load(node, storage) }
    DisposableEffect(inventoryViewModel) {
        inventoryViewModel.startMonitoring()
        onDispose { inventoryViewModel.stopMonitoring() }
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
        StorageDetailContent(
            mount = mount,
            detail = detail,
            fresh = inventory.fresh && nodeOnline,
            onRefresh = detailViewModel::refresh,
            onSmart = { onSmart(node, storage) },
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun StorageDetailContent(
    mount: StorageMount,
    detail: StorageDetailUiState,
    fresh: Boolean,
    onRefresh: () -> Unit,
    onSmart: () -> Unit,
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
            BackupFilesCard(detail = detail, onRefresh = onRefresh)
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
private fun BackupFilesCard(detail: StorageDetailUiState, onRefresh: () -> Unit) {
    val content = detail.content
    val files = content?.backupVolumes().orEmpty()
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
                BackupFileRow(volume)
            }
        }
    }
}

@Composable
private fun BackupFileRow(volume: StorageVolume) {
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
