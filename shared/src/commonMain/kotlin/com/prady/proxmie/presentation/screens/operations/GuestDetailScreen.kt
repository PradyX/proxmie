package com.prady.proxmie.presentation.screens.operations

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.activity.GuestActivityEntry
import com.prady.proxmie.domain.activity.GuestActivityLabels
import com.prady.proxmie.domain.activity.GuestActivityOutcome
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.clock
import com.prady.proxmie.domain.companion.label
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.monitoring.RrdTimeframe
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestActionRules
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.operations.label
import com.prady.proxmie.domain.storage.timestampLabel
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.screens.activity.GuestActivityUiState
import com.prady.proxmie.presentation.screens.activity.GuestActivityViewModel
import com.prady.proxmie.presentation.screens.brief.GuestPinsViewModel
import com.prady.proxmie.presentation.screens.inventory.HomeHairline
import com.prady.proxmie.presentation.screens.inventory.HomePanelFrame
import com.prady.proxmie.presentation.screens.inventory.HomeTrack
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.screens.inventory.bytes
import com.prady.proxmie.presentation.screens.inventory.percent
import com.prady.proxmie.presentation.screens.inventory.uptime
import com.prady.proxmie.presentation.screens.monitoring.HistoryAutoRefresh
import com.prady.proxmie.presentation.screens.monitoring.HistoryUiState
import com.prady.proxmie.presentation.screens.monitoring.RrdLiveRead
import com.prady.proxmie.presentation.screens.monitoring.HistoryViewModel
import com.prady.proxmie.presentation.screens.monitoring.RrdHistoryPanel
import com.prady.proxmie.presentation.screens.storage.BackupJobsViewModel
import com.prady.proxmie.presentation.theme.ProxmieTheme
import com.prady.proxmie.presentation.theme.homeDesign
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Instant

@Composable
fun GuestDetailScreen(
    guestKey: String,
    onBack: () -> Unit,
    onNodeClick: (String) -> Unit = {},
    onConsoleClick: (String) -> Unit = {},
    onScriptsClick: (String) -> Unit = {},
    onActivityClick: (String) -> Unit = {},
    onBackupsClick: () -> Unit = {},
    onBackupJobClick: (String) -> Unit = {},
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    actionsViewModel: GuestActionsViewModel = koinViewModel(),
    pinsViewModel: GuestPinsViewModel = koinViewModel(),
    backupsViewModel: GuestBackupsViewModel = koinViewModel(),
    backupJobsViewModel: BackupJobsViewModel = koinViewModel(),
    activityViewModel: GuestActivityViewModel = koinViewModel(),
    historyViewModel: HistoryViewModel = koinViewModel(),
    guestLiveViewModel: GuestLiveViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
) {
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val actions by actionsViewModel.uiState.collectAsStateWithLifecycle()
    val liveState by live.state.collectAsStateWithLifecycle()
    val pins by pinsViewModel.state.collectAsStateWithLifecycle()
    val backups by backupsViewModel.state.collectAsStateWithLifecycle()
    val jobs by backupJobsViewModel.state.collectAsStateWithLifecycle()
    val activity by activityViewModel.state.collectAsStateWithLifecycle()
    val history by historyViewModel.state.collectAsStateWithLifecycle()
    val guestLive by guestLiveViewModel.state.collectAsStateWithLifecycle()
    var backupsOpen by remember { mutableStateOf(false) }
    var configurationOpen by remember { mutableStateOf(false) }

    DisposableEffect(inventoryViewModel) {
        inventoryViewModel.startMonitoring()
        onDispose { inventoryViewModel.stopMonitoring() }
    }

    val guest = inventory.snapshot?.guests?.firstOrNull { it.key == guestKey }
    LaunchedEffect(guest?.key) {
        guest?.let {
            activityViewModel.load(it.node, it.id, it.name)
            historyViewModel.showGuest(GuestTarget.fromGuest(it), it.name)
        }
    }
    // A chart left open on screen must keep reading the server.
    HistoryAutoRefresh(onRefresh = historyViewModel::refreshQuietly, target = guest?.key)
    // The details page is the one place that polls: two seconds, one guest.
    // Starting keys on the guest; stopping keys on the page itself, so a
    // recomposition that swaps the target cannot cancel the new loop.
    LaunchedEffect(guest?.key) {
        guest?.let { guestLiveViewModel.start(GuestTarget.fromGuest(it)) }
    }
    DisposableEffect(Unit) {
        onDispose { guestLiveViewModel.stop() }
    }
    LaunchedEffect(guest?.connectionId) {
        pinsViewModel.bind(guest?.connectionId)
    }
    LaunchedEffect(backupsOpen) {
        if (backupsOpen) {
            backupJobsViewModel.refresh()
            guest?.let {
                backupsViewModel.bind(it, inventory.snapshot, inventory.fresh, force = true)
            }
        }
    }
    LaunchedEffect(backupsOpen, guest?.key, inventory.snapshot?.checkedAt, inventory.fresh) {
        if (backupsOpen) {
            guest?.let { backupsViewModel.bind(it, inventory.snapshot, inventory.fresh) }
        }
    }
    // Flutter refreshes the inventory when a followed task settles, so the
    // roster and header show the guest's new power state.
    LaunchedEffect(actions.operation?.phase) {
        if (actions.operation?.phase == OperationPhase.succeeded ||
            actions.operation?.phase == OperationPhase.failed
        ) {
            inventoryViewModel.refreshNow()
        }
    }

    if (guest == null) {
        GuestDetailMissing(
            loading = inventory.loading,
            onBack = onBack,
        )
        return
    }

    val snapshot = inventory.snapshot
    // GuestTarget keys include the kind segment; LiveGuest keys use a dash, so
    // the comparison goes through the same target the poller was started with.
    val guestTarget = GuestTarget.fromGuest(guest)
    val liveMetrics = guestLive.metrics
    val shownGuest = if (guestLive.targetKey == guestTarget.key && liveMetrics != null) {
        guest.copy(metrics = liveMetrics, status = guestLive.status ?: guest.status)
    } else {
        guest
    }
    GuestDetailContent(
        guest = shownGuest,
        actions = actions,
        activity = activity,
        checkedAt = guestLive.readAt ?: snapshot?.checkedAt,
        node = snapshot?.nodes?.firstOrNull { it.name == guest.node },
        guestCount = snapshot?.guests?.count { it.node == guest.node } ?: 0,
        onBack = onBack,
        onNodeClick = onNodeClick,
        onConsoleClick = { onConsoleClick(guestKey) },
        onConfigurationClick = { configurationOpen = true },
        onScriptsClick = { onScriptsClick(guestKey) },
        onActivityClick = { onActivityClick(guestKey) },
        onOpenBackups = { backupsOpen = true },
        pinned = guest.key in pins.pins,
        onTogglePin = { pinsViewModel.toggle(guest.connectionId, guest.routeId) },
        fresh = inventory.fresh,
        live = guestLive.live && guestLive.targetKey == guestTarget.key,
        liveFailure = guestLive.failure.takeIf { guestLive.targetKey == guestTarget.key },
        liveReadAt = guestLive.readAt.takeIf { guestLive.targetKey == guestTarget.key },
        hasPower = GuestActionRules.powerGranted(liveState.verification, guest.id),
        onAction = { actionsViewModel.requestAction(shownGuest, it, inventory.fresh) },
        onConfirm = actionsViewModel::confirm,
        onDismissPreparation = actionsViewModel::dismissPreparation,
        onDismissReceipt = actionsViewModel::dismissReceipt,
        history = history,
        // The charts' right edge is the same two-second read as the Usage panel.
        historyLive = if (guestLive.live && guestLive.targetKey == guestTarget.key) {
            RrdLiveRead(cpu = shownGuest.metrics.cpu, memory = shownGuest.metrics.memoryFraction)
        } else {
            null
        },
        onSelectHistoryTimeframe = historyViewModel::selectTimeframe,
        onRetryHistory = historyViewModel::refresh,
    )
    if (configurationOpen) {
        GuestConfigurationDialog(
            guestKey = guestKey,
            onDismiss = { configurationOpen = false },
            inventoryViewModel = inventoryViewModel,
        )
    }
    if (backupsOpen) {
        GuestBackupsDialog(
            guestId = guest.id,
            fresh = inventory.fresh,
            backups = backups,
            jobs = jobs,
            onRefresh = backupsViewModel::refresh,
            onSnapshots = { onScriptsClick(guestKey) },
            onReviewJob = onBackupJobClick,
            onAllJobs = onBackupsClick,
            onDismiss = { backupsOpen = false },
        )
    }
}

