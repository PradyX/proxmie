package com.prady.proxmie.presentation.screens.console

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.label as kindLabel
import com.prady.proxmie.domain.console.ConsoleMode
import com.prady.proxmie.domain.console.applyConsoleModifiers
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.viewmodel.koinViewModel

/**
 * The console for one guest. A container gets its termproxy shell; a VM gets
 * its own RFB framebuffer with pointer, wheel and keyboard input.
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
    val output by viewModel.output.collectAsStateWithLifecycle()
    val display by viewModel.display.collectAsStateWithLifecycle()
    val spice by viewModel.spice.collectAsStateWithLifecycle()
    val guest = inventory.snapshot?.guests?.firstOrNull { it.key == guestKey }

    LaunchedEffect(guest, inventory.fresh) {
        viewModel.sync(guest, inventory.fresh)
    }
    // The console reads the same live inventory as Guest Detail; without this
    // lease a fresh entry would have no guest to gate or name.
    DisposableEffect(inventoryViewModel) {
        inventoryViewModel.startMonitoring()
        onDispose { inventoryViewModel.stopMonitoring() }
    }

    PushedPage(
        title = guest?.name?.let { "$it console" } ?: "Console",
        subtitle = guest?.let {
            if (it.kind == GuestKind.container) "A shell inside your LXC."
            else "The VM's own screen."
        },
        onBack = onBack,
    ) { padding ->
        if (guest == null) {
            Box(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (inventory.loading) "Reading this guest…"
                    else "This guest is no longer in the cluster. Go back and refresh.",
                )
            }
            return@PushedPage
        }
        ConsoleContent(
            guest = guest,
            fresh = inventory.fresh,
            state = state,
            output = output,
            display = display,
            spice = spice,
            onCheckSpice = viewModel::checkSpice,
            onLinkSpice = viewModel::linkSpice,
            onClearSpice = viewModel::clearSpice,
            onOpen = { viewModel.open(guest) },
            onClose = viewModel::close,
            onSend = viewModel::sendText,
            onResize = viewModel::resize,
            onPointer = viewModel::pointer,
            onScroll = viewModel::scroll,
            onKey = viewModel::sendKey,
            onRightClick = viewModel::rightClick,
            onTypeText = viewModel::typeText,
            modifier = Modifier.padding(padding),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConsoleContent(
    guest: LiveGuest,
    fresh: Boolean,
    state: ConsoleUiState,
    output: ConsoleOutput,
    display: RfbDisplay?,
    spice: SpiceUiState = SpiceUiState(),
    onCheckSpice: () -> Unit = {},
    onLinkSpice: () -> Unit = {},
    onClearSpice: () -> Unit = {},
    onOpen: () -> Unit,
    onClose: () -> Unit,
    onSend: (String) -> Boolean,
    onResize: (Int, Int) -> Unit,
    onPointer: (Int, Int, Int) -> Unit,
    onScroll: (Boolean) -> Unit,
    onKey: (Int, Boolean) -> Unit,
    onRightClick: () -> Unit,
    onTypeText: (String) -> Boolean,
    modifier: Modifier = Modifier,
) {
    var pasteOpen by remember { mutableStateOf(false) }
    var typeOpen by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
    Column(
        modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ConsoleTag(
                label = state.phase.label,
                warning = state.phase == ConsolePhase.failed ||
                    state.phase == ConsolePhase.ended ||
                    state.phase == ConsolePhase.unavailable,
            )
            ConsoleTag(
                label = "${guest.kind.kindLabel} ${guest.id} · ${guest.node}",
            )
            if (!fresh) ConsoleTag(label = "Inventory not current", warning = true)
        }

        state.blockedReason?.let { reason ->
            Text(reason, style = MaterialTheme.typography.bodyMedium)
        }
        state.failure?.let { failure ->
            Text(
                failure,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        state.message?.let { message ->
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }

        // The actions wrap instead of scrolling away, so Full screen and
        // Paste… stay one tap from the console at phone width.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = onOpen, enabled = state.canOpen) {
                Text(if (state.phase == ConsolePhase.idle) "Open console" else "Open a new session")
            }
            OutlinedButton(onClick = onClose, enabled = state.active) { Text("Close session") }
            if (state.active) {
                OutlinedButton(onClick = { fullscreen = true }) { Text("Full screen") }
            }
            if (state.mode == ConsoleMode.terminal) {
                OutlinedButton(
                    onClick = { pasteOpen = true },
                    enabled = state.phase == ConsolePhase.connected,
                ) { Text("Paste…") }
            }
            if (state.active && state.phase != ConsolePhase.connected) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }

        when {
            state.mode == ConsoleMode.graphical && state.phase == ConsolePhase.connected -> {
                RfbSurface(
                    display = display,
                    connected = true,
                    onPointer = onPointer,
                    onScroll = onScroll,
                    onKey = onKey,
                    onRightClick = onRightClick,
                    onTypeRequest = { typeOpen = true },
                    keyBarAtTop = true,
                    onToggleFullscreen = { fullscreen = true },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
            state.mode == ConsoleMode.terminal && state.active -> {
                TerminalPanel(
                    state = state,
                    output = output,
                    onSend = onSend,
                    onResize = onResize,
                    keyBarAtTop = true,
                    onToggleFullscreen = { fullscreen = true },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
            else -> {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (state.mode == ConsoleMode.graphical) "Graphical console" else "Terminal",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            if (state.mode == ConsoleMode.graphical) {
                                "The VM's own screen, including BIOS and installers. Open the " +
                                    "console to start a new, short-lived session; Proxmie asks the " +
                                    "server for a fresh ticket every time."
                            } else {
                                "Open the console to start a new, short-lived session. Proxmie asks " +
                                    "the server for a fresh ticket every time, including after a reconnect."
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        // Inside the console column: the card is a sibling of the terminal, not
        // an overlay drawn on top of it.
        if (guest.kind == GuestKind.vm) {
            SpiceCard(
                spice = spice,
                enabled = state.blockedReason == null,
                onCheck = onCheckSpice,
                onLink = onLinkSpice,
                onClear = onClearSpice,
            )
        }
    }

    if (fullscreen && state.active) {
        // The console at the size of the screen: the guest and its key row, and
        // nothing else. The session, its ticket and the no-transcript policy
        // are untouched — leaving this view neither starts nor ends a session.
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            FullscreenConsole(
                state = state,
                display = display,
                output = output,
                onPointer = onPointer,
                onScroll = onScroll,
                onKey = onKey,
                onRightClick = onRightClick,
                onSend = onSend,
                onResize = onResize,
                onTypeRequest = { typeOpen = true },
                onExit = { fullscreen = false },
            )
        }
    }

    if (pasteOpen) {
        PasteDialog(
            graphical = false,
            onDismiss = { pasteOpen = false },
            onSend = { text ->
                pasteOpen = false
                if (text.isNotEmpty()) onSend(text)
            },
        )
    }

    if (typeOpen) {
        PasteDialog(
            graphical = true,
            onDismiss = { typeOpen = false },
            onSend = { text ->
                typeOpen = false
                if (text.isNotEmpty()) onTypeText(text)
            },
        )
    }
}

/**
 * The console at the size of the screen, without the dialog that hosts it: the
 * guest's own surface and its key row, and one pill back out. Nothing here
 * starts, ends or reconnects a session, so leaving it is always safe.
 */
