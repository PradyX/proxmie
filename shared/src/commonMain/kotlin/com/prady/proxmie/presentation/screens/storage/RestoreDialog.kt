package com.prady.proxmie.presentation.screens.storage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.monitoring.StorageVolume
import com.prady.proxmie.domain.storage.PreparedRestore
import com.prady.proxmie.domain.storage.RestoreKind
import com.prady.proxmie.domain.storage.RestoreRules
import com.prady.proxmie.domain.storage.StorageTarget
import com.prady.proxmie.presentation.screens.inventory.bytes
import kotlinx.coroutines.launch

/**
 * One archive, one target, one reviewed request. The dialog asks for what
 * Proxmox needs, then shows exactly what will be sent before anything leaves
 * the device. A submitted attempt stays visible as a durable record.
 */
@Composable
fun RestoreDialog(
    target: StorageTarget,
    archive: StorageVolume,
    inventory: LiveInventory?,
    fresh: Boolean,
    viewModel: RestoreViewModel,
    onDismiss: () -> Unit,
) {
    val kind = remember(archive.volumeId) {
        com.prady.proxmie.domain.storage.restoreKindFor(archive)
    } ?: return
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val mounts = remember(kind, target.node, inventory) {
        RestoreRules.targets(kind, target.node, inventory?.storages.orEmpty())
    }
    var vmidText by remember(archive.volumeId) {
        mutableStateOf(archive.guestId?.toString().orEmpty())
    }
    var storage by remember(archive.volumeId) { mutableStateOf<String?>(null) }
    var overwrite by remember(archive.volumeId) { mutableStateOf(false) }
    var start by remember(archive.volumeId) { mutableStateOf(false) }
    var prepared by remember(archive.volumeId) { mutableStateOf<PreparedRestore?>(null) }
    var failure by remember(archive.volumeId) { mutableStateOf<String?>(null) }
    var busy by remember(archive.volumeId) { mutableStateOf(false) }

    val chosen = storage ?: mounts.firstOrNull()?.target?.storage
    val vmid = vmidText.toLongOrNull()
    val vmidValid = vmid != null && vmid in 100..999_999_999L
    val taken = inventory?.guests?.firstOrNull { it.id == vmid }
    val blocking = state.blocking(target.connectionId)
    val blocked = when {
        !state.ready -> state.failure ?: "The restore journal could not be verified."
        !fresh -> "Refresh this storage before restoring an archive."
        blocking != null -> "Finish or resolve the restore already in progress."
        else -> null
    }

    fun invalidateReview() {
        prepared = null
        failure = null
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Restore ${archive.displayName}?") },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(archive.displayName, fontWeight = FontWeight.SemiBold)
                Text(
                    "From ${archive.storage} on ${target.node} · ${archive.format ?: "format unknown"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(kind.what, style = MaterialTheme.typography.bodyMedium)
                archive.guestId?.let {
                    Text(
                        "It was taken from ${kind.label} $it. A VM/LXC ID can be reused, so that " +
                            "number is context, not a promise.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                HorizontalDivider()
                Text("ID for the restored ${kind.label}", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = vmidText,
                    onValueChange = {
                        vmidText = it.filter { char -> char.isDigit() }
                        invalidateReview()
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = vmidText.isNotEmpty() && !vmidValid,
                    supportingText = {
                        Text(
                            if (vmidText.isNotEmpty() && !vmidValid) {
                                "Enter an ID from 100 to 999999999."
                            } else {
                                "Proxmox refuses an ID outside 100–999999999."
                            },
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (taken != null) {
                    Text(
                        "ID $vmid is already used by ${taken.kind.shortLabel} ${taken.id} ${taken.name}. " +
                            "Turn on “Replace it” or choose a free ID.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Text("Disks for the restored ${kind.label} go on", style = MaterialTheme.typography.titleSmall)
                if (mounts.isEmpty()) {
                    Text(
                        "No storage on ${target.node} is visible with the content type this restore needs, " +
                            "so there is nothing to restore onto. Check the mount in Proxmox and refresh.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        mounts.forEach { mount ->
                            FilterChip(
                                selected = chosen == mount.target.storage,
                                onClick = {
                                    storage = mount.target.storage
                                    invalidateReview()
                                },
                                label = {
                                    Text("${mount.target.storage} · ${bytes(mount.free)} free")
                                },
                            )
                        }
                    }
                }

                SwitchRow(
                    title = "Replace an existing VM/LXC with this ID",
                    subtitle = "Sent as force. Without it, Proxmox refuses an ID that is already in use.",
                    checked = overwrite,
                    onCheckedChange = {
                        overwrite = it
                        invalidateReview()
                    },
                )
                SwitchRow(
                    title = "Start it when the restore finishes",
                    subtitle = if (prepared == null) {
                        "The server starts the restored guest after the task completes."
                    } else if (start) {
                        "The server starts it after the restore finishes."
                    } else {
                        "It is left stopped after the restore."
                    },
                    checked = start,
                    onCheckedChange = {
                        start = it
                        invalidateReview()
                    },
                )

                prepared?.let { ticket ->
                    HorizontalDivider()
                    Text("Exactly this will be sent", style = MaterialTheme.typography.titleMedium)
                    ticket.review.forEach { line ->
                        Text("• $line", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        "Proxmie sends this once and keeps a durable record of the attempt, so a " +
                            "lost answer is never a reason to send it again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                failure?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                blocked?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                state.failure?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && blocked == null && vmidValid && chosen != null,
                onClick = {
                    val id = vmid ?: return@TextButton
                    val targetStorage = chosen ?: return@TextButton
                    val existing = prepared
                    busy = true
                    failure = null
                    scope.launch {
                        try {
                            if (existing == null) {
                                prepared = viewModel.prepare(
                                    archive = archive,
                                    vmid = id,
                                    storage = targetStorage,
                                    overwrite = overwrite,
                                    start = start,
                                    inventory = inventory,
                                    fresh = fresh,
                                )
                            } else {
                                viewModel.submit(existing, inventory, fresh)
                                onDismiss()
                            }
                        } catch (error: ConnectionFailure) {
                            failure = error.message
                        } catch (_: Exception) {
                            failure = "The restore could not be prepared. Refresh and try again."
                        } finally {
                            busy = false
                        }
                    }
                },
            ) {
                Text(
                    when {
                        busy -> "Working…"
                        prepared == null -> "Review restore"
                        else -> "Send the restore"
                    },
                )
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