@Composable
fun GuestDetailContent(
    guest: LiveGuest,
    actions: GuestActionsUiState,
    activity: GuestActivityUiState = GuestActivityUiState(),
    live: Boolean = false,
    /** Set once the two-second read stops answering; the page must say so. */
    liveFailure: String? = null,
    liveReadAt: Instant? = null,
    history: HistoryUiState = HistoryUiState(),
    historyLive: RrdLiveRead? = null,
    onSelectHistoryTimeframe: (RrdTimeframe) -> Unit = {},
    onRetryHistory: () -> Unit = {},
    fresh: Boolean = true,
    hasPower: Boolean = true,
    checkedAt: Instant? = null,
    node: LiveNode? = null,
    guestCount: Int = 0,
    onBack: () -> Unit = {},
    onNodeClick: (String) -> Unit = {},
    onConsoleClick: () -> Unit = {},
    onConfigurationClick: () -> Unit = {},
    onScriptsClick: () -> Unit = {},
    onActivityClick: () -> Unit = {},
    onOpenBackups: () -> Unit = {},
    pinned: Boolean = false,
    onTogglePin: () -> Unit = {},
    onAction: (GuestAction) -> Unit,
    onConfirm: () -> Unit,
    onDismissPreparation: () -> Unit,
    onDismissReceipt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    BoxWithConstraints(modifier.fillMaxSize().background(design.field)) {
        val wide = maxWidth >= 980.dp
        val horizontal = if (maxWidth < 600.dp) 16.dp else 40.dp
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 1180.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = horizontal, end = horizontal, top = 28.dp, bottom = 40.dp),
        ) {
            GuestBackLink(onBack = onBack)
            Spacer(Modifier.height(27.dp))
            if (design.isRack) {
                HomePanelFrame(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        top = 14.dp,
                        end = 16.dp,
                        bottom = 15.dp,
                    ),
                ) {
                    GuestHeader(
                        guest = guest,
                        fresh = fresh,
                        checkedAt = checkedAt,
                        pinned = pinned,
                        actions = actions,
                        hasPower = hasPower,
                        onTogglePin = onTogglePin,
                        onAction = onAction,
                        onNodeClick = onNodeClick,
                        wide = wide,
                    )
                }
            } else {
                GuestHeader(
                    guest = guest,
                    fresh = fresh,
                    checkedAt = checkedAt,
                    pinned = pinned,
                    actions = actions,
                    hasPower = hasPower,
                    onTogglePin = onTogglePin,
                    onAction = onAction,
                    onNodeClick = onNodeClick,
                    wide = wide,
                )
            }
            Spacer(Modifier.height(if (wide) 20.dp else 14.dp))
            UsagePanel(
                guest = guest,
                checkedAt = checkedAt,
                live = live,
                liveFailure = liveFailure,
                liveReadAt = liveReadAt,
            )
            Spacer(Modifier.height(12.dp))
            RrdHistoryPanel(
                state = history,
                onSelectTimeframe = onSelectHistoryTimeframe,
                onRetry = onRetryHistory,
                live = historyLive,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            if (wide) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        Modifier.weight(3f),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        NetworkPanel(guest = guest)
                        ConsolePanel(guest = guest, fresh = fresh, onConsoleClick = onConsoleClick)
                        ActivityPanel(
                            guest = guest,
                            actions = actions,
                            activity = activity,
                            fresh = fresh,
                            hasPower = hasPower,
                            onActivityClick = onActivityClick,
                            onDismissReceipt = onDismissReceipt,
                        )
                        GuestBackupsSection(
                            onOpen = onOpenBackups,
                            onSnapshots = onScriptsClick,
                        )
                    }
                    Column(
                        Modifier.weight(2f),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ConfigurationPanel(
                            guest = guest,
                            onConfigurationClick = onConfigurationClick,
                        )
                        NodePanel(node = node, guestCount = guestCount, nodeName = guest.node)
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    NetworkPanel(guest = guest)
                    ConsolePanel(guest = guest, fresh = fresh, onConsoleClick = onConsoleClick)
                    ActivityPanel(
                        guest = guest,
                        actions = actions,
                        activity = activity,
                        fresh = fresh,
                        hasPower = hasPower,
                        onActivityClick = onActivityClick,
                        onDismissReceipt = onDismissReceipt,
                    )
                    ConfigurationPanel(
                        guest = guest,
                        onConfigurationClick = onConfigurationClick,
                    )
                    NodePanel(node = node, guestCount = guestCount, nodeName = guest.node)
                    GuestBackupsSection(
                        onOpen = onOpenBackups,
                        onSnapshots = onScriptsClick,
                    )
                }
            }
        }
    }

    actions.prepared?.let { prepared ->
        GuestActionConfirmationDialog(
            prepared = prepared,
            onConfirm = onConfirm,
            onDismiss = onDismissPreparation,
        )
    }
}

