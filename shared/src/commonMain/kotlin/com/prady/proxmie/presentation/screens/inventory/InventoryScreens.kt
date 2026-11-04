package com.prady.proxmie.presentation.screens.inventory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.services.ServiceLink
import com.prady.proxmie.presentation.screens.services.ServiceLinksViewModel
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Duration.Companion.seconds

/** Rack: the cluster as nodes holding their guests. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RackScreen(
    onSignOut: () -> Unit,
    onNotifications: () -> Unit,
    onStorage: () -> Unit,
    onBackups: () -> Unit,
    onServices: () -> Unit,
    onGuestClick: (LiveGuest) -> Unit,
    viewModel: InventoryViewModel = koinViewModel(),
    serviceLinks: ServiceLinksViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val links by serviceLinks.state.collectAsStateWithLifecycle()
    val connection by live.state.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    MonitorWhileVisible(viewModel)
    LaunchedEffect(connection.saved?.id, connection.saved?.name) {
        serviceLinks.attach(
            connection.saved?.id,
            connection.saved?.name.orEmpty(),
            connection.saved?.primary?.url,
        )
    }

    RackHomePage(
        state = state,
        serverName = connection.saved?.name?.takeIf { it.isNotBlank() } ?: "Your home lab",
        serviceLinks = links.links,
        onRefresh = viewModel::refreshNow,
        onGuestClick = onGuestClick,
        onStorage = onStorage,
        onBackups = onBackups,
        onServices = onServices,
        onNotifications = onNotifications,
        onSignOut = onSignOut,
        onOpenService = { link ->
            runCatching { uriHandler.openUri(link.url) }
        },
    )
}

/**
 * The reported Home page without the live view model, so fixture previews and
 * the production route render exactly the same header, rail and content.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RackHomePage(
    state: InventoryUiState,
    serverName: String = "Your home lab",
    serviceLinks: List<ServiceLink>,
    onRefresh: () -> Unit,
    onGuestClick: (LiveGuest) -> Unit,
    onStorage: () -> Unit,
    onBackups: () -> Unit,
    onServices: () -> Unit,
    onNotifications: () -> Unit,
    onSignOut: () -> Unit,
    onOpenService: (ServiceLink) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(serverName) },
                actions = {
                    TextButton(onClick = onServices) { Text("Services") }
                    TextButton(onClick = onNotifications) { Text("Alerts") }
                    TextButton(onClick = onSignOut) { Text("Disconnect") }
                },
            )
        },
    ) { padding ->
        RackContent(
            state = state,
            onRefresh = onRefresh,
            onStorage = onStorage,
            onBackups = onBackups,
            serviceLinks = serviceLinks,
            onManageServices = onServices,
            onOpenService = onOpenService,
            onGuestClick = onGuestClick,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun RackContent(
    state: InventoryUiState,
    onRefresh: () -> Unit,
    onGuestClick: (LiveGuest) -> Unit,
    onStorage: () -> Unit = {},
    onBackups: () -> Unit = {},
    serviceLinks: List<ServiceLink> = emptyList(),
    onManageServices: () -> Unit = {},
    onOpenService: (ServiceLink) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val snapshot = state.snapshot
    if (snapshot == null) {
        if (state.loading) {
            Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            EmptyCluster(state, onRefresh, modifier)
        }
        return
    }
    RackHomeDashboard(
        state = state,
        serviceLinks = serviceLinks,
        onGuestClick = onGuestClick,
        onStorage = onStorage,
        onBackups = onBackups,
        onServices = onManageServices,
        onOpenService = onOpenService,
        modifier = modifier,
    )
}

/** Starts the shared read while the screen is on screen, and stops after. */
@Composable
private fun MonitorWhileVisible(viewModel: InventoryViewModel) {
    DisposableEffect(viewModel) {
        viewModel.startMonitoring()
        onDispose { viewModel.stopMonitoring() }
    }
}

@Composable
private fun EmptyCluster(state: InventoryUiState, onRefresh: () -> Unit, modifier: Modifier) {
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

/**
 * The one place freshness is stated. "Live" is only claimed while the last
 * read is inside the policy window; otherwise the exact age is shown.
 */
@Composable
fun FreshnessBanner(state: InventoryUiState) {
    var now by remember { mutableStateOf(nowInstant()) }
    LaunchedEffect(state.snapshot, state.fresh) {
        while (true) {
            now = nowInstant()
            kotlinx.coroutines.delay(10.seconds)
        }
    }
    val snapshot = state.snapshot
    val text = when {
        snapshot == null -> "Not read yet"
        state.fresh -> "Live · updated ${relative(snapshot.checkedAt, now)}"
        else -> "Last known · ${relative(snapshot.checkedAt, now)}"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(
                    if (state.fresh) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline,
                ),
        )
        Spacer(Modifier.widthIn(min = 8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall)
        if (state.loading) {
            Spacer(Modifier.widthIn(min = 8.dp))
            Text("· reading…", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** "12s ago", "4m ago", "2h ago" — never a fake "just now". */
internal fun relative(from: kotlin.time.Instant, now: kotlin.time.Instant): String {
    val seconds = (now - from).inWholeSeconds
    return when {
        seconds < 0 -> "in the future"
        seconds < 60 -> "${seconds}s ago"
        seconds < 3600 -> "${seconds / 60}m ago"
        seconds < 86400 -> "${seconds / 3600}h ago"
        else -> "${seconds / 86400}d ago"
    }
}
