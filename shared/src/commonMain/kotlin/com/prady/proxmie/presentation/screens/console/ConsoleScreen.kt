package com.prady.proxmie.presentation.screens.console

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

@Composable
fun ConsoleContent(
    guest: LiveGuest,
    fresh: Boolean,
    state: ConsoleUiState,
    output: ConsoleOutput,
    display: RfbDisplay?,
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

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = onOpen, enabled = state.canOpen) {
                Text(if (state.phase == ConsolePhase.idle) "Open console" else "Open a new session")
            }
            OutlinedButton(onClick = onClose, enabled = state.active) { Text("Close session") }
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
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
            state.mode == ConsoleMode.terminal && state.active -> {
                TerminalPanel(
                    state = state,
                    output = output,
                    onSend = onSend,
                    onResize = onResize,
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
) {
    val connected = state.phase == ConsolePhase.connected
    val focus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var ctrl by remember { mutableStateOf(false) }
    var alt by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }

    LaunchedEffect(connected) {
        if (connected) runCatching { focus.requestFocus() }
    }
    LaunchedEffect(output.revision) {
        if (output.lines.isNotEmpty()) {
            runCatching { listState.scrollToItem(output.lines.lastIndex) }
        }
    }
    Column(
        modifier
            .background(Color(0xFF120E10), RoundedCornerShape(12.dp))
            .padding(8.dp),
    ) {
        ConsoleKeyBar(
            enabled = connected,
            ctrl = ctrl,
            alt = alt,
            onCtrl = { ctrl = !ctrl; if (ctrl) alt = false },
            onAlt = { alt = !alt; if (alt) ctrl = false },
            onKey = { text ->
                onSend(text)
                ctrl = false
                alt = false
            },
            onChord = { text ->
                onSend(applyConsoleModifiers(text, ctrl, alt))
                ctrl = false
                alt = false
            },
            onToggleKeyboard = { runCatching { focus.requestFocus() } },
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val columns = (maxWidth.value / 7.2f).toInt().coerceIn(20, 300)
            val rows = (maxHeight.value / 16f).toInt().coerceIn(6, 200)
            LaunchedEffect(columns, rows, connected) {
                if (connected) onResize(columns, rows)
            }
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                items(output.lines) { line ->
                    Text(
                        text = line.ifEmpty { " " },
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = Color(0xFFE6E1E5),
                            lineHeight = 16.sp,
                        ),
                    )
                }
            }
            BasicTextField(
                value = typed,
                onValueChange = { next ->
                    when {
                        next.length > typed.length ->
                            onSend(next.substring(typed.length))
                        next.length < typed.length ->
                            repeat(typed.length - next.length) { onSend("\u007f") }
                    }
                    typed = if (next.length > 64) "" else next
                },
                enabled = connected,
                textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
                cursorBrush = SolidColor(Color.Transparent),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Send,
                ),
                keyboardActions = KeyboardActions(
                    onSend = {
                        onSend("\r")
                        typed = ""
                    },
                ),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .size(1.dp)
                    .focusRequester(focus)
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown || !connected) {
                            return@onPreviewKeyEvent false
                        }
                        val text = hardwareSequence(event.key) ?: return@onPreviewKeyEvent false
                        onSend(text)
                        true
                    },
            )
        }
    }
}

/** The keys a soft keyboard cannot send, mirroring Flutter's key bar. */
@Composable
private fun ConsoleKeyBar(
    enabled: Boolean,
    ctrl: Boolean,
    alt: Boolean,
    onCtrl: () -> Unit,
    onAlt: () -> Unit,
    onKey: (String) -> Unit,
    onChord: (String) -> Unit,
    onToggleKeyboard: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun key(label: String, action: () -> Unit, armed: Boolean = false) {
            TextButton(
                onClick = action,
                enabled = enabled,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 8.dp,
                    vertical = 4.dp,
                ),
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (armed) FontWeight.Bold else FontWeight.Normal,
                    color = if (armed) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        key("⌨", onToggleKeyboard)
        key("Esc", { onKey("\u001b") })
        key("Ctrl", onCtrl, armed = ctrl)
        key("Alt", onAlt, armed = alt)
        key("Tab", { onKey("\t") })
        key("←", { onKey("\u001b[D") })
        key("↑", { onKey("\u001b[A") })
        key("↓", { onKey("\u001b[B") })
        key("→", { onKey("\u001b[C") })
        key("⏎", { onKey("\r") })
        key("Space", { onKey(" ") })
        key("Home", { onKey("\u001b[H") })
        key("End", { onKey("\u001b[F") })
        key("PgUp", { onKey("\u001b[5~") })
        key("PgDn", { onKey("\u001b[6~") })
        key("⌫", { onKey("\u007f") })
        key("Ctrl+C", { onKey("\u0003") })
        key("Ctrl+D", { onKey("\u0004") })
        key("Ctrl+Z", { onKey("\u001a") })
        key("|", { onChord("|") })
        key("-", { onChord("-") })
        key("/", { onChord("/") })
    }
}

private fun hardwareSequence(key: Key): String? = when (key) {
    Key.Enter, Key.NumPadEnter -> "\r"
    Key.Backspace -> "\u007f"
    Key.Tab -> "\t"
    Key.Escape -> "\u001b"
    Key.DirectionUp -> "\u001b[A"
    Key.DirectionDown -> "\u001b[B"
    Key.DirectionRight -> "\u001b[C"
    Key.DirectionLeft -> "\u001b[D"
    Key.Delete -> "\u001b[3~"
    Key.MoveHome -> "\u001b[H"
    Key.MoveEnd -> "\u001b[F"
    Key.PageUp -> "\u001b[5~"
    Key.PageDown -> "\u001b[6~"
    else -> null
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
