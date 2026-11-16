package com.prady.proxmie.presentation.screens.scripts

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.scripts.CatalogIconRepository
import com.prady.proxmie.domain.console.TerminalScreen
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.scripts.CommunityScript
import com.prady.proxmie.domain.scripts.CommunityScriptCatalog
import com.prady.proxmie.domain.scripts.InstallPlan
import com.prady.proxmie.domain.scripts.UpstreamTerminalPhase
import com.prady.proxmie.presentation.components.CompanionPanel
import com.prady.proxmie.presentation.components.DetailLine
import com.prady.proxmie.presentation.components.MessagePanel
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.components.ScriptIconBadge
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * Flutter's `/scripts/:slug`: one catalog entry with its own back label,
 * favourite affordance, Install action and Copy command action.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScriptDetailScreen(
    slug: String,
    onBack: () -> Unit,
    onInstall: () -> Unit,
    viewModel: ScriptsCatalogViewModel = koinViewModel(),
    icons: CatalogIconRepository = koinInject(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val script = state.catalog?.bySlug(slug)
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val plan = state.plan?.takeIf { it.script.slug == slug }

    LaunchedEffect(slug, state.catalog) {
        if (state.catalog != null && state.plan?.script?.slug != slug) viewModel.stage(slug)
    }

    PushedPage(
        title = script?.name ?: "Script details",
        onBack = onBack,
        backLabel = "Community Scripts",
        titleLeading = script?.let { entry ->
            { ScriptIconBadge(script = entry, icons = icons, size = 44.dp) }
        },
    ) { padding ->
        when {
            script == null && state.loading -> Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }

            script == null -> Box(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("This script is not in the catalog.", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        state.failure ?: "Refresh the catalog and open it again.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(onClick = viewModel::refresh) { Text("Refresh catalog") }
                }
            }

            else -> ScriptDetailContent(
                script = script,
                plan = plan,
                favorite = state.favorites.contains(slug),
                favoritesReady = state.favoritesReady,
                favoritesSaving = state.favoritesSaving,
                favoritesError = state.favoritesError,
                failure = state.failure,
                onToggleFavorite = { viewModel.toggleFavorite(slug) },
                onCopy = { plan?.let { clipboard.setText(AnnotatedString(it.command)) } },
                onInstall = onInstall,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScriptDetailContent(
    script: CommunityScript,
    plan: InstallPlan?,
    favorite: Boolean,
    favoritesReady: Boolean,
    favoritesSaving: Boolean,
    favoritesError: String?,
    failure: String?,
    onToggleFavorite: () -> Unit,
    onCopy: () -> Unit,
    onInstall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        failure?.let { message ->
            item { MessagePanel("Catalog notice", message) }
        }
        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ScriptTag(script.target.label)
                ScriptTag("Upstream: ${script.status.label}")
                if (script.sourceUrl != null) ScriptTag("Install with Proxmie")
            }
            Spacer(Modifier.height(12.dp))
            Text(script.description, style = MaterialTheme.typography.bodyLarge)
        }
        item {
            OutlinedButton(
                onClick = onToggleFavorite,
                enabled = favoritesReady && !favoritesSaving,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (favorite) "★ Saved favorite" else "☆ Save favorite")
            }
            favoritesError?.let { message ->
                Spacer(Modifier.height(8.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        item {
            CompanionPanel(title = "Installation") {
                Text(
                    installationSummary(script),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onInstall) { Text("Install") }
                    OutlinedButton(onClick = onCopy, enabled = plan != null) {
                        Text("Copy script")
                    }
                }
            }
        }
        item {
            CompanionPanel(title = "Target and requirements") {
                DetailLine("Flow", script.target.label)
                DetailLine(
                    "Platform",
                    script.platforms.ifEmpty { listOf("Not stated") }.joinToString(" / ") {
                        when (it) {
                            "pve" -> "Proxmox VE"
                            "incus" -> "Incus"
                            else -> it.uppercase()
                        }
                    },
                )
                DetailLine(
                    "Runs on (upstream)",
                    script.executesOn.ifEmpty { listOf("Not stated") }.joinToString(", "),
                )
                DetailLine(
                    "Architecture (upstream)",
                    script.architectures.ifEmpty { listOf("Not stated") }.joinToString(", "),
                )
                DetailLine(
                    "Privileged container (upstream)",
                    when (script.privileged) {
                        true -> "Yes"
                        false -> "No"
                        null -> "Not stated"
                    },
                )
                DetailLine(
                    "Upstream update support",
                    when (script.updateable) {
                        true -> "Listed as available"
                        false -> "Not available"
                        null -> "Not stated"
                    },
                )
                DetailLine("Proxmox / OS versions", "Follow the upstream script requirements")
                DetailLine("CPU / memory / disk", "Choose resources in the upstream prompts")
                DetailLine("Storage / network / startup", "Choose options in the upstream prompts")
                DetailLine(
                    "Authentication",
                    "Use a password connection for the node terminal, or copy the script command " +
                        "to run manually.",
                )
                DetailLine(
                    "Creation owner",
                    "A reviewed adapter must have one owner. Never create through the API and then " +
                        "run another guest-creation script.",
                )
            }
        }
    }
}

private fun installationSummary(script: CommunityScript): String = when (script.target.label) {
    "Create LXC" ->
        "The upstream script creates and configures an LXC. Choose its resources and startup " +
            "options in the terminal prompts."
    "Create VM" ->
        "The upstream script creates and configures a VM. Choose its resources and startup " +
            "options in the terminal prompts."
    else ->
        "The upstream script runs through its terminal prompts on the node you choose. " +
            "Review them before continuing."
}

/**
 * Flutter's upstream install page: the selected node, the effects and target,
 * then the real terminal. The route reuses [ScriptsViewModel]'s durable install
 * runner; it does not claim an install happened without that transport.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScriptInstallScreen(
    slug: String,
    onBack: () -> Unit,
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    viewModel: ScriptsViewModel = koinViewModel(),
    icons: CatalogIconRepository = koinInject(),
) {
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val nodes = inventory.snapshot?.nodes
        ?.filter { it.status == NodeStatus.online }
        ?.map { it.name }
        .orEmpty()
    var selectedNode by rememberSaveable(slug) { mutableStateOf<String?>(null) }
    var nodeMenu by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val plan = state.plan?.takeIf { it.script.slug == slug }

    LaunchedEffect(slug) { viewModel.prepareCatalogInstall(slug) }
    LaunchedEffect(nodes) {
        if (selectedNode != null && selectedNode !in nodes) selectedNode = null
    }
    LaunchedEffect(selectedNode) {
        selectedNode?.let(viewModel::selectInstallNode)
    }
    DisposableEffect(inventoryViewModel) {
        inventoryViewModel.startMonitoring()
        onDispose { inventoryViewModel.stopMonitoring() }
    }
    DisposableEffect(viewModel) {
        viewModel.setVisible(true)
        onDispose { viewModel.setVisible(false) }
    }

    PushedPage(
        title = "Install ${plan?.script?.name ?: "script"}",
        onBack = onBack,
        backLabel = "App details",
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                state.catalogLoading -> item {
                    CompanionPanel {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Reading the install details…")
                        }
                    }
                }

                plan == null -> item {
                    MessagePanel(
                        title = "This script cannot be installed",
                        message = state.failure ?: "The catalog did not return a validated install command.",
                    )
                }

                else -> {
                    item {
                        Text(
                            installationSummary(plan.script),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    item {
                        Text(
                            "This app uses an interactive installer. Select the target here, then " +
                                "choose its settings in the terminal prompts after pressing Install.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    item {
                        Box(Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { nodeMenu = true },
                                enabled = nodes.isNotEmpty() && !state.installRunning,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                            ) {
                                Text(
                                    selectedNode ?: if (inventory.loading) {
                                        "Reading nodes…"
                                    } else {
                                        "Node"
                                    },
                                    modifier = Modifier.weight(1f),
                                    color = if (selectedNode == null) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                                Text("▾")
                            }
                            DropdownMenu(
                                expanded = nodeMenu,
                                onDismissRequest = { nodeMenu = false },
                            ) {
                                nodes.forEach { node ->
                                    DropdownMenuItem(
                                        text = { Text(node) },
                                        onClick = {
                                            selectedNode = node
                                            nodeMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { selectedNode?.let(viewModel::startInstall) },
                                enabled = selectedNode != null &&
                                    state.runReady &&
                                    !state.installRunning &&
                                    state.pendingRun == null,
                            ) { Text("Install") }
                            OutlinedButton(
                                onClick = { clipboard.setText(AnnotatedString(plan.command)) },
                            ) { Text("Copy script") }
                            if (state.installRunning) {
                                OutlinedButton(onClick = viewModel::cancelInstall) {
                                    Text("Cancel")
                                }
                            }
                        }
                        if (selectedNode != null && !state.runReady &&
                            state.runFailure == null && !state.installRunning
                        ) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Checking saved script attempts on $selectedNode…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        state.runFailure?.let { failure ->
                            Spacer(Modifier.height(8.dp))
                            Text(
                                failure,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (nodes.isEmpty() && !inventory.loading) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "No online node is visible. Refresh the cluster before installing.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    state.pendingRun?.let { run ->
                        item {
                            CompanionPanel(title = "Earlier attempt") {
                                Text(
                                    "An install attempt on ${run.node} has not been reviewed. " +
                                        "Review it before starting another one.",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Spacer(Modifier.height(10.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (run.sessionName != null) {
                                        OutlinedButton(
                                            onClick = viewModel::reattachRun,
                                            enabled = !state.installRunning && !state.reconnecting,
                                        ) { Text("Reconnect terminal") }
                                    }
                                    OutlinedButton(
                                        onClick = viewModel::checkSavedResult,
                                        enabled = !state.installRunning && !state.checkingResult,
                                    ) { Text("Check saved result") }
                                    OutlinedButton(
                                        onClick = viewModel::acknowledgeRun,
                                        enabled = !state.installRunning,
                                    ) { Text("Mark reviewed") }
                                }
                            }
                        }
                    }
                    if (state.installPhase != UpstreamTerminalPhase.idle ||
                        state.installOutput.isNotEmpty() ||
                        state.installMessage != null
                    ) {
                        item {
                            TerminalPanel(
                                phase = state.installPhase,
                                output = state.installOutput,
                                message = state.installMessage ?: state.savedResultMessage,
                                exitCode = state.installExitCode,
                                running = state.installRunning,
                                live = state.installRunning || state.reconnecting,
                                onSend = viewModel::sendInstallInput,
                            )
                        }
                    }
                    state.failure?.let { message ->
                        item { MessagePanel(title = "Install problem", message = message) }
                    }
                }
            }
        }
    }

}

/**
 * The installer's own screen. The script runs inside a tmux pane on the node and
 * redraws by moving the cursor, so its output is kept as a grid here: printing
 * the raw stream is what used to show tmux and whiptail escape codes as text.
 * While the session is attached the panel also types back into the pane, which
 * is what makes the installer's prompts answerable.
 */
@Composable
private fun TerminalPanel(
    phase: UpstreamTerminalPhase,
    output: String,
    message: String?,
    exitCode: Int?,
    running: Boolean,
    live: Boolean,
    onSend: (String) -> Unit,
) {
    val screen = remember { TerminalScreen() }
    var consumed by remember { mutableStateOf(0) }
    var lines by remember { mutableStateOf(emptyList<String>()) }
    var typed by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(output) {
        // A fresh attempt restarts the stream; everything else is a suffix.
        if (output.length < consumed) {
            screen.clear()
            consumed = 0
        }
        if (output.length > consumed) {
            if (screen.append(output.substring(consumed))) lines = screen.lines()
            consumed = output.length
        }
    }
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) runCatching { listState.scrollToItem(lines.lastIndex) }
    }

    CompanionPanel(title = "Terminal") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (running) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(
                buildString {
                    append(phase.name.replaceFirstChar { it.uppercase() })
                    exitCode?.let { append(" · exit $it") }
                },
                style = MaterialTheme.typography.titleSmall,
            )
        }
        message?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodySmall)
        }
        if (lines.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Card(
                colors = CardDefaults.cardColors(containerColor = TerminalInk),
                modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp, max = 380.dp),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    items(lines.size) { index ->
                        Text(
                            text = lines[index].ifEmpty { " " },
                            style = TerminalLineStyle,
                        )
                    }
                }
            }
        }
        if (live) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TerminalKey("Esc", "\u001b", onSend)
                TerminalKey("Tab", "\t", onSend)
                TerminalKey("↑", "\u001b[A", onSend)
                TerminalKey("↓", "\u001b[B", onSend)
                TerminalKey("←", "\u001b[D", onSend)
                TerminalKey("→", "\u001b[C", onSend)
                TerminalKey("Enter", "\r", onSend)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = typed,
                onValueChange = { next ->
                    when {
                        next.length > typed.length -> onSend(next.substring(typed.length))
                        next.length < typed.length ->
                            repeat(typed.length - next.length) { onSend("\u007f") }
                    }
                    typed = next
                },
                singleLine = true,
                label = { Text("Type into the installer") },
                textStyle = TerminalLineStyle,
                modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        (event.key == Key.Enter || event.key == Key.NumPadEnter)
                    ) {
                        onSend("\r")
                        typed = ""
                        true
                    } else {
                        false
                    }
                },
            )
        }
    }
}

private val TerminalInk = Color(0xFF120E10)
private val TerminalLineStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 11.5.sp,
    lineHeight = 15.sp,
    color = Color(0xFFE6E1E5),
)

@Composable
private fun TerminalKey(label: String, sequence: String, onSend: (String) -> Unit) {
    OutlinedButton(
        onClick = { onSend(sequence) },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            horizontal = 10.dp,
            vertical = 4.dp,
        ),
    ) { Text(label, style = MaterialTheme.typography.labelMedium) }
}

@Composable
private fun ScriptTag(label: String) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}
