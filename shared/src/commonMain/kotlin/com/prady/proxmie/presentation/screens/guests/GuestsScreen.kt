package com.prady.proxmie.presentation.screens.guests

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.domain.inventory.GuestRosterFilter
import com.prady.proxmie.domain.inventory.GuestStateFilter
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.SavedGuestFilter
import com.prady.proxmie.domain.inventory.applyRosterFilter
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestActionRules
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.adaptive.LocalWindowWidthClass
import com.prady.proxmie.presentation.adaptive.WindowWidthClass
import com.prady.proxmie.presentation.screens.inventory.FreshnessBanner
import com.prady.proxmie.presentation.screens.inventory.HomeHairline
import com.prady.proxmie.presentation.screens.inventory.HomePanelFrame
import com.prady.proxmie.presentation.screens.inventory.HomeTrack
import com.prady.proxmie.presentation.screens.inventory.InventoryUiState
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.screens.inventory.bytes
import com.prady.proxmie.presentation.screens.inventory.memory
import com.prady.proxmie.presentation.screens.inventory.percent
import com.prady.proxmie.presentation.screens.inventory.uptime
import com.prady.proxmie.presentation.screens.operations.GuestActionConfirmationDialog
import com.prady.proxmie.presentation.screens.operations.GuestActionsUiState
import com.prady.proxmie.presentation.screens.operations.GuestActionsViewModel
import com.prady.proxmie.presentation.screens.operations.GuestOperationReceipt
import com.prady.proxmie.presentation.theme.ProxmieTheme
import com.prady.proxmie.presentation.theme.homeDesign
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * VMs & LXCs: the whole roster in the reference's Bento framing. The filter
 * panel and roster stay one surface, every row carries its state and current
 * metrics, and the existing search, saved presets and create route remain.
 */
