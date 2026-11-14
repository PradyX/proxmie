package com.prady.proxmie.presentation.screens.inventory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.services.ServiceIconLibrary
import com.prady.proxmie.domain.appearance.HomeStyle
import com.prady.proxmie.domain.companion.BriefTarget
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.services.ServiceLink
import com.prady.proxmie.presentation.adaptive.LocalWindowWidthClass
import com.prady.proxmie.presentation.adaptive.WindowWidthClass
import com.prady.proxmie.presentation.screens.brief.LabBriefUiState
import com.prady.proxmie.presentation.screens.brief.LabBriefViewModel
import com.prady.proxmie.presentation.screens.maintenance.MaintenanceUiState
import com.prady.proxmie.presentation.screens.maintenance.MaintenanceViewModel
import com.prady.proxmie.presentation.screens.services.ServiceLinksViewModel
import com.prady.proxmie.presentation.theme.homeDesign
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Rack: the cluster as nodes holding their guests. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RackScreen(
    onStorage: () -> Unit,
    onServices: () -> Unit,
    onGuestClick: (LiveGuest) -> Unit,
    onNodes: () -> Unit = {},
    onGuests: () -> Unit = {},
    viewModel: InventoryViewModel = koinViewModel(),
    serviceLinks: ServiceLinksViewModel = koinViewModel(),
    maintenanceViewModel: MaintenanceViewModel = koinViewModel(),
    briefViewModel: LabBriefViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
    iconLibrary: ServiceIconLibrary = koinInject(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val links by serviceLinks.state.collectAsStateWithLifecycle()
    val maintenance by maintenanceViewModel.state.collectAsStateWithLifecycle()
    val brief by briefViewModel.state.collectAsStateWithLifecycle()
    val connection by live.state.collectAsStateWithLifecycle()
    val iconState by iconLibrary.state.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    MonitorWhileVisible(viewModel)
    LaunchedEffect(Unit) { iconLibrary.ensureLoaded() }
    LaunchedEffect(serviceLinks) { serviceLinks.watchStoredLinks() }
    LaunchedEffect(connection.saved?.id, connection.saved?.name) {
        serviceLinks.attach(
            connection.saved?.id,
            connection.saved?.name.orEmpty(),
            connection.saved?.primary?.url,
        )
    }
    LaunchedEffect(connection.saved?.id) {
        maintenanceViewModel.bind(connection.saved)
        briefViewModel.bind(connection.saved)
    }
    LaunchedEffect(state.snapshot, state.fresh) {
        briefViewModel.updateInventory(state.snapshot, state.fresh)
    }
    val serviceIconBytes = remember(links.links, iconState.icons) {
        links.links.mapNotNull { link ->
            iconState.bytesFor(link.icon, link.iconVariant)?.let { link.id to it }
        }.toMap()
    }

    RackHomePage(
        state = state,
        serverName = connection.saved?.name?.takeIf { it.isNotBlank() } ?: "Your home lab",
        connected = connection.connected,
        serviceLinks = links.links,
        serviceIconBytes = serviceIconBytes,
        onRefresh = viewModel::refreshNow,
        onGuestClick = onGuestClick,
        onStorage = onStorage,
        onServices = onServices,
        onOpenService = { link ->
            runCatching { uriHandler.openUri(link.url) }
        },
        maintenance = maintenance,
        onPlanMaintenance = maintenanceViewModel::plan,
        onRemoveMaintenance = maintenanceViewModel::remove,
        onToggleMaintenanceStep = maintenanceViewModel::toggleStep,
        brief = brief,
        onTogglePin = briefViewModel::togglePin,
        onClearVisit = briefViewModel::clearVisitMarker,
        onOpenBriefTarget = { target ->
            when (target) {
                BriefTarget.storage -> onStorage()
                BriefTarget.nodes -> onNodes()
                BriefTarget.guests -> onGuests()
            }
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
    connected: Boolean = state.fresh,
    serviceLinks: List<ServiceLink>,
    serviceIconBytes: Map<String, ByteArray> = emptyMap(),
    onRefresh: () -> Unit,
    onGuestClick: (LiveGuest) -> Unit,
    onStorage: () -> Unit,
    onServices: () -> Unit,
    onOpenService: (ServiceLink) -> Unit,
    maintenance: MaintenanceUiState = MaintenanceUiState(),
    onPlanMaintenance: (String, String?, Instant, List<String>) -> Boolean = { _, _, _, _ -> false },
    onRemoveMaintenance: (String) -> Unit = {},
    onToggleMaintenanceStep: (String, String) -> Unit = { _, _ -> },
    brief: LabBriefUiState = LabBriefUiState(),
    onTogglePin: (String) -> Unit = {},
    onClearVisit: () -> Unit = {},
    onOpenBriefTarget: (BriefTarget) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    Scaffold(
        modifier = modifier,
        containerColor = design.field,
        // The shared shell owns system insets; applying the navigation bar
        // again here clipped Home's first viewport 44 px above the Flutter raster.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
    ) { padding ->
        RackContent(
            state = state,
            onRefresh = onRefresh,
            onStorage = onStorage,
            serviceLinks = serviceLinks,
            serviceIconBytes = serviceIconBytes,
            onManageServices = onServices,
            onOpenService = onOpenService,
            onGuestClick = onGuestClick,
            maintenance = maintenance,
            onPlanMaintenance = onPlanMaintenance,
            onRemoveMaintenance = onRemoveMaintenance,
            onToggleMaintenanceStep = onToggleMaintenanceStep,
            brief = brief,
            onTogglePin = onTogglePin,
            onClearVisit = onClearVisit,
            onOpenBriefTarget = onOpenBriefTarget,
            title = serverName,
            connected = connected,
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
    serviceLinks: List<ServiceLink> = emptyList(),
    serviceIconBytes: Map<String, ByteArray> = emptyMap(),
    onManageServices: () -> Unit = {},
    onOpenService: (ServiceLink) -> Unit = {},
    maintenance: MaintenanceUiState = MaintenanceUiState(),
    onPlanMaintenance: (String, String?, Instant, List<String>) -> Boolean = { _, _, _, _ -> false },
    onRemoveMaintenance: (String) -> Unit = {},
    onToggleMaintenanceStep: (String, String) -> Unit = { _, _ -> },
    brief: LabBriefUiState = LabBriefUiState(),
    onTogglePin: (String) -> Unit = {},
    onClearVisit: () -> Unit = {},
    onOpenBriefTarget: (BriefTarget) -> Unit = {},
    title: String = "Home lab",
    connected: Boolean = state.fresh,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    val snapshot = state.snapshot
    if (snapshot == null) {
        if (state.loading || state.failure == null) {
            HomeLoadingCard(modifier)
        } else {
            EmptyCluster(state, onRefresh, modifier.background(design.field))
        }
        return
    }
    val model = homeModelOf(state, serviceLinks, serviceIconBytes) ?: return
    when (design.style) {
        HomeStyle.bento -> BentoHomeDashboard(
            model = model,
            onGuestClick = onGuestClick,
            onStorage = onStorage,
            onServices = onManageServices,
            onOpenService = onOpenService,
            maintenance = maintenance,
            onPlanMaintenance = onPlanMaintenance,
            onRemoveMaintenance = onRemoveMaintenance,
            onToggleMaintenanceStep = onToggleMaintenanceStep,
            inventory = state.snapshot,
            brief = brief,
            onTogglePin = onTogglePin,
            onClearVisit = onClearVisit,
            onOpenBriefTarget = onOpenBriefTarget,
            connectionName = title,
            title = title,
            connected = connected,
            modifier = modifier,
        )

        HomeStyle.rack -> RackHomeDashboard(
            model = model,
            onGuestClick = onGuestClick,
            onStorage = onStorage,
            onServices = onManageServices,
            onOpenService = onOpenService,
            maintenance = maintenance,
            onPlanMaintenance = onPlanMaintenance,
            onRemoveMaintenance = onRemoveMaintenance,
            onToggleMaintenanceStep = onToggleMaintenanceStep,
            inventory = state.snapshot,
            brief = brief,
            onTogglePin = onTogglePin,
            onClearVisit = onClearVisit,
            onOpenBriefTarget = onOpenBriefTarget,
            connectionName = title,
            connected = connected,
            modifier = modifier,
        )
    }
}

/** Starts the shared read while the screen is on screen, and stops after. */
@Composable
private fun MonitorWhileVisible(viewModel: InventoryViewModel) {
    DisposableEffect(viewModel) {
        viewModel.startMonitoring()
        onDispose { viewModel.stopMonitoring() }
    }
}

/**
 * The first read has no inventory yet. Match Flutter's loading card instead
 * of flashing the empty-cluster retry action while the monitor starts.
 */
@Composable
private fun HomeLoadingCard(modifier: Modifier = Modifier) {
    val design = homeDesign()
    val compact = LocalWindowWidthClass.current == WindowWidthClass.Compact
    val inset = if (compact) 20.dp else 36.dp
    Box(
        modifier.fillMaxSize().background(design.field).padding(inset),
        contentAlignment = Alignment.TopStart,
    ) {
        Column(
            Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .clip(design.tileShape)
                .background(design.tile)
                .border(1.dp, design.hairline, design.tileShape)
                .padding(horizontal = 22.dp, vertical = 20.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                color = design.signal,
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "Getting to know your lab…",
                style = design.title.copy(fontSize = 16.sp),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Reading the nodes, VMs and LXCs visible to your sign-in.",
                style = design.body,
                color = design.inkMuted,
            )
        }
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
    val design = homeDesign()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (state.fresh) design.positive else design.inkMuted),
        )
        Spacer(Modifier.widthIn(min = 8.dp))
        Text(text, style = design.body.copy(color = design.inkMuted))
        if (state.loading) {
            Spacer(Modifier.widthIn(min = 8.dp))
            Text("· reading…", style = design.body.copy(color = design.inkMuted))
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
