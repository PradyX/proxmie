package com.prady.proxmie.presentation.adaptive

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.inventory.ResourceRefreshState
import com.prady.proxmie.presentation.navigation.ProxmoxDestination
import com.prady.proxmie.presentation.navigation.RailGlyph
import com.prady.proxmie.presentation.navigation.RailIcon
import com.prady.proxmie.presentation.theme.homeDesign

/**
 * The app shell: a bottom bar on phones and a side rail from Medium up, both
 * driven by the same destination list so the graph stays identical everywhere.
 * Every session route shares the Flutter shell's wordmark, notification and
 * connection-status bar. Pushed screens put their back control and heading in
 * the page content, so the shell is not duplicated by a second top bar.
 */
@Composable
fun ProxmieScaffold(
    selected: ProxmoxDestination?,
    onSelect: (ProxmoxDestination) -> Unit,
    modifier: Modifier = Modifier,
    showNavigation: Boolean = true,
    connection: LiveConnectionState = LiveConnectionState(),
    activeAlertCount: Int = 0,
    onNotifications: () -> Unit = {},
    onServerSettings: () -> Unit = {},
    onRecheckConnection: suspend () -> com.prady.proxmie.domain.connections.ConnectionRecheckResult? = {
        null
    },
    resourceRefresh: ResourceRefreshState = ResourceRefreshState(),
    onRefreshResources: suspend () -> Unit = {},
    content: @Composable () -> Unit,
) {
    // Splash and setup are pre-session routes. Every route after them, including
    // pushed detail screens, sits under the shared shell bar.
    if (selected == null || selected.level == ProxmoxDestination.Level.Root) {
        content()
        return
    }

    val design = homeDesign()
    Scaffold(
        modifier = modifier,
        containerColor = design.field,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            ShellAppBar(
                connection = connection,
                activeAlertCount = activeAlertCount,
                onNotifications = onNotifications,
                onServerSettings = onServerSettings,
                onRecheckConnection = onRecheckConnection,
                resourceRefresh = resourceRefresh,
                onRefreshResources = onRefreshResources,
            )
        },
    ) { padding ->
        val body = Modifier
            .fillMaxSize()
            .padding(padding)
            .consumeWindowInsets(padding)
        if (!showNavigation) {
            Box(body) { content() }
        } else {
            ShellFrame(
                selected = selected,
                onSelect = onSelect,
                modifier = body,
            ) {
                content()
            }
        }
    }
}

@Composable
private fun ShellFrame(
    selected: ProxmoxDestination?,
    onSelect: (ProxmoxDestination) -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val widthClass = LocalWindowWidthClass.current
    val destinations = ProxmoxDestination.railDestinations

    if (!widthClass.usesRail) {
        Column(modifier) {
            Box(Modifier.weight(1f)) { content() }
            NavigationBar {
                destinations.forEach { destination ->
                    NavigationBarItem(
                        selected = destination == selected,
                        onClick = { onSelect(destination) },
                        icon = { RailIcon(destination.glyph, size = 22.dp) },
                        label = { Text(destination.label) },
                    )
                }
            }
        }
        return
    }

    Row(modifier) {
        if (widthClass == WindowWidthClass.Medium) {
            NavigationRail {
                destinations.forEach { destination ->
                    NavigationRailItem(
                        selected = destination == selected,
                        onClick = { onSelect(destination) },
                        icon = { RailIcon(destination.glyph) },
                        label = { Text(destination.label) },
                    )
                }
            }
        } else {
            ExpandedRail(selected = selected, onSelect = onSelect)
        }
        Box(Modifier.weight(1f).fillMaxSize()) { content() }
    }
}

/** The desktop shell's labelled rail, matching the Flutter companion shell. */
@Composable
private fun ExpandedRail(
    selected: ProxmoxDestination?,
    onSelect: (ProxmoxDestination) -> Unit,
) {
    Column(
        Modifier
            .width(236.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Spacer(Modifier.height(8.dp))
        ProxmoxDestination.railDestinations.forEach { destination ->
            val active = destination == selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelect(destination) }
                    .background(
                        if (active) MaterialTheme.colorScheme.primaryContainer
                        else Color.Transparent,
                    )
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RailIcon(
                    destination.glyph,
                    size = 20.dp,
                    tint = if (active) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Spacer(Modifier.width(11.dp))
                Text(
                    destination.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (active) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f),
                )
                if (active) {
                    Box(
                        Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Text(
            "LOCAL SESSION",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp),
        )
    }
}

/** Kept beside the shell so previews can show a rail glyph without a nav graph. */
@Composable
internal fun RailGlyphPreview(glyph: RailGlyph) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { RailIcon(glyph) }
}