@Composable
private fun GuestDetailMissing(loading: Boolean, onBack: () -> Unit) {
    val design = homeDesign()
    BoxWithConstraints(Modifier.fillMaxSize().background(design.field)) {
        val horizontal = if (maxWidth < 600.dp) 16.dp else 40.dp
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 1180.dp)
                .fillMaxWidth()
                .padding(horizontal = horizontal, vertical = 28.dp),
        ) {
            GuestBackLink(onBack = onBack)
            Spacer(Modifier.height(24.dp))
            Text(
                if (loading) "Reading this guest…" else {
                    "This guest is no longer in the cluster. Go back and refresh."
                },
                style = design.body.copy(color = design.inkMuted),
            )
        }
    }
}

@Composable
private fun GuestBackLink(onBack: () -> Unit) {
    val design = homeDesign()
    val tint = design.signal
    Row(
        Modifier
            .clip(design.controlShape)
            .clickable(onClick = onBack)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GuestGlyphIcon(GuestGlyph.arrowLeft, tint = tint, size = 17.dp)
        Spacer(Modifier.width(9.dp))
        Text(
            "Back",
            style = design.body.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.Normal,
                color = tint,
            ),
        )
    }
}

@Composable
private fun GuestHeader(
    guest: LiveGuest,
    fresh: Boolean,
    checkedAt: Instant?,
    pinned: Boolean,
    actions: GuestActionsUiState,
    hasPower: Boolean,
    onTogglePin: () -> Unit,
    onAction: (GuestAction) -> Unit,
    onNodeClick: (String) -> Unit,
    wide: Boolean,
) {
    if (wide) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            GuestIdentity(
                guest = guest,
                fresh = fresh,
                checkedAt = checkedAt,
                pinned = pinned,
                onTogglePin = onTogglePin,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(18.dp))
            GuestHeaderActions(
                guest = guest,
                actions = actions,
                fresh = fresh,
                hasPower = hasPower,
                onAction = onAction,
                modifier = Modifier.widthIn(max = 460.dp),
                onNodeClick = onNodeClick,
            )
        }
    } else {
        Column(Modifier.fillMaxWidth()) {
            GuestIdentity(
                guest = guest,
                fresh = fresh,
                checkedAt = checkedAt,
                pinned = pinned,
                onTogglePin = onTogglePin,
            )
            Spacer(Modifier.height(12.dp))
            GuestHeaderActions(
                guest = guest,
                actions = actions,
                fresh = fresh,
                hasPower = hasPower,
                onAction = onAction,
                modifier = Modifier.fillMaxWidth(),
                onNodeClick = onNodeClick,
            )
        }
    }
}

