package com.prady.proxmie.presentation.screens.storage

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.storage.BackupJobContract
import com.prady.proxmie.domain.storage.BackupJobDraft
import com.prady.proxmie.domain.storage.JobSelection
import com.prady.proxmie.domain.storage.describeBackupChange
import com.prady.proxmie.domain.storage.planBackupRun
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import org.koin.compose.viewmodel.koinViewModel

private enum class EditorDialog { Save, Delete, Run }

/**
 * The shared backup-schedule editor. Creating and editing share the same
 * reviewed draft; destructive actions are separate, confirmed and labelled.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupJobEditorScreen(
    jobId: String?,
    onBack: () -> Unit,
    viewModel: BackupJobEditorViewModel = koinViewModel(),
    inventoryViewModel: InventoryViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<EditorDialog?>(null) }

    DisposableEffect(inventoryViewModel) {
        inventoryViewModel.startMonitoring()
        onDispose { inventoryViewModel.stopMonitoring() }
    }
    LaunchedEffect(jobId) {
        if (jobId == null) viewModel.startNew() else viewModel.load(jobId)
    }

    val snapshot = inventory.snapshot
    val onlineNodes = remember(snapshot) {
        snapshot?.nodes.orEmpty()
            .filter { it.status == NodeStatus.online }
            .map { it.name }
            .distinct()
            .sorted()
    }
    val currentJob = state.original
    val runPlan = remember(currentJob, onlineNodes) {
        currentJob?.let { planBackupRun(it, onlineNodes) }
    }
    val storageOptions = remember(snapshot) {
        snapshot?.storages.orEmpty()
            .filter { it.supportsBackups }
            .map { it.target.storage }
            .distinct()
            .sorted()
    }
    LaunchedEffect(jobId, storageOptions) {
        if (jobId == null) storageOptions.firstOrNull()?.let(viewModel::setDefaultStorage)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.original?.id ?: "New backup job") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    if (jobId != null && !state.saving && !state.deleting && !state.running) {
                        TextButton(onClick = { viewModel.load(jobId) }) { Text("Refresh") }
                    }
                },
            )
        },
    ) { padding ->
        val draft = state.draft
        if (draft == null && state.loading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (jobId == null) "New backup schedule" else "Edit this shared schedule",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "This is one server-owned job. Changing it affects every guest it covers, not only one VM or LXC.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        when {
                            snapshot == null -> "Run targets · the rack has not been read yet"
                            inventory.fresh -> "Run targets · live inventory"
                            else -> "Run targets · last known inventory; refresh the rack before running"
                        },
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            state.failure?.let { failure ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                if (state.permissionDenied) "Let's check job access." else "This change did not finish.",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                if (state.permissionDenied) {
                                    "Editing needs Sys.Modify at / and Datastore.Allocate on the destination. Proxmie does not change ACLs or request broader access."
                                } else {
                                    failure
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            if (state.deleted) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Schedule deleted", style = MaterialTheme.typography.titleMedium)
                            Text(
                                state.message ?: "The job is absent from the server's list.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            OutlinedButton(onClick = onBack) { Text("Back to backup jobs") }
                        }
                    }
                }
                return@LazyColumn
            }
            if (draft == null) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("This job cannot be edited yet.", style = MaterialTheme.typography.titleMedium)
                            Text(
                                state.failure ?: "Reconnect and refresh this job before changing it.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                return@LazyColumn
            }

            state.original?.let { job ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Current server settings", style = MaterialTheme.typography.titleSmall)
                            BackupJobLines(job)
                            HorizontalDivider(Modifier.padding(vertical = 4.dp))
                            Text(
                                "Read back from Proxmox. The form below starts from these values.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            val editable = !state.saving && !state.deleting && !state.running &&
                !state.held && !draft.rootOnlyScript

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Schedule and coverage", style = MaterialTheme.typography.titleMedium)
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Job enabled", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (draft.enabled) {
                                        "The Proxmox scheduler may start this job at its next run."
                                    } else {
                                        "Disabling leaves these guests without this schedule. It is not a backup run now."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(
                                checked = draft.enabled,
                                onCheckedChange = { value -> viewModel.update { it.copy(enabled = value) } },
                                enabled = editable,
                            )
                        }
                        OutlinedTextField(
                            value = draft.schedule,
                            onValueChange = { value -> viewModel.update { it.copy(schedule = value) } },
                            label = { Text("Schedule expression") },
                            supportingText = {
                                Text(
                                    "${draft.scheduleExplanation()} · kept exactly as stored, including custom expressions",
                                )
                            },
                            singleLine = true,
                            enabled = editable,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = draft.node,
                            onValueChange = { value -> viewModel.update { it.copy(node = value) } },
                            label = { Text("Node scope") },
                            supportingText = { Text("Leave empty for all nodes. One node limits where this job may run.") },
                            singleLine = true,
                            enabled = editable,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = draft.storage,
                            onValueChange = { value -> viewModel.update { it.copy(storage = value) } },
                            label = { Text("Destination storage") },
                            supportingText = { Text("Datastore.Allocate is required on the destination.") },
                            singleLine = true,
                            enabled = editable,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (storageOptions.isNotEmpty()) {
                            Text("Visible backup storage", style = MaterialTheme.typography.labelMedium)
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                storageOptions.forEach { storage ->
                                    FilterChip(
                                        selected = draft.storage == storage,
                                        onClick = { viewModel.update { it.copy(storage = storage) } },
                                        label = { Text(storage) },
                                        enabled = editable,
                                    )
                                }
                            }
                        }
                        Text("Guest selection", style = MaterialTheme.typography.labelMedium)
                        val poolLocked = state.original?.selection == JobSelection.pool
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = draft.selection == JobSelection.explicit,
                                onClick = { viewModel.update { it.copy(selection = JobSelection.explicit) } },
                                label = { Text("Listed IDs") },
                                enabled = editable && !poolLocked,
                            )
                            FilterChip(
                                selected = draft.selection == JobSelection.all,
                                onClick = { viewModel.update { it.copy(selection = JobSelection.all) } },
                                label = { Text("All guests") },
                                enabled = editable && !poolLocked,
                            )
                        }
                        if (poolLocked) {
                            Text(
                                "Pool selection · ${draft.pool ?: "—"} (pool changes stay in Proxmox)",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (draft.selection == JobSelection.explicit) {
                            OutlinedTextField(
                                value = draft.vmidsText,
                                onValueChange = { value -> viewModel.update { it.copy(vmidsText = value) } },
                                label = { Text("Included VM/LXC IDs") },
                                supportingText = { Text("Comma separated, e.g. 100,101. IDs are whole numbers from 100.") },
                                singleLine = true,
                                enabled = editable,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Text(
                                "All guests, including ones created later. Existing exclusions are preserved unless edited below.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (draft.selection != JobSelection.pool) {
                            OutlinedTextField(
                                value = draft.excludesText,
                                onValueChange = { value -> viewModel.update { it.copy(excludesText = value) } },
                                label = { Text("Excluded VM/LXC IDs") },
                                supportingText = { Text("Optional. Existing exclusions stay in place unless changed here.") },
                                singleLine = true,
                                enabled = editable,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Mode and compression", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (draft.mode == null) "Mode · server default; choose an override" else "Mode · ${draft.mode}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BackupJobContract.MODES.forEach { mode ->
                                FilterChip(
                                    selected = draft.mode == mode,
                                    onClick = { viewModel.update { it.copy(mode = mode) } },
                                    label = { Text(mode) },
                                    enabled = editable,
                                )
                            }
                        }
                        Text(
                            if (draft.compression == null) {
                                "Compression · server default; choose an override"
                            } else {
                                "Compression · ${draft.compression}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            BackupJobContract.COMPRESSIONS.forEach { compression ->
                                FilterChip(
                                    selected = draft.compression == compression,
                                    onClick = { viewModel.update { it.copy(compression = compression) } },
                                    label = { Text(compression) },
                                    enabled = editable,
                                )
                            }
                        }
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Retention", style = MaterialTheme.typography.titleMedium)
                        if (draft.retentionUnsupported) {
                            Text(
                                "This job's retention uses a form Proxmie does not rewrite. It stays untouched by any save here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("Keep all", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Overrides the storage prune policy. Existing archives are not pruned immediately.",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Switch(
                                    checked = draft.keepAll,
                                    onCheckedChange = { value -> viewModel.update { it.copy(keepAll = value) } },
                                    enabled = editable,
                                )
                            }
                            if (!draft.keepAll) {
                                RetentionField(draft.keepLast, "keep-last", editable) { value ->
                                    viewModel.update { it.copy(keepLast = value) }
                                }
                                RetentionField(draft.keepDaily, "keep-daily", editable) { value ->
                                    viewModel.update { it.copy(keepDaily = value) }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    RetentionField(draft.keepWeekly, "keep-weekly", editable, Modifier.weight(1f)) { value ->
                                        viewModel.update { it.copy(keepWeekly = value) }
                                    }
                                    RetentionField(draft.keepMonthly, "keep-monthly", editable, Modifier.weight(1f)) { value ->
                                        viewModel.update { it.copy(keepMonthly = value) }
                                    }
                                }
                                RetentionField(draft.keepYearly, "keep-yearly", editable) { value ->
                                    viewModel.update { it.copy(keepYearly = value) }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Notifications and note", style = MaterialTheme.typography.titleMedium)
                        Text("Notification mode", style = MaterialTheme.typography.labelMedium)
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = draft.notificationMode == null,
                                onClick = { viewModel.update { it.copy(notificationMode = null) } },
                                label = { Text("Server default") },
                                enabled = editable,
                            )
                            BackupJobContract.NOTIFICATION_MODES.forEach { mode ->
                                FilterChip(
                                    selected = draft.notificationMode == mode,
                                    onClick = { viewModel.update { it.copy(notificationMode = mode) } },
                                    label = { Text(mode) },
                                    enabled = editable,
                                )
                            }
                        }
                        if (state.original?.repeatMissed != null) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Repeat missed runs", style = MaterialTheme.typography.bodyMedium)
                                Switch(
                                    checked = draft.repeatMissed == true,
                                    onCheckedChange = { value -> viewModel.update { it.copy(repeatMissed = value) } },
                                    enabled = editable,
                                )
                            }
                        }
                        OutlinedTextField(
                            value = draft.comment,
                            onValueChange = { value -> viewModel.update { it.copy(comment = value) } },
                            label = { Text("Comment") },
                            supportingText = { Text("${draft.comment.length}/512") },
                            enabled = editable,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            if (state.problems.isNotEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Before this can be saved", style = MaterialTheme.typography.titleSmall)
                            state.problems.forEach { problem ->
                                Text("• ${problem.message}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Review", style = MaterialTheme.typography.titleMedium)
                        if (state.changed.isEmpty()) {
                            Text(
                                if (state.creating) {
                                    "The whole new job will be sent, then read back from the server."
                                } else {
                                    "Nothing has changed yet. Proxmie sends only the fields you actually change."
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            state.changed.forEach { (field, value) ->
                                Text(
                                    "$field → ${describeBackupChange(field, value)}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Text(
                                "A save confirms the configuration the server reads back. It does not prove a backup ran or can be restored.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Button(
                            onClick = { dialog = EditorDialog.Save },
                            enabled = state.canSave,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (state.creating) "Review and create" else "Review and save")
                        }
                        if (state.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (state.held) {
                            Text(
                                "This result is held for review. Reopen the job from Backups before sending another change.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            if (currentJob != null) {
                val plan = runPlan ?: planBackupRun(currentJob, onlineNodes)
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Run now", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Submits a vzdump task without changing this schedule. This is not the same as waiting for a backup to finish.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                when {
                                    !inventory.fresh -> "Run targets are not live. Refresh the rack before running; last-known inventory is not enough."
                                    plan.problem != null -> plan.problem
                                    else -> "Targets · ${plan.targets.joinToString(", ")}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (inventory.fresh && plan.problem == null) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                            OutlinedButton(
                                onClick = { dialog = EditorDialog.Run },
                                enabled = state.canRun && plan.problem == null && inventory.fresh,
                            ) { Text("Run this job now") }
                            if (state.running) LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Remove this schedule", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Deleting removes the job from Proxmox. It does not delete existing backup archives or any guest.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            OutlinedButton(
                                onClick = { dialog = EditorDialog.Delete },
                                enabled = state.canDelete,
                            ) { Text("Delete schedule…") }
                            if (state.deleting) LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            state.message?.let { message ->
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                when {
                                    state.deleted -> "Deleted"
                                    state.readBack -> "Confirmed by readback"
                                    else -> "Check this result"
                                },
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(message, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Proxmie never claims a backup ran from a configuration write. Stored archives are not proof of restorability.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    val currentDraft = state.draft
    BackupEditorDialog(
        dialog = dialog,
        state = state,
        draft = currentDraft,
        onDismiss = { dialog = null },
    ) { choice ->
        dialog = null
        when (choice) {
            EditorDialog.Save -> viewModel.save()
            EditorDialog.Delete -> viewModel.delete()
            EditorDialog.Run -> viewModel.runNow(onlineNodes)
        }
    }
}

@Composable
private fun RetentionField(
    value: String,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        supportingText = { Text("Empty uses the storage default") },
        singleLine = true,
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun BackupEditorDialog(
    dialog: EditorDialog?,
    state: BackupJobEditorUiState,
    draft: BackupJobDraft?,
    onDismiss: () -> Unit,
    onConfirm: (EditorDialog) -> Unit,
) {
    if (dialog == null) return
    val title: String
    val body: String
    val confirm: String
    when (dialog) {
        EditorDialog.Save -> {
            title = if (state.creating) "Create ${draft?.id ?: "this schedule"}?" else "Save ${draft?.id ?: "this job"}?"
            body = if (state.creating) {
                "This creates a shared server-owned schedule. Proxmie writes it once, then reads the job back. It does not start a backup."
            } else {
                "This sends only the ${state.changed.size} changed field(s), then reads the job back. It does not start a backup."
            }
            confirm = if (state.creating) "Create schedule" else "Save changes"
        }

        EditorDialog.Delete -> {
            title = "Delete ${draft?.id ?: "this schedule"}?"
            body = "This removes the schedule from Proxmox. Existing backup archives and guests are not deleted. This cannot be undone from Proxmie."
            confirm = "Delete schedule"
        }

        EditorDialog.Run -> {
            title = "Run this job now?"
            body = "This submits a vzdump task without changing the schedule. It starts real backup work on the online target node(s). Acceptance only confirms submission, not completion."
            confirm = "Run now"
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = { onConfirm(dialog) }) { Text(confirm) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
