package com.prady.proxmie.presentation.screens.console

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.label as kindLabel
import com.prady.proxmie.domain.console.ConsoleMode
import com.prady.proxmie.domain.console.label
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.viewmodel.koinViewModel

/**
 * Console for one guest. The ticket exchange, its validation and expiry are real;
 * the terminal/graphical renderer that dials the issued port is not wired yet, so
 * the screen states the session it prepared instead of pretending to be a terminal.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConsoleScreen(
    guestKey: String,
    onBack: () -> Unit,
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    viewModel: ConsoleViewModel = koinViewModel(),
) {
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val guest = inventory.snapshot?.guests?.firstOrNull { it.key == guestKey }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(guest?.name?.let { "$it console" } ?: "Console") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        if (guest == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(
                    if (inventory.loading) "Reading this guest…"
                    else "This guest is no longer in the cluster. Go back and refresh.",
                )
            }
            return@Scaffold
        }
        ConsoleContent(
            guest = guest,
            state = state,
            onMode = viewModel::chooseMode,
            onOpen = { viewModel.open(GuestTarget.fromGuest(guest)) },
            onClose = viewModel::close,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun ConsoleContent(
    guest: LiveGuest,
    state: ConsoleUiState,
    onMode: (ConsoleMode) -> Unit,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(guest.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    "${guest.kind.kindLabel} ${guest.id} · ${guest.node}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    if (guest.kind == GuestKind.container) {
                        "An LXC container offers a terminal console only."
                    } else {
                        "A VM can offer a terminal or its graphical console."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Text("Console kind", style = MaterialTheme.typography.labelLarge)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (guest.kind == GuestKind.vm) {
                OutlinedButton(
                    onClick = { onMode(ConsoleMode.terminal) },
                    enabled = state.mode != ConsoleMode.terminal && !state.opening,
                ) { Text("Terminal") }
                OutlinedButton(
                    onClick = { onMode(ConsoleMode.graphical) },
                    enabled = state.mode != ConsoleMode.graphical && !state.opening,
                ) { Text("Graphical console") }
            }
        }

        if (state.opening) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        state.failure?.let { message ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Console did not open", style = MaterialTheme.typography.titleSmall)
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        state.session?.let { session ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Session ready", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${session.mode.label} · ${session.target.node} · port ${session.port}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "The ticket is valid for two minutes and is never stored or logged. The " +
                            "terminal renderer that dials this port is not wired in this build yet, " +
                            "so nothing is drawn below.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(onClick = onClose) { Text("Close session") }
                }
            }
        }
        Button(onClick = onOpen, enabled = !state.opening) {
            Text(if (state.session == null) "Open console" else "Reopen console")
        }
    }
}

@FormFactorPreviews
@Composable
private fun ConsoleContentPreview() {
    ProxmieTheme {
        ConsoleContent(
            guest = LiveGuest(
                connectionId = "conn-1",
                id = 100,
                kind = GuestKind.container,
                node = "pve1",
                name = "tools",
                status = com.prady.proxmie.domain.inventory.GuestStatus.running,
                template = false,
                metrics = com.prady.proxmie.domain.inventory.ResourceMetrics(),
            ),
            state = ConsoleUiState(),
            onMode = {},
            onOpen = {},
            onClose = {},
        )
    }
}