@Composable
private fun GuestIdentity(
    guest: LiveGuest,
    fresh: Boolean,
    checkedAt: Instant?,
    pinned: Boolean,
    onTogglePin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    val nameStyle = design.display.copy(
        fontSize = if (design.isRack) 30.sp else 44.sp,
        lineHeight = if (design.isRack) 32.sp else 44.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = if (design.isRack) (-.6).sp else (-1.8).sp,
    )
    Column(modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 420.dp) {
                Column {
                    Text(
                        guest.name,
                        style = nameStyle,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GuestStateChip(guest = guest, fresh = fresh)
                        Spacer(Modifier.width(10.dp))
                        GuestPinButton(pinned = pinned, onTogglePin = onTogglePin)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        guest.name,
                        style = nameStyle,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(12.dp))
                    GuestStateChip(guest = guest, fresh = fresh)
                    Spacer(Modifier.width(10.dp))
                    GuestPinButton(pinned = pinned, onTogglePin = onTogglePin)
                }
            }
        }
        Spacer(Modifier.height(9.dp))
        GuestMeta(guest = guest, checkedAt = checkedAt)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuestMeta(guest: LiveGuest, checkedAt: Instant?) {
    val design = homeDesign()
    val meta = if (design.isRack) {
        design.mono.copy(fontSize = 10.5.sp)
    } else {
        design.body.copy(fontSize = 12.5.sp, color = design.inkMuted)
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("${guest.kind.shortLabel} ${guest.id}", style = meta)
        Text(guest.node, style = meta)
        guest.pool?.let { pool ->
            Text("pool $pool", style = meta)
        }
        guest.tags.forEach { tag ->
            val shape = RoundedCornerShape(if (design.isRack) 2.dp else 999.dp)
            Box(
                Modifier
                    .clip(shape)
                    .background(if (design.isRack) Color.Transparent else design.tileMuted)
                    .then(
                        if (design.isRack) Modifier.border(1.dp, design.hairline, shape)
                        else Modifier,
                    )
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    tag,
                    style = design.mono.copy(
                        fontSize = if (design.isRack) 9.5.sp else 10.5.sp,
                        color = design.inkMuted,
                    ),
                )
            }
        }
        if (design.isRack && checkedAt != null) {
            Text("read ${clock(checkedAt)}", style = meta)
        }
    }
}

@Composable
private fun GuestStateChip(guest: LiveGuest, fresh: Boolean) {
    val design = homeDesign()
    val warning = !fresh || (!guest.template && guest.status == GuestStatus.unknown)
    val raw = if (guest.template) "template" else guest.status.name
    val label = if (fresh) raw else "Last-known $raw"
    val colour = when {
        !fresh || warning || guest.template -> design.inkMuted
        guest.status == GuestStatus.running -> design.positive
        guest.status == GuestStatus.stopped -> design.negative
        else -> design.warning
    }
    val shape = RoundedCornerShape(if (design.isRack) 3.dp else 999.dp)
    Row(
        Modifier
            .clip(shape)
            .background(if (design.isRack) Color.Transparent else colour.copy(alpha = .1f))
            .then(
                if (design.isRack) Modifier.border(1.dp, colour.copy(alpha = .3f), shape)
                else Modifier,
            )
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(colour))
        Spacer(Modifier.width(6.dp))
        Text(
            if (design.isRack) label.uppercase() else label.replaceFirstChar { it.uppercase() },
            style = design.label.copy(
                fontSize = if (design.isRack) 8.5.sp else 10.5.sp,
                letterSpacing = if (design.isRack) 1.sp else .2.sp,
                color = colour,
            ),
        )
    }
}

