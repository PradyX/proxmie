package com.prady.proxmie.presentation.screens.activity

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.activity.GuestActivityEntry
import com.prady.proxmie.domain.activity.GuestActivityLabels
import com.prady.proxmie.domain.activity.GuestActivityOutcome
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.storage.timestampLabel
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.screens.inventory.HomeAction
import com.prady.proxmie.presentation.screens.inventory.HomePanelFrame
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.theme.ProxmieTheme
import com.prady.proxmie.presentation.theme.homeDesign
import kotlin.time.Instant
import org.koin.compose.viewmodel.koinViewModel

/**
 * One guest's bounded, read-only task-cache timeline. Opening reads the newest
 * page; refresh and load-older are explicit. No polling, export or mutation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GuestActivityScreen(
    guestKey: String,
    onBack: () -> Unit,
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    viewModel: GuestActivityViewModel = koinViewModel(),
) {
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val guest = inventory.snapshot?.guests?.firstOrNull { it.key == guestKey }

    LaunchedEffect(guest?.key) {
        guest?.let { viewModel.load(it.node, it.id, it.name) }
    }
    DisposableEffect(inventoryViewModel) {
        inventoryViewModel.startMonitoring()
        onDispose { inventoryViewModel.stopMonitoring() }
    }

    PushedPage(
        title = guest?.name?.let { "Activity · $it" } ?: "Activity",
        onBack = onBack,
    ) { padding ->
        if (guest == null) {
            Box(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (inventory.snapshot == null || inventory.loading) "Reading this guest…"
                    else "This guest is no longer in the cluster. Go back and refresh.",
                )
            }
            return@PushedPage
        }
        GuestActivityContent(
            state = state,
            onRefresh = viewModel::refresh,
            onLoadMore = viewModel::loadMore,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun GuestActivityContent(
    state: GuestActivityUiState,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            HomePanelFrame(
                title = "Recent tasks",
                meta = "Read-only",
                action = {
                    if (state.loading) {
                        Text("READING…", style = design.label.copy(color = design.signal))
                    } else {
                        HomeAction("Refresh", onRefresh)
                    }
                },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    state.failure != null -> design.negative
                                    state.loading -> design.warning
                                    state.readCompleted -> design.positive
                                    else -> design.inkMuted
                                },
                            ),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        state.statusLabel,
                        style = design.title,
                        color = if (state.failure != null) design.negative else design.ink,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    state.checkedAt?.let {
                        "Read ${timestampLabel(it.toEpochMilliseconds() / 1000)} · " +
                            "nothing is fetched in the background"
                    } ?: "No activity read yet · nothing is fetched in the background",
                    style = design.mono,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "This view reads the newest page once. Refresh and load-older are " +
                        "explicit; the server's task cache is not a complete audit history.",
                    style = design.body.copy(color = design.inkMuted),
                )
            }
        }

        if (state.loading) {
            item {
                LinearProgressIndicator(
                    Modifier.fillMaxWidth(),
                    color = design.signal,
                    trackColor = design.track,
                )
            }
        }

        state.failure?.let { failure ->
            item {
                HomePanelFrame {
                    Text(
                        failure.title,
                        style = design.title.copy(color = design.negative),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        failure.message,
                        style = design.body.copy(color = design.inkMuted),
                    )
                }
            }
        }

        if (state.readCompleted || state.entries.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(state.entriesTitle, style = design.title)
                    state.skippedNote?.let {
                        Text(
                            it,
                            style = design.body.copy(color = design.inkMuted),
                        )
                    }
                    if (state.entries.isNotEmpty()) {
                        Text(
                            "Times are UTC; the server reports task times in seconds.",
                            style = design.mono,
                        )
                    }
                }
            }
        }

        state.emptyMessage?.let { message ->
            item {
                HomePanelFrame {
                    Text(
                        message,
                        style = design.body.copy(color = design.inkMuted),
                    )
                }
            }
        }

        items(state.entries, key = { it.taskId }) { entry ->
            GuestActivityRow(entry)
        }

        if (state.entries.isNotEmpty() && state.failure == null) {
            item {
                if (state.canLoadMore) {
                    OutlinedButton(
                        onClick = onLoadMore,
                        enabled = !state.loadingMore,
                        shape = design.controlShape,
                        border = BorderStroke(1.dp, design.hairline),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = design.signal,
                            disabledContentColor = design.inkMuted,
                        ),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(if (state.loadingMore) "Reading older tasks…" else "Load older activity")
                    }
                } else {
                    state.endNote?.let {
                        Text(
                            it,
                            style = design.body.copy(color = design.inkMuted),
                        )
                    }
                }
            }
        }

        item {
            Text(
                "Activity is the server's recent task cache, filtered to this guest. It is " +
                    "not a complete audit history; tasks hidden by permissions are not shown.",
                style = design.body.copy(color = design.inkMuted),
            )
        }
    }
}

@Composable
private fun GuestActivityRow(entry: GuestActivityEntry) {
    val design = homeDesign()
    val outcomeColor: Color = when (entry.outcome) {
        GuestActivityOutcome.running -> design.warning
        GuestActivityOutcome.succeeded -> design.positive
        GuestActivityOutcome.warning -> design.warning
        GuestActivityOutcome.failed -> design.negative
        GuestActivityOutcome.unknown -> design.inkMuted
    }
    HomePanelFrame(contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Box(
                Modifier
                    .padding(top = 6.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(outcomeColor),
            )
            Spacer(Modifier.width(10.dp))
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        entry.taskTypeLabel,
                        style = design.title,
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
                if (entry.type != entry.taskTypeLabel) {
                    Text(
                        "SERVER TASK · ${entry.type}",
                        style = design.label,
                    )
                }
            }
        }
    }
}

@FormFactorPreviews
@Composable
private fun GuestActivityPreview() {
    val now = Instant.fromEpochMilliseconds(1_762_300_000_000)
    ProxmieTheme {
        GuestActivityContent(
            state = GuestActivityUiState(
                node = "pve",
                guestId = 100,
                guestName = "web",
                entries = listOf(
                    GuestActivityEntry(
                        taskId = "UPID:pve:0001A2B3:0000C4D5:60000000:qmstart:100:root@pam:",
                        node = "pve",
                        guestId = 100,
                        type = "qmstart",
                        startedAt = now,
                        endedAt = now,
                        outcome = GuestActivityOutcome.succeeded,
                    ),
                ),
                checkedAt = now,
                readCompleted = true,
                reachedEnd = true,
            ),
            onRefresh = {},
            onLoadMore = {},
        )
    }
}
