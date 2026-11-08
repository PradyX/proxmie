package com.prady.proxmie.presentation.screens.guests

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.pluralLabel
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.domain.inventory.GuestRosterFilter
import com.prady.proxmie.domain.inventory.GuestStateFilter
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.SavedGuestFilter
import com.prady.proxmie.domain.inventory.applyRosterFilter
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.screens.inventory.FreshnessBanner
import com.prady.proxmie.presentation.screens.inventory.InventoryUiState
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.screens.inventory.percent
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * VMs & LXCs: the whole roster, grouped by node, with the same search and
 * filters as Flutter's inventory view, plus the reference's per-connection
 * saved filter presets. Native search field, filter chips and list rows; no
 * custom-drawn controls.
 */
@Composable
fun GuestsScreen(
    onGuestClick: (LiveGuest) -> Unit,
    onCreateGuest: () -> Unit,
    viewModel: InventoryViewModel = koinViewModel(),
    filtersViewModel: GuestFiltersViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val saved by filtersViewModel.state.collectAsStateWithLifecycle()
    val connection by live.state.collectAsStateWithLifecycle()
    DisposableEffect(viewModel) {
        viewModel.startMonitoring()
        onDispose { viewModel.stopMonitoring() }
    }
    var filter by remember { mutableStateOf(GuestRosterFilter()) }
    var saveDialog by remember { mutableStateOf(false) }

    LaunchedEffect(connection.saved?.id) {
        filtersViewModel.bind(connection.saved?.id)
    }

    GuestsContent(
        state = state,
        filter = filter,
        onFilter = { filter = it },
        onRefresh = viewModel::refreshNow,
        onGuestClick = onGuestClick,
        onCreateGuest = onCreateGuest,
        savedFilters = saved.filters,
        onApplySaved = { item ->
            filter = filter.withState(item.state).copy(kind = item.kind)
        },
        onRemoveSaved = filtersViewModel::remove,
        onSaveFilter = { saveDialog = true },
    )

    if (saveDialog) {
        SaveGuestFilterDialog(
            kind = filter.kind,
            state = filter.state,
            onDismiss = { saveDialog = false },
            onSave = { name ->
                filtersViewModel.add(name, filter.kind, filter.state)
                saveDialog = false
            },
        )
    }
}

