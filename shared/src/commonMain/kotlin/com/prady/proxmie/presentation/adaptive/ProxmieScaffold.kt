package com.prady.proxmie.presentation.adaptive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
        Box(
            Modifier
                .weight(1f)
                .fillMaxSize()
                .widthIn(max = widthClass.contentMaxWidth()),
        ) { content() }
    }
}

/** Kept beside the shell so previews can show a rail glyph without a nav graph. */
@Composable
internal fun RailGlyphPreview(glyph: RailGlyph) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { RailIcon(glyph) }
}
