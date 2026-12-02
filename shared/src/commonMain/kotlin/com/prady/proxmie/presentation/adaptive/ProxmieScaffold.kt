package com.prady.proxmie.presentation.adaptive

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min
import com.prady.proxmie.data.demo.DemoMode
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.inventory.ResourceRefreshState
import com.prady.proxmie.domain.support.SupportLinks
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
        // The Material navigation bar and rail below own the navigation-bar
        // inset themselves, and they paint behind it. Padding the body as well
        // (1.1.0) reserved a second inset on every signed-in page: a strip of
        // field colour under the bar and a double-height gap above it.
        val body = Modifier
            .fillMaxSize()
            .padding(padding)
            .consumeWindowInsets(padding)
        val shellContent: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize()) {
                if (DemoMode.isDemo(connection.saved)) DemoStrip()
                Box(Modifier.weight(1f)) { content() }
            }
        }
        if (!showNavigation) {
            Box(body) { shellContent() }
        } else {
            ShellFrame(
                selected = selected,
                onSelect = onSelect,
                sessionName = connection.saved?.name,
                modifier = body,
            ) {
                shellContent()
            }
        }
    }
}

@Composable
private fun DemoStrip() {
    val design = homeDesign()
    Box(
        Modifier
            .fillMaxWidth()
            .background(design.signal.copy(alpha = if (design.isDark) 0.18f else 0.10f))
            .padding(horizontal = 16.dp, vertical = 7.dp),
    ) {
        Text(
            "Demo · sample data only · read-only · no real server is contacted",
            style = design.body.copy(fontSize = 11.sp, lineHeight = 14.sp),
            color = design.signal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ShellFrame(
    selected: ProxmoxDestination?,
    onSelect: (ProxmoxDestination) -> Unit,
    sessionName: String?,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val design = homeDesign()
    val widthClass = LocalWindowWidthClass.current
    val destinations = ProxmoxDestination.railDestinations

    if (!widthClass.usesRail) {
        Column(modifier) {
            Box(Modifier.weight(1f)) { content() }
            NavigationBar(containerColor = design.chrome) {
                destinations.forEach { destination ->
                    NavigationBarItem(
                        selected = destination == selected,
                        onClick = { onSelect(destination) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = design.signal,
                            selectedTextColor = design.signal,
                            unselectedIconColor = design.chromeMuted,
                            unselectedTextColor = design.chromeMuted,
                            indicatorColor = design.signal.copy(alpha = if (design.isDark) .24f else .12f),
                        ),
                        icon = { RailIcon(destination.glyph, size = 22.dp) },
                        label = {
                            val density = LocalDensity.current
                            CompositionLocalProvider(
                                // Keep all five navigation labels whole at large
                                // text sizes; the page content still scales fully.
                                LocalDensity provides Density(
                                    density = density.density,
                                    fontScale = min(density.fontScale, 1.3f),
                                ),
                            ) {
                                Text(
                                    destination.label,
                                    style = design.body.copy(
                                        fontSize = 10.sp,
                                        lineHeight = 13.sp,
                                        fontWeight = if (destination == selected) {
                                            androidx.compose.ui.text.font.FontWeight.SemiBold
                                        } else {
                                            androidx.compose.ui.text.font.FontWeight.Medium
                                        },
                                        letterSpacing = 0.sp,
                                        color = Color.Unspecified,
                                    ),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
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
            ExpandedRail(selected = selected, onSelect = onSelect, sessionName = sessionName)
        }
        // A rail replaces the bottom bar, so the page beside it clears the
        // system navigation bar and any side cutout on its own.
        Box(
            Modifier
                .weight(1f)
                .fillMaxSize()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.End + WindowInsetsSides.Bottom,
                    ),
                ),
        ) { content() }
    }
}

/** The desktop shell's labelled rail, matching the Flutter companion shell. */
@Composable
private fun ExpandedRail(
    selected: ProxmoxDestination?,
    onSelect: (ProxmoxDestination) -> Unit,
    sessionName: String?,
) {
    val design = homeDesign()
    Column(
        Modifier
            .width(236.dp)
            .fillMaxHeight()
            // Chrome still fills the rail edge to edge; only its content has
            // to clear the system bar and a side cutout.
            .background(design.chrome)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Start + WindowInsetsSides.Bottom,
                ),
            )
            .padding(start = 16.dp, top = 18.dp, end = 16.dp, bottom = 16.dp),
    ) {
        ProxmoxDestination.railDestinations.forEach { destination ->
            val active = destination == selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .clip(if (design.isRack) RoundedCornerShape(6.dp) else RoundedCornerShape(11.dp))
                    .clickable { onSelect(destination) }
                    .background(
                        if (active) design.signal.copy(alpha = 0.10f)
                        else Color.Transparent,
                    )
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RailIcon(
                    destination.glyph,
                    size = if (design.isRack) 20.dp else 18.dp,
                    tint = if (active) design.signal else design.chromeMuted,
                )
                Spacer(Modifier.width(11.dp))
                Text(
                    destination.label,
                    style = design.body.copy(
                        fontSize = 13.sp,
                        fontWeight = if (active) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Normal,
                        color = if (active) design.chromeInk else design.chromeMuted,
                    ),
                    modifier = Modifier.weight(1f),
                )
                if (active) {
                    Box(
                        Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(design.signal),
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (sessionName != null) {
            val shape = if (design.isRack) RoundedCornerShape(6.dp) else RoundedCornerShape(14.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(design.tile)
                    .border(1.dp, design.hairline, shape)
                    // Flutter's line boxes include the 1.45 line height; Compose's
                    // single-line boxes are tighter, so the gaps carry that leading.
                    .padding(start = 12.dp, top = 15.dp, end = 12.dp, bottom = 13.5.dp),
            ) {
                Text(
                    sessionName,
                    style = design.body.copy(fontSize = 12.5.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(9.25.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(design.positive))
                    Spacer(Modifier.width(6.dp))
                    Text("Session active", style = design.body.copy(fontSize = 10.5.sp, color = design.inkMuted))
                }
                Spacer(Modifier.height(8.5.dp))
                Text("Local · this device", style = design.mono.copy(fontSize = 9.sp, lineHeight = 13.sp))
            }
        }

        // The two support actions sit under the session card, at the rail's
        // own weight: a star and a sponsorship, never a banner.
        val uriHandler = LocalUriHandler.current
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RailSupportAction(
                label = "Star",
                glyph = RailGlyph.Star,
                onClick = { runCatching { uriHandler.openUri(SupportLinks.Repository) } },
                modifier = Modifier.weight(1f),
            )
            RailSupportAction(
                label = "Sponsor",
                glyph = RailGlyph.Heart,
                onClick = { runCatching { uriHandler.openUri(SupportLinks.Sponsors) } },
                modifier = Modifier.weight(1f),
                primary = true,
            )
        }
    }
}

/** A compact rail action: the glyph carries the accent, the label stays quiet. */
@Composable
private fun RailSupportAction(
    label: String,
    glyph: RailGlyph,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val design = homeDesign()
    val shape = RoundedCornerShape(design.controlRadius)
    Row(
        modifier
            .heightIn(min = 36.dp)
            .clip(shape)
            .background(if (primary) design.signal else design.tile)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        RailIcon(
            glyph,
            size = 14.dp,
            tint = if (primary) design.onSignal else design.chromeMuted,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = design.body.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
            color = if (primary) design.onSignal else design.chromeInk,
            maxLines = 1,
        )
    }
}

/** Kept beside the shell so previews can show a rail glyph without a nav graph. */
@Composable
internal fun RailGlyphPreview(glyph: RailGlyph) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { RailIcon(glyph) }
}