@Composable
fun GuestsScreen(
    onGuestClick: (LiveGuest) -> Unit,
    onCreateGuest: () -> Unit,
    onActivity: () -> Unit,
    onReuseTemplate: () -> Unit,
    viewModel: InventoryViewModel = koinViewModel(),
    filtersViewModel: GuestFiltersViewModel = koinViewModel(),
    actionsViewModel: GuestActionsViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val saved by filtersViewModel.state.collectAsStateWithLifecycle()
    val actions by actionsViewModel.uiState.collectAsStateWithLifecycle()
    val connection by live.state.collectAsStateWithLifecycle()
    DisposableEffect(viewModel) {
        viewModel.startMonitoring()
        onDispose { viewModel.stopMonitoring() }
    }
    var filter by remember { mutableStateOf(GuestRosterFilter()) }

    LaunchedEffect(connection.saved?.id) {
        filtersViewModel.bind(connection.saved?.id)
    }
    // A followed power task changes the database state the roster reports.
    LaunchedEffect(actions.operation?.phase) {
        if (actions.operation?.phase == OperationPhase.succeeded ||
            actions.operation?.phase == OperationPhase.failed
        ) {
            viewModel.refreshNow()
        }
    }

    GuestsContent(
        state = state,
        filter = filter,
        onFilter = { filter = it },
        onRefresh = viewModel::refreshNow,
        onGuestClick = onGuestClick,
        onCreateGuest = onCreateGuest,
        onActivity = onActivity,
        onReuseTemplate = onReuseTemplate,
        savedFilters = saved.filters,
        onApplySaved = { item ->
            filter = filter.withState(item.state).copy(kind = item.kind)
        },
        onRemoveSaved = filtersViewModel::remove,
        actions = actions,
        hasPowerFor = { guestId ->
            GuestActionRules.powerGranted(connection.verification, guestId)
        },
        onAction = { guest, action ->
            actionsViewModel.requestAction(guest, action, state.fresh)
        },
        onDismissPreparation = actionsViewModel::dismissPreparation,
        onDismissReceipt = actionsViewModel::dismissReceipt,
    )

    actions.prepared?.let { prepared ->
        GuestActionConfirmationDialog(
            prepared = prepared,
            onConfirm = actionsViewModel::confirm,
            onDismiss = actionsViewModel::dismissPreparation,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuestsContent(
    state: InventoryUiState,
    filter: GuestRosterFilter,
    onFilter: (GuestRosterFilter) -> Unit,
    onRefresh: () -> Unit,
    onGuestClick: (LiveGuest) -> Unit,
    onCreateGuest: () -> Unit = {},
    onActivity: () -> Unit = {},
    onReuseTemplate: () -> Unit = {},
    savedFilters: List<SavedGuestFilter> = emptyList(),
    onApplySaved: (SavedGuestFilter) -> Unit = {},
    onRemoveSaved: (String) -> Unit = {},
    actions: GuestActionsUiState = GuestActionsUiState(),
    hasPowerFor: (Long) -> Boolean = { false },
    onAction: (LiveGuest, GuestAction) -> Unit = { _, _ -> },
    onDismissPreparation: () -> Unit = {},
    onDismissReceipt: () -> Unit = {},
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

    val design = homeDesign()
    val searchShape = RoundedCornerShape(if (design.isRack) 3.dp else 8.dp)
    val compact = LocalWindowWidthClass.current == WindowWidthClass.Compact
    val horizontal = if (compact) 20.dp else 36.dp
    val visible = snapshot.guests.applyRosterFilter(filter)
    var expandedGuestKey by remember { mutableStateOf<String?>(null) }
    val templateCount = snapshot.guests.count { it.template }
    val unknownCount = snapshot.unknown
    val countLine = buildAnnotatedString {
        append("${snapshot.guests.size} visible")
        append("  ·  ")
        withStyle(SpanStyle(color = design.positive)) { append("${snapshot.running} running") }
        append("  ·  ")
        withStyle(SpanStyle(color = design.negative)) { append("${snapshot.stopped} stopped") }
        append("  ·  ")
        withStyle(SpanStyle(color = design.inkMuted)) { append("$templateCount template") }
        append("  ·  ")
        withStyle(SpanStyle(color = design.warning)) { append("$unknownCount unknown") }
    }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = horizontal,
            end = horizontal,
            top = 24.dp,
            bottom = 36.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "VMs & LXCs",
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Spacer(Modifier.height(13.dp))
                        Text(countLine, style = design.mono.copy(fontSize = 10.5.sp))
                    }
                }
                if (!state.fresh) {
                    Spacer(Modifier.height(8.dp))
                    FreshnessBanner(state)
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 40.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GuestBandAction(
                        label = "Activity",
                        onClick = onActivity,
                        modifier = Modifier.weight(1f),
                        tone = design.inkMuted,
                        icon = GuestActionGlyph.Activity,
                    )
                    GuestBandAction(
                        label = if (compact) "Reuse" else "Reuse Template",
                        contentDescription = "Reuse Template",
                        onClick = onReuseTemplate,
                        modifier = Modifier.weight(1f),
                        outlined = true,
                        icon = GuestActionGlyph.Reuse,
                    )
                    GuestBandAction(
                        label = if (compact) "Create" else "+ Create a VM or LXC",
                        contentDescription = "Create a VM or LXC",
                        onClick = onCreateGuest,
                        modifier = Modifier.weight(1f),
                        filled = true,
                        icon = GuestActionGlyph.Create,
                    )
                }
                Spacer(Modifier.height(16.dp))
                state.failure?.let { failure ->
                    HomePanelFrame(
                        title = "Refresh failed",
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(14.dp),
                    ) {
                        Text(
                            failure.message ?: "The read did not finish.",
                            style = design.body.copy(color = design.inkMuted),
                        )
                    }
                }
            }
        }

        item {
            HomePanelFrame(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 14.dp, top = 13.dp, end = 14.dp, bottom = 14.dp),
            ) {
                BasicTextField(
                    value = filter.query,
                    onValueChange = { onFilter(filter.copy(query = it)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .clip(searchShape)
                        .background(design.tileMuted)
                        .border(1.dp, design.hairline, searchShape),
                    singleLine = true,
                    textStyle = design.body.copy(fontSize = 12.sp),
                    cursorBrush = SolidColor(design.signal),
                    decorationBox = { innerTextField ->
                        Row(
                            Modifier.fillMaxSize().padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SearchGlyph(design.inkMuted)
                            Spacer(Modifier.width(10.dp))
                            Box(Modifier.weight(1f)) {
                                if (filter.query.isEmpty()) {
                                    Text(
                                        "Find a VM or LXC",
                                        style = design.body.copy(
                                            fontSize = 12.sp,
                                            color = design.inkMuted,
                                        ),
                                    )
                                }
                                innerTextField()
                            }
                        }
                    },
                )
                HomeHairline(Modifier.padding(vertical = 10.dp))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier.height(30.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text("STATE", style = design.label.copy(fontSize = 9.sp))
                    }
                    GuestStateFilter.entries.forEach { item ->
                        CompactFilterChip(
                            label = item.label,
                            selected = filter.state == item,
                            onClick = { onFilter(filter.withState(item)) },
                            dotColor = when (item) {
                                GuestStateFilter.all -> null
                                GuestStateFilter.templates -> design.inkMuted
                                GuestStateFilter.running -> design.positive
                                GuestStateFilter.stopped -> design.negative
                                GuestStateFilter.unknown -> design.warning
                            },
                        )
                    }
                }
                if (savedFilters.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        savedFilters.forEach { item ->
                            InputChip(
                                selected = filter.kind == item.kind && filter.state == item.state,
                                onClick = { onApplySaved(item) },
                                label = {
                                    Text(item.name, style = design.body.copy(fontSize = 11.sp))
                                },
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
                Spacer(Modifier.height(8.dp))
                Text(
                    "${visible.size} of ${snapshot.guests.size} visible VMs & LXCs",
                    style = design.mono.copy(fontSize = 9.5.sp, color = design.inkMuted),
                    modifier = Modifier.align(Alignment.End),
                )
            }
        }

        item { Spacer(Modifier.height(10.dp)) }

        actions.operation?.let { operation ->
            item {
                GuestOperationReceipt(operation, onDismiss = onDismissReceipt)
                Spacer(Modifier.height(10.dp))
            }
        }

        item {
            HomePanelFrame(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(0.dp),
            ) {
                if (visible.isEmpty()) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            if (snapshot.guests.isEmpty()) {
                                "This cluster reported no guests."
                            } else {
                                "No guest matches these filters."
                            },
                            style = design.title,
                        )
                        Text(
                            "Check the server before assuming it is empty.",
                            style = design.body.copy(color = design.inkMuted),
                        )
                    }
                } else {
                    visible.forEachIndexed { index, guest ->
                        GuestRosterRow(
                            guest = guest,
                            fresh = state.fresh,
                            expanded = expandedGuestKey == guest.key,
                            hasPower = hasPowerFor(guest.id),
                            actions = actions,
                            onToggle = {
                                expandedGuestKey =
                                    if (expandedGuestKey == guest.key) null else guest.key
                            },
                            onDetails = { onGuestClick(guest) },
                            onAction = { action -> onAction(guest, action) },
                        )
                        if (index < visible.lastIndex) HomeHairline()
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Expand a guest for details and actions.",
                        style = design.mono.copy(fontSize = 9.5.sp, color = design.inkMuted),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${visible.size} of ${snapshot.guests.size}",
                        style = design.mono.copy(fontSize = 9.5.sp, color = design.inkMuted),
                    )
                }
            }
        }
    }
}

