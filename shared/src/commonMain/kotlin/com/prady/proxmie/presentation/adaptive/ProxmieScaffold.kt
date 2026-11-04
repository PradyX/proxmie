package com.prady.proxmie.presentation.adaptive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.prady.proxmie.presentation.navigation.ProxmoxDestination
import com.prady.proxmie.presentation.navigation.RailGlyph
import com.prady.proxmie.presentation.navigation.RailIcon
import com.prady.proxmie.presentation.theme.ProxmieMark

/**
 * The app shell: a bottom bar on phones and a side rail from Medium up, both
 * driven by the same destination list so the graph stays identical everywhere.
 * Section screens keep their own Scaffold and top bar inside [content].
 */
@Composable
fun ProxmieScaffold(
    selected: ProxmoxDestination?,
    onSelect: (ProxmoxDestination) -> Unit,
    modifier: Modifier = Modifier,
    showNavigation: Boolean = true,
    content: @Composable () -> Unit,
) {
    val widthClass = LocalWindowWidthClass.current
    val destinations = ProxmoxDestination.railDestinations

    if (!showNavigation || destinations.isEmpty()) {
        content()
        return
    }

    if (!widthClass.usesRail) {
        Column(modifier.fillMaxSize()) {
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

    Row(modifier.fillMaxSize()) {
        if (widthClass == WindowWidthClass.Medium) {
            NavigationRail(
                header = {
                    Column(
                        Modifier.padding(top = 12.dp, bottom = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ProxmieMark(size = 32.dp)
                        Spacer(Modifier.height(8.dp))
                    }
                },
            ) {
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
            .width(216.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 12.dp, vertical = 16.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProxmieMark(size = 28.dp)
            Spacer(Modifier.width(10.dp))
            Text("Proxmie", style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(24.dp))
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
                )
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
