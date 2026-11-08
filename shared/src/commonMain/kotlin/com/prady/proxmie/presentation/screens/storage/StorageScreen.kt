package com.prady.proxmie.presentation.screens.storage

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.domain.storage.StorageTarget
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.screens.inventory.HomeAction
import com.prady.proxmie.presentation.screens.inventory.HomePanelFrame
import com.prady.proxmie.presentation.screens.inventory.HomeTrack
import com.prady.proxmie.presentation.screens.inventory.InventoryUiState
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.screens.inventory.bytes
import com.prady.proxmie.presentation.screens.inventory.percent
import com.prady.proxmie.presentation.screens.operations.GuestGlyph
import com.prady.proxmie.presentation.screens.operations.GuestGlyphIcon
import com.prady.proxmie.presentation.theme.ProxmieTheme
import com.prady.proxmie.presentation.theme.homeDesign
import org.koin.compose.viewmodel.koinViewModel

/**
 * Storage: every mount per node, never summed across nodes. A mount that is not
 * available says so instead of showing its last reported capacity as current.
 */
@Composable
fun StorageScreen(
    onBack: () -> Unit,
    onStorageClick: (StorageTarget) -> Unit,
    onBackups: () -> Unit,
    viewModel: InventoryViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    DisposableEffect(viewModel) {
        viewModel.startMonitoring()
        onDispose { viewModel.stopMonitoring() }
    }

    StorageContent(
        state = state,
        onRefresh = viewModel::refreshNow,
        onBack = onBack,
        onStorageClick = onStorageClick,
        onBackups = onBackups,
    )
}

@Composable
fun StorageContent(
    state: InventoryUiState,
    onRefresh: () -> Unit,
    onStorageClick: (StorageTarget) -> Unit,
    onBackups: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
) {
    val design = homeDesign()
    val snapshot = state.snapshot
    val mounts = snapshot?.storages.orEmpty().sortedWith(
        compareBy({ it.target.node }, { it.target.storage }),
    )

    BoxWithConstraints(modifier.fillMaxSize().background(design.field)) {
        val compact = maxWidth < 600.dp
        val start = if (compact) 16.dp else 56.dp
        val end = if (compact) 16.dp else 37.dp
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 1180.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = start, end = end, top = 26.dp, bottom = 40.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StorageBackLink(onBack)
                Spacer(Modifier.weight(1f))
                HomeAction("Refresh", onRefresh)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Room for your lab.",
                style = design.display.copy(fontSize = 32.sp, lineHeight = 36.sp),
            )
            Spacer(Modifier.height(9.dp))
            Text(
                "Storage capacity and a closer look at your backups.",
                style = design.body.copy(color = design.inkMuted),
            )
            Spacer(Modifier.height(30.dp))

            if (snapshot == null) {
                if (state.loading) {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 64.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = design.signal)
                    }
                } else {
                    StorageMessage(
                        title = "I have not read your cluster yet.",
                        message = state.failure?.message
                            ?: "Refresh to read storage from the saved connection.",
                        actionLabel = "Read my cluster now",
                        onAction = onRefresh,
                    )
                }
            } else {
                if (!state.fresh) {
                    Text(
                        "Last known values · refresh to read this server again.",
                        style = design.unit.copy(color = design.warning),
                    )
                    Spacer(Modifier.height(12.dp))
                }
                state.failure?.let { failure ->
                    StorageMessage(
                        title = "Refresh failed.",
                        message = failure.message ?: "The read did not finish.",
                        actionLabel = "Try again",
                        onAction = onRefresh,
                    )
                    Spacer(Modifier.height(12.dp))
                }

                if (mounts.isEmpty()) {
                    StorageMessage(
                        title = "No storage is visible yet.",
                        message = "Check Datastore.Audit for the user, and its API token if using one. " +
                            "An empty list does not prove the server has no storage.",
                    )
                } else {
                    StorageIntroPanel(onBackups)
                    Spacer(Modifier.height(18.dp))
                    mounts.forEachIndexed { index, mount ->
                        val nodeOnline = snapshot.nodes.any {
                            it.name == mount.target.node && it.status == NodeStatus.online
                        }
                        StorageMountCard(
                            mount = mount,
                            fresh = state.fresh && nodeOnline,
                            onClick = { onStorageClick(mount.target) },
                        )
                        if (index < mounts.lastIndex) Spacer(Modifier.height(16.dp))
                    }
                    Spacer(Modifier.height(20.dp))
                    Text(
                        "An empty list does not prove the server has no storage. " +
                            "Shared storage appears once per node; capacities are shown separately.",
                        style = design.unit.copy(color = design.inkMuted),
                    )
                }
            }
        }
    }
}

@Composable
private fun StorageBackLink(onBack: () -> Unit) {
    val design = homeDesign()
    Row(
        Modifier
            .clickable(onClick = onBack)
            .padding(start = 10.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GuestGlyphIcon(GuestGlyph.arrowLeft, tint = design.signal, size = 17.dp)
        Spacer(Modifier.width(9.dp))
        Text(
            "Back",
            style = design.body.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = design.signal,
            ),
        )
    }
}

