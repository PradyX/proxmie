package com.prady.proxmie.presentation.screens.monitoring

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.monitoring.ObserverConfig
import com.prady.proxmie.domain.monitoring.ObserverEvent
import com.prady.proxmie.domain.monitoring.ObserverStatus
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Instant

/**
 * Continuous monitoring, the honest way: the app only reads the `/status` of
 * an observer the user runs themselves. It never scans a network, never calls
 * a Proxmie service, and a quiet report is never phrased as "all fine".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ObserverSetupScreen(
    onBack: () -> Unit,
    viewModel: ObserverSetupViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val connection by live.state.collectAsStateWithLifecycle()
    LaunchedEffect(connection.saved) { viewModel.bind(connection.saved) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Observer setup") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        ObserverSetupContent(
            state = state,
            onSave = viewModel::save,
            onRefresh = viewModel::refresh,
            onClear = viewModel::clear,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun ObserverSetupContent(
    state: ObserverSetupUiState,
    onSave: (String, String) -> Unit,
    onRefresh: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var urlText by remember { mutableStateOf("") }
    var tokenText by remember { mutableStateOf("") }
    LaunchedEffect(state.saveRevision) {
        if (state.saveRevision > 0) tokenText = ""
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Continuous monitoring.",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "Watch backups while this app is closed, using an observer you run yourself.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val saved = state.saved
        if (saved == null) {
            ObserverCard("Connect your server first") {
                Text(
                    "Observer settings belong to the saved server on this device.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            return@Column
        }

        ObserverCard("Observer") {
            Text(
                "The observer is a small script you run on your own host. It watches your " +
                    "Proxmox backup tasks and forwards events to your own ntfy or Gotify. " +
                    "Nothing leaves your network except to those addresses you configure, " +
                    "and this app only reads the observer's status — it never sends or scans " +
                    "anything.",
                style = MaterialTheme.typography.bodyMedium,
            )
            state.problem?.let { problem ->
                Text(
                    problem,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(4.dp))

            when {
                !state.configReady -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Reading this server's observer settings…")
                }

                state.config == null -> {
                    OutlinedTextField(
                        value = urlText,
                        onValueChange = { urlText = it },
                        label = { Text("Observer address") },
                        placeholder = { Text("http://192.168.1.7:8791") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = tokenText,
                        onValueChange = { tokenText = it },
                        label = { Text("Status token") },
                        placeholder = { Text("The status.token from the observer config") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    state.formError?.let { error ->
                        Spacer(Modifier.height(8.dp))
                        Text(
                            error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { onSave(urlText, tokenText) }) {
                        Text("Save and check")
                    }
                }

                else -> {
                    val config = state.config
                    Text("Reading ${config.host}", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onRefresh,
                            enabled = !state.statusLoading,
                        ) { Text("Check now") }
                        OutlinedButton(
                            onClick = {
                                urlText = ""
                                tokenText = ""
                                onClear()
                            },
                        ) { Text("Remove from this device") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Removing only forgets the address and token on this device. The " +
                            "observer keeps running until you stop it, and its status token " +
                            "stays valid until you change it there.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        ObserverStatusCard(state)
    }
}

@Composable
private fun ObserverStatusCard(state: ObserverSetupUiState) {
    ObserverCard("Observer status") {
        when {
            state.statusLoading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("Reading the observer…")
            }

            state.failure != null -> {
                Text(
                    state.failure,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "A failed read says nothing about your lab — only that this app could " +
                        "not read the observer just now.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            state.status == null -> Text(
                "No status has been read yet. Once a check succeeds, this panel shows the " +
                    "observer's heartbeat, its coverage and the latest events it forwarded.",
                style = MaterialTheme.typography.bodyMedium,
            )

            else -> ObserverStatusBody(state.status)
        }
    }
}

@Composable
private fun ObserverStatusBody(status: ObserverStatus) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            if (status.healthy) "Observer healthy" else "Observer failing",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (status.healthy) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.error
            },
        )
        status.version?.let { version ->
            Text(
                "v$version",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(
        "Last successful poll: ${ago(status.lastSuccessAt)}" +
            if (status.consecutiveFailures > 0) {
                " · failing for ${status.consecutiveFailures} consecutive polls"
            } else {
                ""
            },
        style = MaterialTheme.typography.bodyMedium,
    )
    status.lastError?.let { error ->
        Spacer(Modifier.height(4.dp))
        Text("Last error: $error", style = MaterialTheme.typography.bodySmall)
    }
    Spacer(Modifier.height(8.dp))
    Text(
        if (status.coversEveryNode) {
            "Coverage: every visible node was read (${status.nodes.size} " +
                "${if (status.nodes.size == 1) "node" else "nodes"})."
        } else {
            "Coverage: ${status.uncoveredNodes.size} of ${status.nodes.size} nodes " +
                "could not be read."
        },
        style = MaterialTheme.typography.bodyMedium,
    )
    status.uncoveredNodes.forEach { problem ->
        Text(
            "· ${problem.node}: ${problem.error}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (status.pendingDeliveries > 0) {
        Spacer(Modifier.height(4.dp))
        Text(
            "${status.pendingDeliveries} notifications could not be delivered yet and " +
                "are queued.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    Spacer(Modifier.height(12.dp))
    Text("Recent events", style = MaterialTheme.typography.labelLarge)
    Spacer(Modifier.height(4.dp))
    if (status.recentEvents.isEmpty()) {
        Text(
            "No events since the observer started watching. A quiet observer is not " +
                "proof that nothing happened — it only means nothing new was seen.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        status.recentEvents.reversed().forEach { event ->
            Text(eventLabel(event), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ObserverCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

private fun eventLabel(event: ObserverEvent): String {
    val at = event.at ?: return event.message
    return "${utcClock(at)} · ${event.message}"
}

private fun utcClock(instant: Instant): String {
    val time = instant.toString().substringAfter('T', "").take(5)
    return if (time.length == 5) "$time UTC" else "unknown time"
}

private fun ago(at: Instant?): String {
    if (at == null) return "never recorded"
    val seconds = (nowInstant() - at).inWholeSeconds
    if (seconds < 0) return "just now"
    if (seconds < 90) return "just now"
    val minutes = seconds / 60
    if (minutes < 60) return "$minutes min ago"
    val hours = minutes / 60
    if (hours < 24) return "$hours h ago"
    return "${hours / 24} d ago"
}

@FormFactorPreviews
@Composable
private fun ObserverSetupContentPreview() {
    ProxmieTheme {
        ObserverSetupContent(
            state = ObserverSetupUiState(
                saved = SavedConnection(
                    id = "server-${"a".repeat(32)}",
                    name = "Home lab",
                    primary = ServerAddress.parse("https://192.168.1.10:8006"),
                    kind = AddressKind.local,
                    tokenId = "root@pam!proxmie",
                    primaryFingerprint = "b".repeat(64),
                ),
                config = ObserverConfig.parse(
                    url = "http://192.168.1.7:8791",
                    token = "status-token-0123456789",
                ),
                configReady = true,
                statusLoaded = true,
                status = ObserverStatus(
                    healthy = true,
                    lastPollAt = Instant.parse("2026-10-05T09:13:00Z"),
                    lastSuccessAt = Instant.parse("2026-10-05T09:13:00Z"),
                    lastError = null,
                    consecutiveFailures = 0,
                    nodes = listOf("pve1"),
                    uncoveredNodes = emptyList(),
                    pendingDeliveries = 0,
                    recentEvents = listOf(
                        ObserverEvent(
                            message = "Backup finished OK · vzdump 100",
                            at = Instant.parse("2026-10-05T09:12:00Z"),
                        ),
                    ),
                    version = "1.0.0",
                ),
            ),
            onSave = { _, _ -> },
            onRefresh = {},
            onClear = {},
        )
    }
}
