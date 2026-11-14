package com.prady.proxmie.presentation.screens.nodes

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.adaptive.LocalWindowWidthClass
import com.prady.proxmie.presentation.adaptive.WindowWidthClass
import com.prady.proxmie.presentation.screens.inventory.FreshnessBanner
import com.prady.proxmie.presentation.screens.inventory.HomePanelFrame
import com.prady.proxmie.presentation.screens.inventory.InventoryUiState
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.screens.inventory.UNAVAILABLE
import com.prady.proxmie.presentation.screens.inventory.memory
import com.prady.proxmie.presentation.screens.inventory.percent
import com.prady.proxmie.presentation.screens.inventory.uptime
import com.prady.proxmie.presentation.components.CompanionPanel
import com.prady.proxmie.presentation.theme.ProxmieTheme
import com.prady.proxmie.presentation.theme.homeDesign
import org.koin.compose.viewmodel.koinViewModel

/**
 * Nodes: every node the cluster reported, framed like the reference's Bento
 * node cards. Tapping a card or its Explore action opens the same node detail.
 */
@Composable
fun NodesScreen(
    onNodeClick: (String) -> Unit,
    viewModel: InventoryViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    DisposableEffect(viewModel) {
        viewModel.startMonitoring()
        onDispose { viewModel.stopMonitoring() }
    }

    NodesContent(
        state = state,
        onRefresh = viewModel::refreshNow,
        onNodeClick = onNodeClick,
    )
}

@Composable
fun NodesContent(
    state: InventoryUiState,
    onRefresh: () -> Unit,
    onNodeClick: (String) -> Unit,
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
    val compact = LocalWindowWidthClass.current == WindowWidthClass.Compact
    val horizontal = if (compact) 20.dp else 36.dp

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
            Column(Modifier.padding(bottom = 50.dp)) {
                Text("The heart of your lab.", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(10.dp))
                Text(
                    "Hosts and the VMs and LXCs they look after.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = design.inkMuted,
                )
                if (!state.fresh) {
                    Spacer(Modifier.height(16.dp))
                    FreshnessBanner(state)
                }
                state.failure?.let { failure ->
                    Spacer(Modifier.height(16.dp))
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
        if (snapshot.nodes.isEmpty()) {
            item {
                HomePanelFrame(
                    title = "No nodes reported",
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(16.dp),
                ) {
                    Text(
                        "The cluster returned no nodes. Check the connection before acting on anything.",
                        style = design.body.copy(color = design.inkMuted),
                    )
                }
            }
        }
        items(snapshot.nodes, key = { "node-${it.name}" }) { node ->
            NodeCard(
                node = node,
                onClick = { onNodeClick(node.name) },
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
        item {
            Text(
                "Only resources visible to this sign-in are included. Missing metrics " +
                    "can mean limited permissions or unavailable server statistics; they are " +
                    "never assumed to be zero. Proxmox may return cached stats even after " +
                    "a successful refresh.",
                style = MaterialTheme.typography.bodyMedium,
                fontSize = 12.sp,
                color = design.inkMuted,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}

@Composable
private fun NodeCard(node: LiveNode, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val design = homeDesign()
    CompanionPanel(
        modifier = modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NodeGlyph(design.inkMuted, glyphSize = 22.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                node.name,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 1,
            )
            Spacer(Modifier.width(10.dp))
            NodeStatusPill(node.status)
        }
        Spacer(Modifier.height(27.dp))
        if (node.status == NodeStatus.online) {
            Text(
                "CPU ${percent(node.metrics.cpu)} · Memory ${memory(node.metrics)}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Uptime ${uptime(node.metrics.uptime)}",
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Text(
                "CPU $UNAVAILABLE · Memory $UNAVAILABLE",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Uptime $UNAVAILABLE",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Spacer(Modifier.height(22.dp))
        OutlinedButton(
            onClick = onClick,
            shape = design.controlShape,
            border = BorderStroke(1.dp, design.hairline),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
            modifier = Modifier.heightIn(min = 56.dp),
        ) {
            Text(
                "Explore ${node.name}",
                style = MaterialTheme.typography.labelLarge,
                color = design.signal,
            )
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
internal fun NodeGlyph(tint: Color, glyphSize: androidx.compose.ui.unit.Dp = 18.dp) {
    Canvas(Modifier.size(glyphSize)) {
        val stroke = 1.3.dp.toPx()
        val radius = CornerRadius(2.dp.toPx())
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * .1f, size.height * .18f),
            size = Size(size.width * .8f, size.height * .23f),
            cornerRadius = radius,
            style = Stroke(width = stroke),
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width * .1f, size.height * .5f),
            size = Size(size.width * .8f, size.height * .23f),
            cornerRadius = radius,
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(size.width * .26f, size.height * .84f),
            end = Offset(size.width * .74f, size.height * .84f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
internal fun NodeStatusPill(status: NodeStatus) {
    val design = homeDesign()
    val tone: Color = when (status) {
        NodeStatus.online -> design.positive
        NodeStatus.offline -> design.negative
        NodeStatus.unknown -> design.warning
    }
    Row(
        Modifier
            .clip(CircleShape)
            .background(
                when (status) {
                    NodeStatus.online -> MaterialTheme.colorScheme.primaryContainer
                    NodeStatus.offline -> MaterialTheme.colorScheme.errorContainer
                    NodeStatus.unknown -> MaterialTheme.colorScheme.surfaceContainerHighest
                },
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(tone))
        Spacer(Modifier.width(6.dp))
        Text(
            if (status == NodeStatus.online) "online" else status.name,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = tone,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@FormFactorPreviews
@Composable
private fun NodesContentPreview() {
    ProxmieTheme {
        NodesContent(state = InventoryUiState(), onRefresh = {}, onNodeClick = {})
    }
}