@Composable
private fun GuestBandAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: Color? = null,
    outlined: Boolean = false,
    filled: Boolean = false,
    icon: GuestActionGlyph? = null,
    contentDescription: String? = null,
) {
    val design = homeDesign()
    val shape = design.controlShape
    var control = modifier.heightIn(min = 40.dp).clip(shape)
    if (filled) control = control.background(design.signal)
    if (outlined) control = control.border(1.dp, design.hairline, shape)
    if (contentDescription != null) {
        control = control.semantics { this.contentDescription = contentDescription }
    }
    Box(
        control.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            icon?.let {
                GuestActionGlyphIcon(
                    glyph = it,
                    tint = if (filled) design.onSignal else tone ?: design.ink,
                )
                Spacer(Modifier.width(7.dp))
            }
            Text(
                label,
                style = design.body.copy(
                    fontSize = 13.sp,
                    fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (filled) design.onSignal else tone ?: design.ink,
                ),
            )
        }
    }
}

private enum class GuestActionGlyph { Activity, Reuse, Create }

@Composable
private fun GuestActionGlyphIcon(glyph: GuestActionGlyph, tint: Color) {
    Canvas(Modifier.size(14.dp)) {
        val stroke = 1.35.dp.toPx()
        val cap = StrokeCap.Round
        when (glyph) {
            GuestActionGlyph.Activity -> {
                drawCircle(
                    color = tint,
                    radius = size.minDimension * .36f,
                    center = center,
                    style = Stroke(width = stroke),
                )
                drawLine(tint, Offset(size.width * .5f, size.height * .29f), Offset(size.width * .5f, size.height * .51f), stroke, cap)
                drawLine(tint, Offset(size.width * .5f, size.height * .51f), Offset(size.width * .66f, size.height * .6f), stroke, cap)
            }
            GuestActionGlyph.Reuse -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(size.width * .22f, size.height * .22f),
                    size = Size(size.width * .48f, size.height * .48f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()),
                    style = Stroke(width = stroke),
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(size.width * .38f, size.height * .38f),
                    size = Size(size.width * .48f, size.height * .48f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()),
                    style = Stroke(width = stroke),
                )
            }
            GuestActionGlyph.Create -> {
                drawLine(tint, Offset(size.width * .5f, size.height * .2f), Offset(size.width * .5f, size.height * .8f), stroke, cap)
                drawLine(tint, Offset(size.width * .2f, size.height * .5f), Offset(size.width * .8f, size.height * .5f), stroke, cap)
            }
        }
    }
}