@Composable
fun GuestsContent(
    state: InventoryUiState,
    filter: GuestRosterFilter,
    onFilter: (GuestRosterFilter) -> Unit,
    onRefresh: () -> Unit,
    onGuestClick: (LiveGuest) -> Unit,
    onCreateGuest: () -> Unit = {},
    savedFilters: List<SavedGuestFilter> = emptyList(),
    onApplySaved: (SavedGuestFilter) -> Unit = {},
    onRemoveSaved: (String) -> Unit = {},
    onSaveFilter: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val snapshot = state.snapshot
    if (snapshot == null) {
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
                    state.failure?.message ?: "I have not read your cluster yet.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onRefresh) { Text("Read my cluster now") }
            }
        }
        return
    }

    val visible = snapshot.guests.applyRosterFilter(filter)
    val byNode = visible.groupBy { it.node }.entries.sortedBy { it.key }

    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "VMs & LXCs",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onCreateGuest) { Text("New guest") }
            TextButton(onClick = onRefresh) { Text("Refresh") }
        }
        FreshnessBanner(state)
        state.failure?.let { failure ->
            Spacer(Modifier.height(8.dp))
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("Refresh failed", style = MaterialTheme.typography.titleSmall)
                    Text(
                        failure.message ?: "The read did not finish.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = filter.query,
            onValueChange = { onFilter(filter.copy(query = it)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Search") },
            placeholder = { Text("Name, node, id or tag") },
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = filter.kind == null,
                onClick = { onFilter(filter.copy(kind = null)) },
                label = { Text("All kinds") },
            )
            GuestKind.entries.forEach { kind ->
                FilterChip(
                    selected = filter.kind == kind,
                    onClick = { onFilter(filter.copy(kind = if (filter.kind == kind) null else kind)) },
                    label = { Text(kind.pluralLabel) },
                )
            }
            FilterChip(
                selected = filter.status == GuestStatus.running,
                onClick = {
                    onFilter(
                        filter.copy(
                            status = if (filter.status == GuestStatus.running) null else GuestStatus.running,
                            templatesOnly = false,
                        ),
                    )
                },
                label = { Text("Running") },
            )
            FilterChip(
                selected = filter.status == GuestStatus.stopped,
                onClick = {
                    onFilter(
                        filter.copy(
                            status = if (filter.status == GuestStatus.stopped) null else GuestStatus.stopped,
                            templatesOnly = false,
                        ),
                    )
                },
                label = { Text("Stopped") },
            )
            FilterChip(
                selected = filter.templatesOnly,
                onClick = {
                    onFilter(
                        filter.copy(
                            status = null,
                            includeTemplates = false,
                            templatesOnly = !filter.templatesOnly,
                        ),
                    )
                },
                label = { Text("Templates") },
            )
        }
        if (savedFilters.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                savedFilters.forEach { item ->
                    InputChip(
                        selected = filter.kind == item.kind && filter.state == item.state,
                        onClick = { onApplySaved(item) },
                        label = { Text(item.name) },
                        trailingIcon = {
                            Text(
                                "×",
                                modifier = Modifier
                                    .clickable { onRemoveSaved(item.id) }
                                    .semantics { contentDescription = "Delete ${item.name}" }
                                    .padding(horizontal = 4.dp),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (filter.active) {
                    "${visible.size} of ${snapshot.guests.size} guests"
                } else {
                    "${visible.size} guests · ${snapshot.running} running · ${snapshot.stopped} stopped"
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            )
            TextButton(onClick = onSaveFilter) { Text("Save filter") }
        }
        if (byNode.isEmpty()) {
            Text(
                if (snapshot.guests.isEmpty()) {
                    "This cluster reported no guests. Check the server before assuming it is empty."
                } else {
                    "No guest matches these filters."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            return@Column
        }
        LazyColumn(Modifier.weight(1f)) {
            byNode.forEach { (node, guests) ->
                item(key = "node-$node") {
                    Text(
                        node,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                }
                items(guests, key = { it.key }) { guest ->
                    GuestRosterRow(guest, onClick = { onGuestClick(guest) })
                    HorizontalDivider()
                }
            }
        }
    }
}

/**
 * The reference's `_SaveFilterDialog`: the name is validated against the saved
 * filter's own 40-character rule, and the copy states exactly what is stored.
 */
@Composable
private fun SaveGuestFilterDialog(
    kind: GuestKind?,
    state: GuestStateFilter,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save this filter") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Name") },
                    placeholder = { Text("Running databases") },
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "Saves: ${kind?.pluralLabel ?: "All types"} · " +
                        "${state.label}. Search text is never saved.",
                    style = MaterialTheme.typography.bodySmall,
                )
                error?.let { message ->
                    Spacer(Modifier.height(12.dp))
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (SavedGuestFilter.parse(name, kind, state) == null) {
                        error = "Give the filter a name of 40 characters or less."
                    } else {
                        onSave(name)
                    }
                },
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun GuestRosterRow(guest: LiveGuest, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(guest.kind.shortLabel, style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.widthIn(min = 12.dp))
        Column(Modifier.weight(1f)) {
            Text(guest.name, style = MaterialTheme.typography.bodyMedium)
            Text(
                buildString {
                    append(guest.id)
                    append(" · ")
                    append(guest.status.name)
                    if (guest.template) append(" · template")
                    guest.lock?.let { append(" · locked: $it") }
                    if (guest.tags.isNotEmpty()) append(" · ${guest.tags.joinToString(", ")}")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!guest.template && guest.status == GuestStatus.running) {
            Text(percent(guest.metrics.cpu), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@FormFactorPreviews
@Composable
private fun GuestsContentPreview() {
    ProxmieTheme {
        GuestsContent(
            state = InventoryUiState(),
            filter = GuestRosterFilter(),
            onFilter = {},
            onRefresh = {},
            onGuestClick = {},
            savedFilters = listOf(
                SavedGuestFilter(
                    id = "preview",
                    name = "Running databases",
                    kind = GuestKind.container,
                    state = GuestStateFilter.running,
                ),
            ),
        )
    }
}