@Composable
internal fun FullscreenConsole(
    state: ConsoleUiState,
    display: RfbDisplay?,
    output: ConsoleOutput,
    onPointer: (Int, Int, Int) -> Unit,
    onScroll: (Boolean) -> Unit,
    onKey: (Int, Boolean) -> Unit,
    onRightClick: () -> Unit,
    onSend: (String) -> Boolean,
    onResize: (Int, Int) -> Unit,
    onTypeRequest: () -> Unit,
    onExit: () -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = Color(0xFF120E10)) {
        Box(Modifier.fillMaxSize()) {
            when {
                state.mode == ConsoleMode.graphical && state.phase == ConsolePhase.connected ->
                    RfbSurface(
                        display = display,
                        connected = true,
                        onPointer = onPointer,
                        onScroll = onScroll,
                        onKey = onKey,
                        onRightClick = onRightClick,
                        onTypeRequest = onTypeRequest,
                        keyBarAtTop = false,
                        modifier = Modifier.fillMaxSize(),
                    )

                state.mode == ConsoleMode.terminal && state.active ->
                    TerminalPanel(
                        state = state,
                        output = output,
                        onSend = onSend,
                        onResize = onResize,
                        keyBarAtTop = false,
                        modifier = Modifier.fillMaxSize(),
                    )

                else -> Box(
                    Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        state.failure ?: "This session has ended.",
                        color = Color(0xFFE6E1E5),
                    )
                }
            }
            // One pill, one tap back. Kept clear of the guest's own controls so
            // it never sits under the key row.
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xCC1B181C),
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            ) {
                TextButton(onClick = onExit) {
                    Text(
                        "⤡ Exit",
                        color = Color(0xFFE6E1E5),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConsoleTag(label: String, warning: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (warning) MaterialTheme.colorScheme.errorContainer
        else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun TerminalPanel(
    state: ConsoleUiState,
    output: ConsoleOutput,
    onSend: (String) -> Boolean,
    onResize: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
    keyBarAtTop: Boolean = true,
    onToggleFullscreen: (() -> Unit)? = null,
) {
    // The same surface the script installer uses; only the input and the
    // screen buffer differ per screen.
    TerminalSurface(
        lines = output.lines,
        revision = output.revision,
        connected = state.phase == ConsolePhase.connected,
        onSend = { onSend(it) },
        onSize = onResize,
        modifier = modifier,
        keyBarAtTop = keyBarAtTop,
        onToggleFullscreen = onToggleFullscreen,
    )
}

@Composable
private fun PasteDialog(
    graphical: Boolean,
    onDismiss: () -> Unit,
    onSend: (String) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (graphical) "Type into this VM?" else "Paste into this console?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (graphical) {
                        "Everything you type here is sent to the VM as key presses, once. " +
                            "Nothing is logged or kept, and Proxmie never types by itself."
                    } else {
                        "Typing controls the guest. Proxmie sends exactly what you review here, " +
                            "once. Multiline text can run several commands. Nothing is logged or kept."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                TextField(
                    value = text,
                    onValueChange = { text = it },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSend(text) }) { Text(if (graphical) "Type once" else "Send once") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/**
 * The VM's SPICE endpoint. Proxmie asks the server and reports exactly what it
 * would dial; the embedded SPICE renderer is a later phase, so nothing is
 * connected here and nothing is handed to an external viewer.
 */
@Composable
private fun SpiceCard(
    spice: SpiceUiState,
    enabled: Boolean,
    onCheck: () -> Unit,
    onLink: () -> Unit,
    onClear: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "SPICE",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                when (spice.phase) {
                    SpicePhase.checking, SpicePhase.linking ->
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    SpicePhase.ready, SpicePhase.linked -> Text(
                        if (spice.tls) "TLS" else "plain",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    else -> Unit
                }
            }
            Text(
                when (spice.phase) {
                    SpicePhase.idle ->
                        "Ask the server for this VM's SPICE endpoint. Proxmie validates the " +
                            "answer; embedded SPICE rendering is not built yet, so the endpoint is " +
                            "reported and dropped, never handed to another app."

                    SpicePhase.checking -> "Asking the server for the endpoint…"

                    SpicePhase.ready ->
                        "The server offers SPICE at ${spice.endpoint}" +
                            (spice.subject?.let { " for subject $it." } ?: ".") +
                            " Testing the link opens the node's proxy tunnel and checks the " +
                            "certificate; no SPICE channel is opened and no other app is used."

                    SpicePhase.linking ->
                        "Opening the node's SPICE proxy and checking the certificate against " +
                            "the subject the server named…"

                    SpicePhase.linked -> {
                        val link = spice.link
                        if (link == null) {
                            "The link was verified and closed."
                        } else {
                            "The node's SPICE proxy at ${link.proxy} accepted the tunnel for " +
                                "${link.endpoint}, and the certificate's subject matches " +
                                "${link.subject}. No SPICE channel is opened yet, so the link " +
                                "was closed."
                        }
                    }

                    SpicePhase.failed ->
                        spice.failure ?: "The server did not return a SPICE endpoint."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (spice.phase == SpicePhase.failed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onCheck, enabled = enabled && spice.canCheck) {
                    Text(
                        when (spice.phase) {
                            SpicePhase.failed -> "Try again"
                            SpicePhase.linked -> "Refresh endpoint"
                            else -> "Check SPICE"
                        },
                    )
                }
                if (spice.canLink) {
                    OutlinedButton(onClick = onLink) {
                        Text(if (spice.phase == SpicePhase.linked) "Test link again" else "Test link")
                    }
                }
                if (spice.phase != SpicePhase.idle && spice.phase != SpicePhase.checking) {
                    TextButton(onClick = onClear) { Text("Clear") }
                }
            }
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
            fresh = true,
            state = ConsoleUiState(
                blockedReason = "This sign-in has no VM.Console grant for this VM or LXC.",
            ),
            output = ConsoleOutput(),
            display = null,
            onOpen = {},
            onClose = {},
            onSend = { true },
            onResize = { _, _ -> },
            onPointer = { _, _, _ -> },
            onScroll = {},
            onKey = { _, _ -> },
            onRightClick = {},
            onTypeText = { true },
        )
    }
}