@Composable
private fun CompactFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    dotColor: Color? = null,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    val shape = RoundedCornerShape(if (design.isRack) 3.dp else 8.dp)
    Box(
        modifier
            .heightIn(min = 30.dp)
            .clip(shape)
            .background(if (selected) design.tileMuted else Color.Transparent)
            .border(
                1.dp,
                if (selected) design.inkMuted.copy(alpha = .35f) else design.hairline,
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dotColor != null) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(dotColor))
                Spacer(Modifier.width(5.dp))
            }
            Text(
                label,
                style = design.body.copy(
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) design.ink else design.inkMuted,
                ),
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SearchGlyph(tint: Color) {
    Canvas(Modifier.size(13.dp)) {
        val stroke = 1.5.dp.toPx()
        drawCircle(
            color = tint,
            radius = size.minDimension * .3f,
            center = Offset(size.width * .42f, size.height * .42f),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(size.width * .64f, size.height * .64f),
            end = Offset(size.width * .92f, size.height * .92f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuestRosterRow(
    guest: LiveGuest,
    fresh: Boolean,
    expanded: Boolean,
    hasPower: Boolean,
    actions: GuestActionsUiState,
    onToggle: () -> Unit,
    onDetails: () -> Unit,
    onAction: (GuestAction) -> Unit,
) {
    val design = homeDesign()
    val rack = design.isRack
    val active = !guest.template && guest.status == GuestStatus.running
    val cpu = if (active) percent(guest.metrics.cpu) else "—"
    val memoryValue = when {
        guest.template -> "—"
        active -> memory(guest.metrics)
        else -> bytes(guest.metrics.maxMemory)
    }
    val disk = if (guest.template) "—" else bytes(guest.metrics.maxDisk)
    val subtitle = buildString {
        append(guest.kind.shortLabel)
        append(' ')
        append(guest.id)
        append(" · ")
        append(guest.node)
        guest.pool?.let { append(" · pool $it") }
        if (guest.template) append(" · template")
        guest.lock?.let { append(" · locked: $it") }
    }
    val expandedShape = RoundedCornerShape(if (rack) 3.dp else 12.dp)
    val busy = actions.busy || actions.blocks
    val blocker = GuestActionRules.blocker(
        guest = guest,
        fresh = fresh,
        hasPower = hasPower,
        busy = actions.busy,
        blocked = actions.blocks,
    )

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle)
                .padding(
                    horizontal = if (rack) 14.dp else 20.dp,
                    vertical = if (rack) 14.dp else 16.dp,
                ),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                Modifier
                    .size(if (rack) 34.dp else 38.dp)
                    .clip(RoundedCornerShape(if (rack) 3.dp else 12.dp))
                    .background(design.tileMuted)
                    .then(
                        if (rack) {
                            Modifier.border(1.dp, design.hairline, RoundedCornerShape(3.dp))
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                GuestPlatformGlyph(guest.kind, tint = design.inkMuted)
            }
            Spacer(Modifier.width(if (rack) 11.dp else 12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    guest.name,
                    style = design.title.copy(fontSize = 14.sp),
                )
                Text(
                    subtitle,
                    style = design.mono.copy(fontSize = 9.5.sp, color = design.inkMuted),
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GuestStatusPill(guest = guest, fresh = fresh)
                    GuestInlineMetric("CPU", cpu)
                    GuestInlineMetric("Memory", memoryValue)
                    if (disk != "—") GuestInlineMetric("Root disk", disk)
                }
            }
            Spacer(Modifier.width(6.dp))
            Text(
                if (expanded) "⌃" else "›",
                style = design.title.copy(fontSize = 16.sp, color = design.inkMuted),
            )
        }

        if (expanded) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (rack) 14.dp else 16.dp,
                        end = if (rack) 14.dp else 16.dp,
                        bottom = if (rack) 14.dp else 14.dp,
                    )
                    .clip(expandedShape)
                    .background(design.tileMuted)
                    .border(1.dp, design.hairline, expandedShape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (guest.tags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        guest.tags.forEach { tag ->
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(if (rack) 2.dp else 999.dp))
                                    .border(
                                        1.dp,
                                        design.hairline,
                                        RoundedCornerShape(if (rack) 2.dp else 999.dp),
                                    )
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    "#$tag",
                                    style = design.mono.copy(
                                        fontSize = 9.sp,
                                        color = design.inkMuted,
                                    ),
                                )
                            }
                        }
                    }
                }

                GuestStatsGrid(guestStats(guest, active))

                if (!active) {
                    Text(
                        when {
                            guest.template -> "Templates have no current usage."
                            guest.status == GuestStatus.unknown ->
                                "Current usage was not reported by the server."
                            else -> "Current usage is available while running."
                        },
                        style = design.body.copy(fontSize = 11.sp, color = design.inkMuted),
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onDetails,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                    ) {
                        Text(
                            "${guest.kind.shortLabel} details",
                            style = design.body.copy(fontSize = 11.5.sp),
                        )
                    }
                    GuestAction.entries.forEach { action ->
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
                        OutlinedButton(
                            onClick = { onAction(action) },
                            enabled = availability.enabled && !busy,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.semantics {
                                contentDescription = availability.hint
                            },
                        ) {
                            if (spinner) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Text(
                                    actionLabel(action),
                                    style = design.body.copy(fontSize = 11.5.sp),
                                )
                            }
                        }
                    }
                }

                blocker?.let { hint ->
                    Text(
                        hint,
                        style = design.mono.copy(fontSize = 9.5.sp, color = design.inkMuted),
                    )
                }
            }
        }
    }
}

