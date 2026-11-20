package com.prady.proxmie.presentation.screens.operations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.domain.changes.GuestChange
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.changes.GuestConfiguration
import com.prady.proxmie.domain.changes.HardwareEffect
import com.prady.proxmie.domain.changes.HardwareNumbers
import com.prady.proxmie.domain.changes.label
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.history.HistorySection
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * The guest configuration editor. It reads the live configuration, keeps the
 * server's digest, and sends one reviewed edit or disk growth. It is deliberately
 * separate from the scripts page: editing a guest is not an installer workflow.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuestConfigurationDialog(
    guestKey: String,
    onDismiss: () -> Unit,
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    viewModel: GuestConfigurationViewModel = koinViewModel(),
    historyStore: OperationHistoryStore = koinInject(),
) {
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val ledger by historyStore.entries.collectAsStateWithLifecycle()
    val guest = inventory.snapshot?.guests?.firstOrNull { it.key == guestKey }
    val changeHistory = ledger.filter { entry ->
        entry.section == HistorySection.changes &&
            entry.guestName == guest?.name &&
            entry.serverName == state.serverName
    }

    LaunchedEffect(guest, inventory.fresh) {
        if (guest != null && inventory.fresh) {
            viewModel.attach(GuestTarget.fromGuest(guest), guest.name)
        }
    }

    val windowHeight = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.height.toDp()
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                tonalElevation = 6.dp,
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .height(windowHeight * 0.86f),
            ) {
                Column(
                    Modifier.padding(start = 20.dp, top = 12.dp, end = 12.dp, bottom = 16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Configuration", style = MaterialTheme.typography.titleLarge)
                            Text(
                                listOfNotNull(
                                    state.guestName.ifBlank { null },
                                    state.target?.let { target ->
                                        "${if (target.kind == GuestKind.container) "LXC" else "VM"} ${target.id}"
                                    },
                                    state.serverName.ifBlank { null },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = viewModel::load, enabled = !state.busy) {
                            Text("Refresh")
                        }
                        TextButton(onClick = onDismiss) { Text("Close") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier.weight(1f, fill = false).fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        when {
                            guest == null -> Box(
                                Modifier.fillMaxWidth().padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (inventory.loading) "Reading this guest…"
                                    else "This guest is no longer in the cluster. Close and refresh.",
                                )
                            }
                            state.configuration == null && state.loading -> Box(
                                Modifier.fillMaxWidth().padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                            else -> GuestConfigurationContent(
                                fresh = inventory.fresh,
                                state = state,
                                onSave = viewModel::requestEdit,
                                onGrow = viewModel::requestGrow,
                                onConfirm = viewModel::confirm,
                                onDismissPending = viewModel::dismissPending,
                                onDismissReceipt = viewModel::dismissReceipt,
                                onRefresh = viewModel::load,
                                onCheckHistory = viewModel::checkHistory,
                                onResolveHistory = viewModel::resolveHistory,
                                history = changeHistory,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun GuestConfigurationContent(
    fresh: Boolean,
    state: GuestConfigurationUiState,
    onSave: (Map<String, Any?>) -> Unit,
    onGrow: (String, String) -> Unit,
    onConfirm: () -> Unit,
    onDismissPending: () -> Unit,
    onDismissReceipt: () -> Unit,
    onRefresh: () -> Unit,
    onCheckHistory: (String) -> Unit,
    onResolveHistory: (String) -> Unit,
    history: List<HistoryEntry> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val configuration = state.configuration
    // Seeded from the parsed read itself, keyed on its digest: the form is never
    // drawn with blank fields and a fresh read resets it without an effect pass.
    val digest = configuration?.digest
    var name by rememberSaveable(digest) { mutableStateOf(configuration?.name.orEmpty()) }
    var cores by rememberSaveable(digest) {
        mutableStateOf(configuration?.cores?.toString().orEmpty())
    }
    var sockets by rememberSaveable(digest) {
        mutableStateOf(configuration?.sockets?.toString().orEmpty())
    }
    var vcpus by rememberSaveable(digest) {
        mutableStateOf(configuration?.vcpus?.toString().orEmpty())
    }
    var cpuunits by rememberSaveable(digest) {
        mutableStateOf(configuration?.cpuunits?.toString().orEmpty())
    }
    var cpulimit by rememberSaveable(digest) {
        mutableStateOf(configuration?.cpulimit?.toString().orEmpty())
    }
    var memory by rememberSaveable(digest) {
        mutableStateOf(configuration?.memory?.toString().orEmpty())
    }
    var balloon by rememberSaveable(digest) {
        mutableStateOf(configuration?.balloon?.toString().orEmpty())
    }
    var shares by rememberSaveable(digest) {
        mutableStateOf(configuration?.shares?.toString().orEmpty())
    }
    var swap by rememberSaveable(digest) {
        mutableStateOf(configuration?.swap?.toString().orEmpty())
    }
    var tags by rememberSaveable(digest) { mutableStateOf(configuration?.tags.orEmpty()) }
    var startup by rememberSaveable(digest) { mutableStateOf(configuration?.startup.orEmpty()) }
    var onboot by rememberSaveable(digest) { mutableStateOf(configuration?.onboot == true) }
    var disk by rememberSaveable(digest) {
        mutableStateOf(configuration?.disks?.keys?.firstOrNull().orEmpty())
    }
    var size by rememberSaveable(digest) { mutableStateOf("") }
    var formError by rememberSaveable(digest) { mutableStateOf<String?>(null) }
    var diskMenu by remember { mutableStateOf(false) }

    val editable = configuration != null &&
        fresh &&
        !configuration.locked &&
        !configuration.template &&
        !state.busy
    val displayName = if (configuration?.nameKey == "hostname") "Hostname" else "Name"

    val warnings = buildList {
        if (!fresh) {
            add("The guest list is last known, so editing is disabled until it refreshes.")
        }
        configuration?.let {
            if (it.locked) {
                add("This guest is locked. Proxmox must clear the lock before its configuration can change.")
            }
            if (it.template) {
                add("Templates are read-only here. Clone the template before editing a guest.")
            }
        }
    }

    val vm = configuration?.target?.kind == GuestKind.vm
    val cpuKeys = if (vm) {
        listOf("cores", "sockets", "vcpus", "cpuunits", "cpulimit")
    } else {
        listOf("cores", "cpuunits", "cpulimit")
    }
    val memoryKeys = if (vm) listOf("memory", "balloon", "shares") else listOf("memory", "swap")

    Column(
        modifier.fillMaxWidth().padding(vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (warnings.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    warnings.forEach {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
        }

        state.failure?.let { message ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("This change did not complete", style = MaterialTheme.typography.titleSmall)
                    Text(message, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onRefresh) { Text("Refresh configuration") }
                }
            }
        }

        if (configuration == null) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Configuration not read", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "The guest's configuration could not be loaded. Retry before editing.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(onClick = onRefresh) { Text("Read configuration") }
                }
            }
            return@Column
        }

        formError?.let {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(it, Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
            }
        }

        pendingSummary(configuration)?.let { note ->
            Text(
                note,
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Column(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section(title = "CPU", note = effectHint(configuration, cpuKeys)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NumberField("Cores", cores, { cores = it }, editable, Modifier.weight(1f))
                if (vm) {
                    NumberField("Sockets", sockets, { sockets = it }, editable, Modifier.weight(1f))
                }
            }
            if (vm) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("vCPUs", vcpus, { vcpus = it }, editable, Modifier.weight(1f))
                    NumberField("CPU units", cpuunits, { cpuunits = it }, editable, Modifier.weight(1f))
                }
            } else {
                NumberField("CPU units", cpuunits, { cpuunits = it }, editable, Modifier.fillMaxWidth())
            }
            NumberField(
                label = "CPU limit",
                value = cpulimit,
                onValueChange = { cpulimit = it },
                enabled = editable,
                modifier = Modifier.fillMaxWidth(),
                supporting = "0 removes the limit. A fraction is allowed, for example 0.5.",
                decimal = true,
            )
            }

            Section(title = "Memory", note = effectHint(configuration, memoryKeys)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NumberField("Memory (MiB)", memory, { memory = it }, editable, Modifier.weight(1f))
                if (vm) {
                    NumberField(
                        "Balloon minimum",
                        balloon,
                        { balloon = it },
                        editable,
                        Modifier.weight(1f),
                    )
                } else {
                    NumberField("Swap (MiB)", swap, { swap = it }, editable, Modifier.weight(1f))
                }
            }
            if (vm) {
                NumberField(
                    label = "Memory shares",
                    value = shares,
                    onValueChange = { shares = it },
                    enabled = editable,
                    modifier = Modifier.fillMaxWidth(),
                    supporting = "Relative weight under memory pressure. Proxmox defaults to 1000.",
                )
            }
            }

            Section(title = "Options") {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(displayName) },
                singleLine = true,
                enabled = editable,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = tags,
                onValueChange = { tags = it },
                label = { Text("Tags") },
                supportingText = { Text("Separate tags with semicolons.") },
                singleLine = true,
                enabled = editable,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = startup,
                onValueChange = { startup = it },
                label = { Text("Startup order") },
                supportingText = { Text("Optional, for example order=1,up=5") },
                singleLine = true,
                enabled = editable,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Start on boot", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "The server starts this guest when the node boots.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = onboot,
                    onCheckedChange = { onboot = it },
                    enabled = editable,
                )
            }
            }

            Button(
                onClick = {
                    val desired = linkedMapOf<String, Any?>()
                    desired[configuration.nameKey] = name.trim()
                    var problem: String? = null
                    fun numeric(key: String, raw: String, label: String, integral: Boolean = true) {
                        if (raw.isBlank() || problem != null) return
                        val value = raw.trim().toDoubleOrNull()
                        if (value == null) {
                            problem = "$label must be a number."
                            return
                        }
                        if (integral && value % 1.0 != 0.0) {
                            problem = "$label must be a whole number."
                            return
                        }
                        desired[key] = value
                    }
                    numeric("cores", cores, "Cores")
                    if (vm) {
                        numeric("sockets", sockets, "Sockets")
                        numeric("vcpus", vcpus, "vCPUs")
                        numeric("balloon", balloon, "Balloon minimum")
                        numeric("shares", shares, "Memory shares")
                    } else {
                        numeric("swap", swap, "Swap")
                    }
                    numeric("cpuunits", cpuunits, "CPU units")
                    numeric("cpulimit", cpulimit, "CPU limit", integral = false)
                    numeric("memory", memory, "Memory")
                    problem?.let {
                        formError = it
                        return@Button
                    }
                    if (vm) {
                        val memoryMiB = (desired["memory"] as? Number)?.toInt()
                            ?: configuration.memory ?: 0
                        val balloonMiB = (desired["balloon"] as? Number)?.toInt()
                            ?: configuration.balloon ?: 0
                        if (balloonMiB > memoryMiB) {
                            formError = "The balloon minimum cannot be above the memory."
                            return@Button
                        }
                        val coreCount = (desired["cores"] as? Number)?.toInt()
                            ?: configuration.cores ?: 0
                        val vcpuCount = (desired["vcpus"] as? Number)?.toInt()
                            ?: configuration.vcpus ?: 0
                        if (vcpuCount > coreCount) {
                            formError = "Hot-plugged vCPUs cannot exceed the core count."
                            return@Button
                        }
                    }
                    desired["tags"] = tags.trim()
                    if (startup.trim().isNotEmpty()) desired["startup"] = startup.trim()
                    desired["onboot"] = if (onboot) 1 else 0
                    formError = null
                    onSave(desired)
                },
                enabled = editable,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Review configuration change")
            }
        }

        if (configuration.disks.isNotEmpty()) {
            Section(
                title = "Grow a disk",
                note = "Proxmox can grow a disk; it cannot shrink one here. " +
                    "The new size is the total size, not an increment.",
            ) {
                Box(Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { diskMenu = true },
                        enabled = editable,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            disk.ifBlank { "Choose a disk" } +
                                (configuration.disks[disk]?.let { " · ${gibText(it)} GiB" } ?: ""),
                            modifier = Modifier.weight(1f),
                        )
                        Text("▾")
                    }
                    DropdownMenu(
                        expanded = diskMenu,
                        onDismissRequest = { diskMenu = false },
                    ) {
                        configuration.disks.forEach { (name, bytes) ->
                            DropdownMenuItem(
                                text = { Text("$name · ${gibText(bytes)} GiB") },
                                onClick = {
                                    disk = name
                                    diskMenu = false
                                },
                            )
                        }
                    }
                }
                if (disk.isNotBlank()) {
                    Text(
                        "Current size: ${configuration.disks[disk]?.let(::gibText) ?: "unknown"} GiB",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                OutlinedTextField(
                    value = size,
                    onValueChange = { size = it },
                    label = { Text("New total size (GiB)") },
                    singleLine = true,
                    enabled = editable,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    onClick = {
                        val value = size.trim().toLongOrNull()
                        if (value == null || value <= 0) {
                            formError = "Enter the new total disk size in whole GiB."
                            return@OutlinedButton
                        }
                        formError = null
                        onGrow(disk, "${value}G")
                    },
                    enabled = editable && disk.isNotBlank() && size.trim().isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Review disk growth")
                }
            }
        } else {
            Card(Modifier.fillMaxWidth()) {
                Text(
                    "This guest reports no disk this build can grow.",
                    Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        state.receipt?.let { receipt ->
            ChangeReceipt(receipt, onDismiss = onDismissReceipt)
        }

        GuestChangeHistory(
            records = history,
            failure = state.historyFailure,
            busy = state.busy,
            onCheck = { onCheckHistory(it.id) },
            onResolve = { onResolveHistory(it.id) },
        )

        Spacer(Modifier.height(8.dp))
        Text(
            "Proxmie does not change guest permissions, hookscripts or hardware this build cannot validate.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    state.pending?.let { pending ->
        val reviewed = configuration ?: return@let
        ReviewDialog(
            pending = pending,
            configuration = reviewed,
            onDismiss = onDismissPending,
            onConfirm = onConfirm,
        )
    }
}

/**
 * Flutter's `GuestChangeRecords` block at the bottom of the configuration
 * sheet. Flutter renders no heading and nothing at all when the filtered
 * ledger is empty, so neither does this.
 *
 * Check is shown only when the receipt still carries the Proxmox task
 * identity needed by [GuestChangesRepository.track]. Mark reviewed is the
 * local acknowledgment Flutter also performs; neither control is decorative.
 */
@Composable
fun GuestChangeHistory(
    records: List<HistoryEntry>,
    failure: String? = null,
    busy: Boolean = false,
    onCheck: (HistoryEntry) -> Unit,
    onResolve: (HistoryEntry) -> Unit,
) {
    if (records.isEmpty() && failure == null) return
    var resolving by remember { mutableStateOf<HistoryEntry?>(null) }
    Column(Modifier.fillMaxWidth()) {
        failure?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        records.forEach { entry ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        entry.guestId?.let { "${entry.guestName} · $it" } ?: entry.guestName,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "${historyActionLabel(entry.summary)} · ${entry.phase.name}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    entry.message?.let { message ->
                        Text(message, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (entry.phase == OperationPhase.accepted || entry.phase == OperationPhase.running) {
                        Text(
                            "Accepted by the server. Waiting for the verified result.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    if (entry.phase == OperationPhase.succeeded && entry.message == null) {
                        Text(
                            "Verified by server readback.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (entry.canCheck) {
                        TextButton(
                            onClick = { onCheck(entry) },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Check outcome") }
                    }
                    if (entry.phase == OperationPhase.uncertain) {
                        TextButton(
                            onClick = { resolving = entry },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Mark reviewed in Proxmox") }
                    }
                }
            }
        }
    }
    resolving?.let { entry ->
        AlertDialog(
            onDismissRequest = { resolving = null },
            title = { Text("Mark reviewed in Proxmox") },
            text = {
                Text(
                    "Only continue after checking the guest and task in Proxmox. " +
                        "This releases the local operation reservation; it does not confirm success.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        resolving = null
                        onResolve(entry)
                    },
                ) { Text("Mark reviewed in Proxmox") }
            },
            dismissButton = {
                TextButton(onClick = { resolving = null }) { Text("Cancel") }
            },
        )
    }
}

/** Flutter's `changeLabel` copy for the action line in a change record. */
private fun historyActionLabel(summary: String): String = when (summary) {
    "Edit configuration" -> "Save configuration"
    "Grow disk" -> "Grow guest disk"
    "Take snapshot" -> "Create snapshot"
    "Roll back" -> "Roll back to snapshot"
    else -> summary
}

@Composable
private fun ChangeReceipt(change: GuestChange, onDismiss: () -> Unit) {
    val running = change.tracking
    Card(
        colors = CardDefaults.cardColors(
            containerColor = when (change.phase) {
                OperationPhase.succeeded -> MaterialTheme.colorScheme.secondaryContainer
                OperationPhase.failed, OperationPhase.rejected -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (running) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.size(8.dp))
                }
                Text(
                    "${change.kind.label} · ${change.phase.name}",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Text(
                when (change.phase) {
                    OperationPhase.submitting -> "Sending this to the server once."
                    OperationPhase.accepted -> "The server accepted this change."
                    OperationPhase.running -> "The server is applying this change."
                    OperationPhase.succeeded -> "The server accepted the change."
                    OperationPhase.failed -> "The server reported that this did not finish cleanly."
                    OperationPhase.rejected -> "The server did not accept this change. Nothing was changed."
                    OperationPhase.uncertain ->
                        "Contact with the server was lost after sending. Check the guest in Proxmox " +
                            "before trying again."
                    OperationPhase.resolved -> "This change was resolved."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            change.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!running) TextButton(onClick = onDismiss) { Text("Dismiss") }
        }
    }
}

@Composable
private fun ReviewDialog(
    pending: com.prady.proxmie.domain.changes.PreparedGuestChange,
    configuration: GuestConfiguration,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val grow = pending.kind == GuestChangeKind.grow
    val fields = pending.body.filterKeys { it != "digest" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (grow) "Grow this disk?" else "Apply this configuration?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${pending.serverName} · ${pending.target.node} · " +
                        "${pending.target.kind.name} ${pending.target.id}",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (grow) {
                    val disk = fields["disk"]?.toString().orEmpty()
                    val before = configuration.disks[disk]?.let(::gibText) ?: "unknown"
                    Text("$disk: $before GiB → ${fields["size"]}")
                    Text(
                        "Proxmox performs the resize. This cannot be undone here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    fields.forEach { (key, value) ->
                        Text(
                            "${fieldLabel(key)}: " +
                                "${configuration.config[key]?.toString()?.takeIf { it.isNotEmpty() } ?: "—"}" +
                                " → ${formatValue(key, value)}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (!grow) {
                    Text(
                        effectHint(configuration, fields.keys.toList()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "Proxmie will send this request once and keep its receipt.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) { Text(if (grow) "Grow disk" else "Apply change") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * What the server will do with these values: a running guest takes a hot-pluggable
 * value now and everything else at its next start. Stated from the live status
 * and `hotplug` setting, never assumed.
 */
private fun effectHint(configuration: GuestConfiguration, keys: List<String>): String {
    if (!configuration.running) {
        return "Stopped guest: these values are saved now and used when it starts."
    }
    val live = keys.filter { configuration.effectFor(it) == HardwareEffect.live }
    val later = keys.filter { configuration.effectFor(it) != HardwareEffect.live }
    fun names(list: List<String>): String =
        list.joinToString(", ") { HardwareNumbers.forKey(it)?.label ?: it }
    return buildList {
        if (live.isNotEmpty()) add("Applies now: ${names(live)}.")
        if (later.isNotEmpty()) add("At the next start: ${names(later)}.")
    }.joinToString(" ")
}

/**
 * One group of related fields on a soft tile. The fill separates it from the
 * dialog behind it; no stroke is drawn.
 */
@Composable
private fun Section(
    title: String,
    note: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                note?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            content()
        }
    }
}

/**
 * Proxmox keeps a write a running guest cannot take yet until its next start.
 * That is a normal state this app creates itself, not a fault to resolve
 * somewhere else, so it is stated with its values instead of blocking the form.
 */
private fun pendingSummary(configuration: GuestConfiguration): String? {
    if (configuration.pending.isEmpty()) return null
    val parts = configuration.pending.entries.map { (key, value) ->
        val label = HardwareNumbers.forKey(key)?.label ?: fieldLabel(key)
        if (value == null) "$label removed" else "$label ${formatValue(key, value)}"
    }
    return "Takes effect at the guest's next start: ${parts.joinToString(", ")}."
}

@Composable
private fun NumberField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    decimal: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        supportingText = supporting?.let { text -> { Text(text) } },
        singleLine = true,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
        ),
        modifier = modifier,
    )
}

private fun fieldLabel(key: String): String = when (key) {
    "name" -> "Name"
    "hostname" -> "Hostname"
    "cores" -> "Cores"
    "sockets" -> "Sockets"
    "vcpus" -> "Hot-plugged vCPUs"
    "cpuunits" -> "CPU units"
    "cpulimit" -> "CPU limit"
    "memory" -> "Memory (MiB)"
    "balloon" -> "Balloon minimum (MiB)"
    "shares" -> "Memory shares"
    "swap" -> "Swap (MiB)"
    "tags" -> "Tags"
    "startup" -> "Startup order"
    "onboot" -> "Start on boot"
    "disk" -> "Disk"
    "size" -> "Size"
    else -> key
}

private fun formatValue(key: String, value: Any?): String = when {
    key == "onboot" -> if (value == 1 || value == true) "On" else "Off"
    key == "tags" && value?.toString().isNullOrBlank() -> "—"
    else -> value?.toString() ?: "—"
}

private fun gibText(bytes: Long): String =
    if (bytes % 1_073_741_824L == 0L) {
        (bytes / 1_073_741_824L).toString()
    } else {
        val tenths = ((bytes / 1_073_741_824.0) * 10).toLong()
        "${tenths / 10}.${tenths % 10}"
    }