@Composable
private fun GuestPinButton(pinned: Boolean, onTogglePin: () -> Unit) {
    val design = homeDesign()
    val colour = if (pinned) design.signal else design.inkMuted
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .then(
                if (design.isRack) Modifier
                else Modifier.border(1.dp, design.hairline, CircleShape),
            )
            .clickable(onClick = onTogglePin)
            .semantics {
                contentDescription = if (pinned) {
                    "Unpin from your Home brief"
                } else {
                    "Pin to your Home brief"
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        GuestGlyphIcon(GuestGlyph.pin, tint = colour, size = 17.dp)
    }
}

@Composable
private fun GuestHeaderActions(
    guest: LiveGuest,
    actions: GuestActionsUiState,
    fresh: Boolean,
    hasPower: Boolean,
    onAction: (GuestAction) -> Unit,
    onNodeClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val blocked = actions.busy || actions.blocks
    val visible = GuestAction.entries.filter { action ->
        if (guest.status == GuestStatus.running) action != GuestAction.start
        else action == GuestAction.start
    }
    Column(
        modifier,
        horizontalAlignment = Alignment.End,
    ) {
        // Flutter's header puts its node link above the power buttons.
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            GuestTextAction("Explore its node", onClick = { onNodeClick(guest.node) })
        }
        Spacer(Modifier.height(4.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            visible.forEach { action ->
                val availability = GuestActionRules.availability(
                    guest = guest,
                    action = action,
                    fresh = fresh,
                    hasPower = hasPower,
                    busy = actions.busy,
                    blocked = actions.blocks,
                )
                val spinner = actions.inFlightFor(GuestTarget.fromGuest(guest).key) &&
                    (actions.pendingAction == action || actions.operation?.action == action)
                GuestDetailButton(
                    label = when (action) {
                        GuestAction.start -> "Start"
                        GuestAction.shutdown -> "Shut down"
                        GuestAction.reboot -> "Reboot"
                    },
                    onClick = { onAction(action) },
                    filled = action == GuestAction.start,
                    enabled = availability.enabled && !blocked,
                    loading = spinner,
                    leading = when (action) {
                        GuestAction.start -> GuestGlyph.play
                        GuestAction.shutdown -> GuestGlyph.power
                        GuestAction.reboot -> GuestGlyph.restart
                    },
                    modifier = Modifier.semantics {
                        contentDescription = availability.hint
                    },
                )
            }
        }
    }
}

@Composable
private fun UsagePanel(
    guest: LiveGuest,
    checkedAt: Instant?,
    live: Boolean = false,
    liveFailure: String? = null,
    liveReadAt: Instant? = null,
) {
    val design = homeDesign()
    val metrics = guest.metrics
    val cpus = metrics.cpus
    val memory = metrics.memory
    val maxMemory = metrics.maxMemory
    val disk = metrics.disk
    val capacity = metrics.maxDisk
    val diskFraction = if (disk != null && capacity != null && capacity != 0L) {
        disk.toDouble() / capacity
    } else {
        null
    }
    GuestDetailPanel(
        title = if (design.isRack) null else "Usage",
        meta = when {
            design.isRack -> null
            live -> "Live · 2 s"
            liveFailure != null -> "Live stopped"
            else -> checkedAt?.let { "Read ${clock(it)}" }
        },
    ) {
        // A frozen page must never pass for a live one: the stopped read says so
        // in both themes, including the one whose header has no meta slot.
        if (liveFailure != null) {
            Text(
                buildString {
                    append("The 2-second live read stopped")
                    liveReadAt?.let { append(" at ${clock(it)} UTC") }
                    append("; the numbers below are not updating. ")
                    append(liveFailure)
                },
                style = design.body.copy(
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.error,
                ),
            )
            Spacer(Modifier.height(12.dp))
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val two = maxWidth >= 330.dp
            val cellPadding = if (two) 14.dp else 0.dp
            if (two) {
                Column {
                Row(Modifier.fillMaxWidth()) {
                    Box(Modifier.weight(1f).padding(horizontal = cellPadding)) {
                        UsageMetric(
                            label = "CPU use",
                            value = metrics.cpu?.let { decimal(it * 100) } ?: "Unavailable",
                            suffix = if (metrics.cpu == null) null else "%",
                            caption = when (cpus) {
                                null -> "CPU count unavailable"
                                1L -> "1 configured CPU"
                                else -> "$cpus configured CPUs"
                            },
                            fraction = metrics.cpu,
                        )
                    }
                    Spacer(Modifier.width(20.dp))
                    Box(Modifier.weight(1f).padding(horizontal = cellPadding)) {
                        UsageMetric(
                            label = "Memory",
                            value = memory?.let(::bytes) ?: "Unavailable",
                            suffix = maxMemory?.let { "of ${bytes(it)}" },
                            caption = metrics.memoryFraction?.let {
                                "${(it * 100).roundToInt()}% allocated"
                            } ?: "Server-reported use and capacity",
                            fraction = metrics.memoryFraction,
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth()) {
                    Box(Modifier.weight(1f).padding(horizontal = cellPadding)) {
                        UsageMetric(
                            label = "Root disk",
                            value = when {
                                disk != null -> bytes(disk)
                                capacity != null -> bytes(capacity)
                                else -> "Unavailable"
                            },
                            suffix = when {
                                disk != null && capacity != null -> "of ${bytes(capacity)}"
                                capacity != null -> "capacity"
                                else -> null
                            },
                            caption = "Root image only",
                            fraction = diskFraction,
                        )
                    }
                    Spacer(Modifier.width(20.dp))
                    Box(Modifier.weight(1f).padding(horizontal = cellPadding)) {
                        UsageMetric(
                            label = "Uptime",
                            value = uptime(metrics.uptime),
                            caption = "Since start",
                        )
                    }
                }
                }
            } else {
                Column {
                    UsageMetric(
                        label = "CPU use",
                        value = metrics.cpu?.let { decimal(it * 100) } ?: "Unavailable",
                        suffix = if (metrics.cpu == null) null else "%",
                        caption = when (cpus) {
                            null -> "CPU count unavailable"
                            1L -> "1 configured CPU"
                            else -> "$cpus configured CPUs"
                        },
                        fraction = metrics.cpu,
                    )
                    Spacer(Modifier.height(18.dp))
                    UsageMetric(
                        label = "Memory",
                        value = memory?.let(::bytes) ?: "Unavailable",
                        suffix = maxMemory?.let { "of ${bytes(it)}" },
                        caption = metrics.memoryFraction?.let {
                            "${(it * 100).roundToInt()}% allocated"
                        } ?: "Server-reported use and capacity",
                        fraction = metrics.memoryFraction,
                    )
                    Spacer(Modifier.height(18.dp))
                    UsageMetric(
                        label = "Root disk",
                        value = if (disk != null) bytes(disk) else bytes(capacity),
                        suffix = when {
                            disk != null && capacity != null -> "of ${bytes(capacity)}"
                            capacity != null -> "capacity"
                            else -> null
                        },
                        caption = "Root image only",
                        fraction = diskFraction,
                    )
                    Spacer(Modifier.height(18.dp))
                    UsageMetric(
                        label = "Uptime",
                        value = uptime(metrics.uptime),
                        caption = "Since start",
                    )
                }
            }
        }
    }
}

@Composable
private fun UsageMetric(
    label: String,
    value: String,
    caption: String,
    suffix: String? = null,
    fraction: Double? = null,
) {
    val design = homeDesign()
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = design.label.copy(fontSize = 9.5.sp), maxLines = 1)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value,
                style = design.numeral.copy(fontSize = 32.sp, fontWeight = FontWeight.Normal),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (suffix != null) {
                Spacer(Modifier.width(4.dp))
                Text(
                    suffix,
                    style = design.unit.copy(fontSize = 11.sp),
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (fraction != null) {
            Box(
                Modifier.semantics {
                    contentDescription = "$label ${(fraction * 100).roundToInt()} percent"
                },
            ) {
                HomeTrack(fraction, height = 4.dp)
            }
        } else {
            HomeHairline()
        }
        Spacer(Modifier.height(7.dp))
        Text(
            caption,
            style = design.body.copy(
                fontSize = 11.sp,
                lineHeight = 14.3.sp,
                color = design.inkMuted,
            ),
        )
    }
}

@Composable
private fun NetworkPanel(guest: LiveGuest) {
    val metrics = guest.metrics
    GuestDetailPanel(title = "Network & disk activity", meta = "Totals since start") {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = when {
                maxWidth >= 620.dp -> 4
                maxWidth >= 280.dp -> 2
                else -> 1
            }
            val cells = listOf(
                "Network received" to metrics.netIn,
                "Network sent" to metrics.netOut,
                "Disk read" to metrics.diskRead,
                "Disk written" to metrics.diskWrite,
            )
            Column {
                cells.chunked(columns).forEachIndexed { rowIndex, row ->
                    if (rowIndex > 0) Spacer(Modifier.height(if (columns == 1) 14.dp else 18.dp))
                    Row(Modifier.fillMaxWidth()) {
                        row.forEachIndexed { index, (label, value) ->
                            if (index > 0) Spacer(Modifier.width(if (columns == 1) 0.dp else 18.dp))
                            Box(
                                Modifier.weight(1f).padding(
                                    horizontal = if (columns == 1) 0.dp else 14.dp,
                                ),
                            ) {
                                IoReadout(label = label, value = bytes(value))
                            }
                        }
                        repeat(columns - row.size) {
                            if (row.isNotEmpty()) Spacer(Modifier.width(18.dp))
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IoReadout(label: String, value: String) {
    val design = homeDesign()
    Column {
        Text(label, style = design.label.copy(fontSize = 9.5.sp), maxLines = 1)
        Spacer(Modifier.height(5.dp))
        Text(
            value,
            style = design.numeral.copy(fontSize = 20.sp, fontWeight = FontWeight.Normal),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ConsolePanel(guest: LiveGuest, fresh: Boolean, onConsoleClick: () -> Unit) {
    val design = homeDesign()
    val terminal = guest.kind == GuestKind.container
    val running = guest.status == GuestStatus.running
    val canOpen = running && !guest.template && fresh
    val hint = when {
        guest.template -> "Templates have no console session."
        !running -> "Start it first; opening a console never starts a guest."
        !fresh -> "Refresh the inventory first; the target and status are rechecked when you open it."
        else -> null
    }
    GuestDetailPanel(
        title = "Consoles",
        meta = if (terminal) "Terminal" else "Graphical",
    ) {
        Text(
            if (terminal) {
                "A shell on this LXC, rechecked when you open it."
            } else {
                "A graphical session on this VM, rechecked when you open it."
            },
            style = design.body.copy(color = design.inkMuted),
        )
        Spacer(Modifier.height(12.dp))
        GuestDetailButton(
            label = if (terminal) "Open terminal" else "Graphical console",
            onClick = onConsoleClick,
            filled = true,
            enabled = canOpen,
            leading = GuestGlyph.console,
            modifier = Modifier.semantics {
                contentDescription = if (terminal) "Open terminal" else "Graphical console"
            },
        )
        if (hint != null) {
            Spacer(Modifier.height(10.dp))
            Text(hint, style = design.body.copy(color = design.inkMuted))
        }
    }
}

@Composable
private fun ActivityPanel(
    guest: LiveGuest,
    actions: GuestActionsUiState,
    activity: GuestActivityUiState,
    fresh: Boolean,
    hasPower: Boolean,
    onActivityClick: () -> Unit,
    onDismissReceipt: () -> Unit,
) {
    val design = homeDesign()
    val issue = GuestActionRules.detailIssue(guest, fresh, hasPower)
    val blocked = actions.busy || actions.blocks
    GuestDetailPanel(title = "Activity", meta = "Read-only") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Recent server tasks. Read-only; nothing is fetched in the background.",
                style = design.body.copy(color = design.inkMuted),
            )
            issue?.let {
                Text(it, style = design.body.copy(color = design.inkMuted))
            }
            if (blocked) {
                Text(
                    "Wait for the current check or review Activity.",
                    style = design.body.copy(color = design.inkMuted),
                )
            }
            actions.failure?.let { message ->
                Text(
                    message,
                    style = design.body.copy(fontSize = 12.5.sp, color = design.negative),
                )
            }
            actions.operation?.let { operation ->
                GuestOperationReceipt(operation, onDismiss = onDismissReceipt)
            }

            when {
                activity.entries.isNotEmpty() -> {
                    HomeHairline()
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        activity.entries.take(3).forEach { entry ->
                            ActivityPreviewRow(entry)
                        }
                    }
                    if (activity.entries.size > 3) {
                        Text(
                            "Showing the latest 3 of ${activity.entries.size} loaded tasks.",
                            style = design.mono,
                        )
                    }
                }
                activity.loading -> Text(
                    "Reading recent tasks…",
                    style = design.body.copy(color = design.inkMuted),
                )
                activity.failure != null -> Text(
                    "${activity.failure.title} Open activity for details.",
                    style = design.body.copy(color = design.negative),
                )
                else -> Text(
                    activity.emptyMessage ?: "No recent tasks were returned for this guest.",
                    style = design.body.copy(color = design.inkMuted),
                )
            }

            GuestDetailButton(
                label = "Open activity",
                onClick = onActivityClick,
                leading = GuestGlyph.activity,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ActivityPreviewRow(entry: GuestActivityEntry) {
    val design = homeDesign()
    val outcomeColor = when (entry.outcome) {
        GuestActivityOutcome.running -> design.warning
        GuestActivityOutcome.succeeded -> design.positive
        GuestActivityOutcome.warning -> design.warning
        GuestActivityOutcome.failed -> design.negative
        GuestActivityOutcome.unknown -> design.inkMuted
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = 6.dp)
                .size(6.dp)
                .clip(CircleShape)
                .background(outcomeColor),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    entry.taskTypeLabel,
                    style = design.body.copy(fontWeight = FontWeight.Medium),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    entry.outcomeLabel,
                    style = design.label.copy(color = outcomeColor),
                )
            }
            Text(
                "${timestampLabel(entry.startedAt.toEpochMilliseconds() / 1000)} · " +
                    GuestActivityLabels.duration(entry.duration),
                style = design.mono,
            )
        }
    }
}

@Composable
private fun ConfigurationPanel(guest: LiveGuest, onConfigurationClick: () -> Unit) {
    val facts = buildList {
        add("Type and ID" to "${guest.kind.label} ${guest.id}")
        add("Node" to guest.node)
        guest.pool?.let { add("Pool" to it) }
        if (guest.tags.isNotEmpty()) add("Tags" to guest.tags.joinToString(", "))
        guest.lock?.let { add("Server lock" to it) }
    }
    GuestDetailPanel(
        title = "Configuration",
        meta = if (guest.lock == null) null else "Server lock",
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = when {
                maxWidth >= 620.dp -> 3
                maxWidth >= 400.dp -> 2
                else -> 1
            }
            Column {
                facts.chunked(columns).forEachIndexed { rowIndex, row ->
                    if (rowIndex > 0) Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth()) {
                        row.forEachIndexed { index, (label, value) ->
                            if (index > 0) Spacer(Modifier.width(if (columns == 1) 0.dp else 16.dp))
                            Box(
                                Modifier.weight(1f).padding(
                                    horizontal = if (columns == 1) 0.dp else 14.dp,
                                ),
                            ) {
                                FactCell(label = label, value = value)
                            }
                        }
                        repeat(columns - row.size) {
                            if (row.isNotEmpty()) Spacer(Modifier.width(16.dp))
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        GuestDetailButton(
            label = "Edit configuration",
            onClick = onConfigurationClick,
            leading = GuestGlyph.edit,
        )
    }
}

@Composable
private fun FactCell(label: String, value: String) {
    val design = homeDesign()
    Column {
        Text(label, style = design.label.copy(fontSize = 9.5.sp), maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Text(
            value,
            style = design.body.copy(
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = design.ink,
            ),
        )
    }
}

@Composable
private fun NodePanel(node: LiveNode?, guestCount: Int, nodeName: String) {
    val design = homeDesign()
    GuestDetailPanel(title = "Node") {
        if (node == null) {
            Text(
                "This node is not visible in the current inventory.",
                style = design.body.copy(color = design.inkMuted),
            )
        } else {
            val colour = when (node.status) {
                NodeStatus.online -> design.positive
                NodeStatus.offline -> design.negative
                NodeStatus.unknown -> design.warning
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(colour))
                Spacer(Modifier.width(8.dp))
                Text(
                    nodeName,
                    style = design.title.copy(fontSize = 17.sp, fontWeight = FontWeight.Normal),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    node.status.name,
                    style = design.mono.copy(fontSize = 9.5.sp, color = colour),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row {
                NodeValue("VMs & LXCs", "$guestCount", Modifier.weight(1f))
                NodeValue("Load", percent(node.metrics.cpu), Modifier.weight(1f))
                NodeValue(
                    "Memory",
                    node.metrics.memoryFraction?.let { "${(it * 100).roundToInt()}%" }
                        ?: "Unavailable",
                    Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun NodeValue(label: String, value: String, modifier: Modifier = Modifier) {
    val design = homeDesign()
    Column(modifier) {
        Text(
            label.uppercase(),
            style = design.label.copy(fontSize = 8.5.sp, color = design.inkMuted),
        )
        Spacer(Modifier.height(4.dp))
        Text(value, style = design.mono.copy(fontSize = 11.sp, color = design.ink))
    }
}

@Composable
internal fun GuestDetailPanel(
    title: String? = null,
    meta: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val design = homeDesign()
    val shape = design.tileShape
    val padding = if (design.isRack) {
        PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp)
    } else {
        PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 18.dp)
    }
    Column(
        modifier
            .clip(shape)
            .background(design.tile)
            .then(
                if (design.isRack) {
                    Modifier
                } else {
                    Modifier.border(1.dp, design.hairline.copy(alpha = .7f), shape)
                },
            )
            .padding(padding),
    ) {
        if (title != null || meta != null) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (title != null) {
                    Text(
                        if (design.isRack) title.uppercase() else title,
                        style = design.title.copy(fontWeight = FontWeight.Normal),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (meta != null) {
                    Text(
                        if (design.isRack) meta.uppercase() else meta,
                        style = design.label,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(if (design.isRack) 10.dp else 16.dp))
        }
        content()
    }
}

@Composable
internal fun GuestDetailButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
    leading: GuestGlyph? = null,
) {
    val design = homeDesign()
    val content: @Composable () -> Unit = {
        Row(
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) {
                CircularProgressIndicator(
                    Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = if (filled) design.onSignal else design.signal,
                )
            } else if (leading != null) {
                GuestGlyphIcon(
                    leading,
                    tint = LocalContentColor.current,
                    size = 16.dp,
                )
            }
            Text(
                label,
                style = design.body.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Normal,
                    color = LocalContentColor.current,
                ),
                maxLines = 1,
            )
        }
    }
    if (filled) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = design.controlShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = design.signal,
                contentColor = design.onSignal,
                disabledContainerColor = design.track,
                disabledContentColor = design.inkMuted,
            ),
            contentPadding = PaddingValues(horizontal = 18.dp),
            modifier = modifier.height(52.dp),
        ) {
            content()
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = design.controlShape,
            border = BorderStroke(
                1.dp,
                if (enabled) design.hairline else design.hairline.copy(alpha = .55f),
            ),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = design.signal,
                disabledContentColor = design.inkMuted,
            ),
            contentPadding = PaddingValues(horizontal = 18.dp),
            modifier = modifier.height(52.dp),
        ) {
            content()
        }
    }
}

@Composable
internal fun GuestTextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    Text(
        label,
        style = design.body.copy(
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Normal,
            color = design.signal,
        ),
        modifier = modifier
            .clip(design.controlShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

internal enum class GuestGlyph(val paths: List<String>, val filled: Boolean = false) {
    arrowLeft(listOf("m12 19-7-7 7-7", "M19 12H5")),
    pin(
        listOf(
            "M12 17v5",
            "M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V16a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V7a1 1 0 0 1 1-1 2 2 0 0 0 0-4H8a2 2 0 0 0 0 4 1 1 0 0 1 1 1z",
        ),
    ),
    power(listOf("M12 2v10", "M18.4 6.6a9 9 0 1 1-12.77.04")),
    restart(
        listOf(
            "M12 5V1L7 6l5 5V7c3.31 0 6 2.69 6 6s-2.69 6-6 6-6-2.69-6-6H4c0 4.42 " +
                "3.58 8 8 8s8-3.58 8-8-3.58-8-8-8z",
        ),
        filled = true,
    ),
    play(listOf("M8 5v14l11-7z"), filled = true),
    stop(
        listOf("M7 5h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z"),
        filled = true,
    ),
    console(listOf("M8 21h8", "M12 17v4", "M3 4h18v13H3z")),
    activity(listOf("M3 12h4l3 8 4-16 3 8h4")),
    edit(listOf("M17 3a2.85 2.83 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z")),
    plus(listOf("M12 5v14", "M5 12h14")),
    trash(
        listOf(
            "M3 6h18",
            "M10 6V4h4v2",
            "M19 6l-.9 14H5.9L5 6",
            "M10 11v5",
            "M14 11v5",
        ),
    ),
    search(listOf("M11 4.5a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13Z", "m15.8 15.8 4.2 4.2")),
    chevronRight(listOf("m9 18 6-6-6-6")),
    arrowUp(listOf("M12 19V5", "m5 12 7-7 7 7")),
    arrowDown(listOf("M12 5v14", "m19 12-7 7-7-7")),
    archive(
        listOf(
            "M3 6h18",
            "M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6",
            "M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2",
            "M10 11h4",
        ),
    ),
    download(listOf("M12 3v12", "m7 10 5 5 5-5", "M5 21h14")),
    upload(listOf("M12 21V9", "m7 14 5-5 5 5", "M5 3h14")),
    disk(listOf("M3 5h18v14H3z", "M7 5v14")),
}

@Composable
internal fun GuestGlyphIcon(
    glyph: GuestGlyph,
    tint: Color,
    size: androidx.compose.ui.unit.Dp,
) {
    val parsed = remember(glyph) {
        glyph.paths.map { PathParser().parsePathString(it).toPath() }
    }
    Canvas(Modifier.size(size)) {
        val factor = this.size.minDimension / 24f
        val stroke = Stroke(
            width = 2f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        scale(factor, factor, pivot = Offset.Zero) {
            parsed.forEach { path ->
                if (glyph.filled) drawPath(path, tint)
                else drawPath(path, tint, style = stroke)
            }
        }
    }
}

private fun decimal(value: Double): String {
    val scaled = (value * 10).roundToLong()
    val whole = scaled / 10
    val fraction = abs(scaled % 10)
    return "$whole.$fraction"
}

@FormFactorPreviews
@Composable
private fun GuestDetailPreview() {
    ProxmieTheme {
        GuestDetailContent(
            guest = LiveGuest(
                connectionId = "server-preview",
                id = 100,
                kind = GuestKind.vm,
                node = "pve1",
                name = "web",
                status = GuestStatus.running,
                template = false,
                metrics = com.prady.proxmie.domain.inventory.ResourceMetrics(cpu = 0.12),
            ),
            actions = GuestActionsUiState(),
            onAction = {},
            onConfirm = {},
            onDismissPreparation = {},
            onDismissReceipt = {},
        )
    }
}