private fun actionLabel(action: GuestAction): String = when (action) {
    GuestAction.start -> "Start"
    GuestAction.shutdown -> "Shut down"
    GuestAction.reboot -> "Restart"
}

private data class GuestStatData(
    val label: String,
    val value: String,
    val detail: String,
    val fraction: Double? = null,
)

private fun guestStats(guest: LiveGuest, active: Boolean): List<GuestStatData> {
    val metrics = guest.metrics
    val cpus = metrics.cpus
    val cpusLabel = when (cpus) {
        null -> "CPU count unavailable"
        1L -> "1 configured CPU"
        else -> "$cpus configured CPUs"
    }
    return listOf(
        GuestStatData(
            label = "CPU",
            value = if (active) percent(metrics.cpu) else cpus?.toString() ?: "—",
            detail = if (active) cpusLabel else "Configured",
            fraction = if (active) metrics.cpu else null,
        ),
        GuestStatData(
            label = "Memory",
            value = when {
                guest.template -> "—"
                active -> bytes(metrics.memory)
                else -> bytes(metrics.maxMemory)
            },
            detail = when {
                guest.template -> "No usage"
                active -> metrics.maxMemory?.let { "of ${bytes(it)}" } ?: "Allocated"
                else -> "Allocated"
            },
            fraction = if (active) metrics.memoryFraction else null,
        ),
        GuestStatData(
            label = "Root disk",
            value = if (guest.template) "—" else bytes(metrics.maxDisk),
            detail = if (
                guest.kind == GuestKind.container &&
                metrics.disk != null
            ) {
                "${bytes(metrics.disk)} used"
            } else {
                "Capacity · root image only"
            },
        ),
        GuestStatData(
            label = "Uptime",
            value = if (active) uptime(metrics.uptime) else "—",
            detail = "Since start",
        ),
        GuestStatData(
            label = "Network received",
            value = if (active) bytes(metrics.netIn) else "—",
            detail = "Total since start",
        ),
        GuestStatData(
            label = "Network sent",
            value = if (active) bytes(metrics.netOut) else "—",
            detail = "Total since start",
        ),
    )
}