@Composable
private fun StorageIntroPanel(onBackups: () -> Unit) {
    val design = homeDesign()
    HomePanelFrame(contentPadding = PaddingValues(horizontal = 26.dp, vertical = 24.dp)) {
        Text(
            "Choose a storage to see its backup files. Shared storage appears once per node; " +
                "capacities are shown separately.",
            style = design.body,
            modifier = Modifier.widthIn(max = 612.dp),
        )
        Spacer(Modifier.height(14.dp))
        OutlinedButton(
            onClick = onBackups,
            shape = design.controlShape,
            border = BorderStroke(1.dp, design.hairline),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = design.signal),
            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
        ) {
            ClockGlyph(design.signal, 18.dp)
            Spacer(Modifier.width(9.dp))
            Text(
                "Server backup schedules",
                style = design.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StorageMountCard(
    mount: StorageMount,
    fresh: Boolean,
    onClick: () -> Unit,
) {
    val design = homeDesign()
    val available = mount.status == StorageStatus.available
    val statusColour = when {
        !fresh -> design.warning
        available -> design.signal
        else -> design.warning
    }
    val statusLabel = if (fresh) mount.status.name else "Last reported · ${mount.status.name}"
    HomePanelFrame(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        contentPadding = PaddingValues(horizontal = 28.dp, vertical = 25.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                mount.target.storage,
                style = design.title.copy(fontSize = 24.sp, lineHeight = 28.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            StorageTag(
                label = statusLabel,
                colour = statusColour,
                glyph = GuestGlyph.disk,
            )
            if (mount.supportsBackups) {
                StorageTag(
                    label = "Backups",
                    colour = design.signal,
                    glyph = GuestGlyph.upload,
                )
            }
        }
        Spacer(Modifier.height(19.dp))
        Text(
            "${mount.target.node} · ${mount.backend ?: "Backend unavailable"} · ${sharingLabel(mount)}",
            style = design.body.copy(color = design.inkMuted),
        )
        Spacer(Modifier.height(9.dp))
        if (available && mount.used != null && mount.total != null) {
            Text(
                "${if (fresh) "Used" else "Last reported use"} ${bytes(mount.used)} / ${bytes(mount.total)}",
                style = design.body.copy(fontWeight = FontWeight.Medium),
            )
            Spacer(Modifier.height(1.5.dp))
            HomeTrack(mount.fraction, height = 5.dp)
            Spacer(Modifier.height(12.5.dp))
            Text(
                "Free ${bytes(mount.free)} · ${percent(mount.fraction)} used",
                style = design.body.copy(color = design.inkMuted),
            )
        } else {
            Text(
                if (available) {
                    "Capacity is unavailable in this read."
                } else {
                    "This mount is ${mount.status.name}; its capacity is not current."
                },
                style = design.body.copy(color = design.warning),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "Content · ${if (mount.content.isEmpty()) "Unavailable" else mount.content.sorted().joinToString(", ")}",
            style = design.body.copy(color = design.inkMuted),
        )
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier
                .clickable(onClick = onClick)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.rotate(180f)) {
                GuestGlyphIcon(
                    GuestGlyph.arrowLeft,
                    tint = design.signal,
                    size = 16.dp,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                if (mount.supportsBackups) "View backups" else "Storage details",
                style = design.body.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = design.signal,
                ),
            )
        }
    }
}

@Composable
private fun StorageTag(label: String, colour: Color, glyph: GuestGlyph) {
    val design = homeDesign()
    val shape = RoundedCornerShape(999.dp)
    val ink = if (colour == design.signal) design.ink else colour
    Row(
        Modifier
            .background(colour.copy(alpha = 0.12f), shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GuestGlyphIcon(glyph, tint = ink, size = 14.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = design.unit.copy(fontSize = 10.5.sp, color = ink),
            maxLines = 1,
        )
    }
}

@Composable
private fun StorageMessage(
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val design = homeDesign()
    HomePanelFrame(contentPadding = PaddingValues(18.dp)) {
        Text(title, style = design.title.copy(fontSize = 19.sp))
        Spacer(Modifier.height(8.dp))
        Text(message, style = design.body.copy(color = design.inkMuted))
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(12.dp))
            HomeAction(actionLabel, onAction)
        }
    }
}

@Composable
private fun ClockGlyph(tint: Color, dimension: Dp) {
    Canvas(Modifier.size(dimension)) {
        val radius = size.minDimension / 2f - 1.dp.toPx()
        val centre = center
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(tint, radius = radius, style = stroke)
        drawLine(
            tint,
            centre,
            centre + Offset(0f, -radius * 0.52f),
            strokeWidth = 1.8.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawLine(
            tint,
            centre,
            centre + Offset(radius * 0.42f, 0f),
            strokeWidth = 1.8.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

private fun sharingLabel(mount: StorageMount): String = when (mount.shared) {
    true -> "Shared"
    false -> "Node-local"
    null -> "Sharing unknown"
}

@FormFactorPreviews
@Composable
private fun StorageContentPreview() {
    ProxmieTheme {
        StorageContent(
            state = InventoryUiState(),
            onRefresh = {},
            onStorageClick = {},
            onBackups = {},
        )
    }
}