@Composable
private fun GuestStatsGrid(stats: List<GuestStatData>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = when {
            maxWidth >= 560.dp -> 3
            maxWidth >= 300.dp -> 2
            else -> 1
        }
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            stats.chunked(columns).forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    row.forEach { stat ->
                        GuestStatCell(stat, Modifier.weight(1f))
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun GuestStatCell(stat: GuestStatData, modifier: Modifier) {
    val design = homeDesign()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            stat.label.uppercase(),
            style = design.label.copy(fontSize = 8.5.sp),
        )
        Text(
            stat.value,
            style = design.body.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
        )
        Text(
            stat.detail,
            style = design.mono.copy(fontSize = 9.sp, color = design.inkMuted),
        )
        stat.fraction?.let { fraction ->
            Spacer(Modifier.height(2.dp))
            HomeTrack(fraction, height = 3.dp)
        }
    }
}

@Composable
private fun GuestPlatformGlyph(kind: GuestKind, tint: Color) {
    Canvas(Modifier.size(17.dp)) {
        val stroke = 1.25.dp.toPx()
        if (kind == GuestKind.vm) {
            drawRoundRect(
                color = tint,
                topLeft = Offset(size.width * .12f, size.height * .22f),
                size = Size(size.width * .76f, size.height * .48f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.2.dp.toPx()),
                style = Stroke(width = stroke),
            )
            drawLine(tint, Offset(size.width * .38f, size.height * .82f), Offset(size.width * .62f, size.height * .82f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(size.width * .5f, size.height * .7f), Offset(size.width * .5f, size.height * .82f), stroke, StrokeCap.Round)
        } else {
            val cx = size.width * .5f
            val cy = size.height * .5f
            val r = size.minDimension * .36f
            drawLine(tint, Offset(cx, cy - r), Offset(cx + r, cy - r * .5f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(cx + r, cy - r * .5f), Offset(cx + r, cy + r * .5f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(cx + r, cy + r * .5f), Offset(cx, cy + r), stroke, StrokeCap.Round)
            drawLine(tint, Offset(cx, cy + r), Offset(cx - r, cy + r * .5f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(cx - r, cy + r * .5f), Offset(cx - r, cy - r * .5f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(cx - r, cy - r * .5f), Offset(cx, cy - r), stroke, StrokeCap.Round)
            drawLine(tint, Offset(cx, cy - r), Offset(cx, cy + r), stroke, StrokeCap.Round)
            drawLine(tint, Offset(cx - r, cy - r * .5f), Offset(cx, cy), stroke, StrokeCap.Round)
            drawLine(tint, Offset(cx + r, cy - r * .5f), Offset(cx, cy), stroke, StrokeCap.Round)
        }
    }
}

@Composable
private fun GuestStatusPill(guest: LiveGuest, fresh: Boolean) {
    val design = homeDesign()
    val tone = when {
        !fresh || guest.template -> design.inkMuted
        guest.status == GuestStatus.running -> design.positive
        guest.status == GuestStatus.stopped -> design.negative
        else -> design.warning
    }
    val label = if (guest.template) {
        "template"
    } else if (fresh) {
        guest.status.name
    } else {
        "Last-known ${guest.status.name}"
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(tone.copy(alpha = .11f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(tone))
        Spacer(Modifier.width(5.dp))
        Text(
            label,
            style = design.body.copy(
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = tone,
            ),
        )
    }
}

@Composable
private fun GuestInlineMetric(label: String, value: String) {
    val design = homeDesign()
    Text(
        "$label $value",
        style = design.unit.copy(fontSize = 10.5.sp, color = design.inkMuted),
    )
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
