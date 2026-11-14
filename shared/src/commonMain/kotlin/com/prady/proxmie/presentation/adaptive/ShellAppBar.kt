package com.prady.proxmie.presentation.adaptive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.domain.connections.ConnectionRecheckResult
import com.prady.proxmie.domain.connections.ConnectionRoute
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.inventory.ResourceRefreshState
import com.prady.proxmie.domain.inventory.needsResourceAccessRecheck
import com.prady.proxmie.presentation.screens.inventory.relative
import com.prady.proxmie.presentation.theme.BentoRackMark
import com.prady.proxmie.presentation.theme.ProxmieWordmark
import com.prady.proxmie.presentation.theme.homeDesign
import kotlinx.coroutines.launch

/**
 * Flutter's global companion app bar: the wordmark, notification history and
 * the active/saved server connection. It belongs to the shell rather than a
 * page, so the controls survive section changes and the Home dashboard no
 * longer has to invent text actions for them.
 */
@Composable
internal fun ShellAppBar(
    connection: LiveConnectionState,
    activeAlertCount: Int,
    onNotifications: () -> Unit,
    onServerSettings: () -> Unit,
    onRecheckConnection: suspend () -> ConnectionRecheckResult?,
    resourceRefresh: ResourceRefreshState,
    onRefreshResources: suspend () -> Unit,
) {
    val design = homeDesign()
    val compact = LocalWindowWidthClass.current == WindowWidthClass.Compact
    Column(
        Modifier
            .fillMaxWidth()
            .background(design.field)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(if (design.isRack) 51.dp else 63.dp)
                .padding(
                    start = if (compact) 12.dp else if (design.isRack) 18.dp else 20.dp,
                    end = if (compact) 6.dp else 14.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BentoRackMark(
                size = when {
                    compact -> 23.dp
                    design.isRack -> 26.dp
                    else -> 29.dp
                },
            )
            Spacer(Modifier.width(8.dp))
            ProxmieWordmark(
                height = when {
                    compact -> 16.dp
                    design.isRack -> 18.5.dp
                    else -> 23.5.dp
                },
            )
            Spacer(Modifier.weight(1f))
            NotificationAction(
                count = activeAlertCount,
                tint = design.chromeInk,
                badge = design.negative,
                onClick = onNotifications,
            )
            Spacer(Modifier.width(2.dp))
            ConnectionAction(
                connection = connection,
                tint = design.chromeInk,
                onServerSettings = onServerSettings,
                onRecheckConnection = onRecheckConnection,
                resourceRefresh = resourceRefresh,
                onRefreshResources = onRefreshResources,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(design.hairline))
    }
}

@Composable
private fun NotificationAction(
    count: Int,
    tint: Color,
    badge: Color,
    onClick: () -> Unit,
) {
    val label = if (count <= 0) {
        "Notifications"
    } else {
        "Notifications, $count ${if (count == 1) "item" else "items"} need attention"
    }
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = label },
        ) {
            BellIcon(tint = tint)
        }
        notificationCountLabel(count)?.let { text ->
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 5.dp, end = 3.dp)
                    .size(16.dp)
                    .background(badge, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 9.sp,
                        lineHeight = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.sp,
                    ),
                )
            }
        }
    }
}

/** Compact count for the badge; null hides it rather than showing a zero. */
internal fun notificationCountLabel(count: Int): String? = when {
    count <= 0 -> null
    count > 99 -> "99+"
    else -> count.toString()
}

@Composable
private fun ConnectionAction(
    connection: LiveConnectionState,
    tint: Color,
    onServerSettings: () -> Unit,
    onRecheckConnection: suspend () -> ConnectionRecheckResult?,
    resourceRefresh: ResourceRefreshState,
    onRefreshResources: suspend () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var recheck by remember { mutableStateOf<ConnectionCheckUi?>(null) }
    val scope = rememberCoroutineScope()
    val design = homeDesign()
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val activeUrl = connection.verification?.activeUrl
    val localRoute = activeUrl != null && activeUrl == connection.saved?.localBackup?.url
    val shownUrl = activeUrl ?: connection.saved?.primary?.url
    val dot = when {
        connection.connected -> design.positive
        connection.busy -> design.signal
        connection.failure != null -> design.warning
        else -> design.inkMuted
    }
    Box(Modifier.widthIn(max = 150.dp)) {
        TextButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(horizontal = 8.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = tint),
            modifier = Modifier.semantics {
                contentDescription = "Server connection details, ${connection.label}"
            },
        ) {
            Box(Modifier.size(8.dp).background(dot, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(
                // The compact bar keeps the full state in its content description;
                // a short visible word avoids an ellipsis at 200% system text.
                if (largeText) {
                    when {
                        connection.connected -> "Linked"
                        connection.busy -> "Busy"
                        else -> "Server"
                    }
                } else {
                    connection.label
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = design.body.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = 260.dp, max = 340.dp),
        ) {
            Column(
                Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    connection.saved?.name ?: "No server selected",
                    style = MaterialTheme.typography.titleMedium,
                )
                shownUrl?.let { url ->
                    Text(
                        when {
                            !connection.connected -> "Saved primary address"
                            localRoute -> "Active · local backup"
                            else -> "Active · primary"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(url, style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    when {
                        connection.saved == null ->
                            "Add your Proxmox server to get started."
                        connection.connected ->
                            "Verified Proxmox VE connection."
                        connection.busy ->
                            "Connecting to the saved server."
                        else ->
                            "Saved connection · currently ${connection.label.lowercase()}."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                connection.failure?.message?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (connection.saved != null) {
                    TextButton(
                        onClick = {
                            recheck = ConnectionCheckUi(
                                running = true,
                                backupAttempted = connection.saved.backupVerified,
                            )
                            scope.launch {
                                val result = onRecheckConnection()
                                recheck = if (result == null) {
                                    ConnectionCheckUi(
                                        success = false,
                                        message = "No saved server is available to check.",
                                    )
                                } else {
                                    ConnectionCheckUi(
                                        route = result.route,
                                        success = result.success,
                                        message = result.failure,
                                        backupAttempted = result.backupAttempted,
                                    )
                                }
                            }
                        },
                        enabled = !connection.busy &&
                            recheck?.running != true &&
                            !resourceRefresh.running,
                        contentPadding = PaddingValues(horizontal = 0.dp),
                    ) {
                        if (recheck?.running == true) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (recheck?.backupAttempted == true) {
                                    "Checking saved routes…"
                                } else {
                                    "Checking primary…"
                                },
                            )
                        } else {
                            Text("Re-check connection")
                        }
                    }
                    recheck?.let { state ->
                        if (state.running) {
                            Text(
                                if (state.backupAttempted) {
                                    "Trying the primary, then the verified local backup."
                                } else {
                                    "Trying the saved primary route."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else if (state.success != null) {
                            val label = state.route?.label ?: "saved"
                            Text(
                                if (state.success) {
                                    "${label.replaceFirstChar { it.uppercase() }} route verified."
                                } else if (state.backupAttempted) {
                                    "Primary and local-backup routes failed."
                                } else {
                                    "${label.replaceFirstChar { it.uppercase() }} route failed."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.success) {
                                    design.positive
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                            if (state.success && state.backupAttempted) {
                                Text(
                                    "The primary did not respond; the verified local backup answered.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (!state.success &&
                                state.message != null &&
                                state.message != connection.failure?.message
                            ) {
                                Text(
                                    state.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                    TextButton(
                        onClick = {
                            scope.launch { onRefreshResources() }
                        },
                        enabled = !connection.busy &&
                            recheck?.running != true &&
                            !resourceRefresh.running,
                        contentPadding = PaddingValues(horizontal = 0.dp),
                    ) {
                        if (resourceRefresh.running) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Refreshing inventory…")
                        } else {
                            Text(resourceRefreshLabel(connection))
                        }
                    }
                    if (resourceRefresh.running) {
                        Text(
                            "Reading the cluster again through the active route.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        resourceRefresh.lastReadAt?.let { readAt ->
                            Text(
                                "Last successful read ${relative(readAt, nowInstant())}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (resourceRefresh.stale) {
                            Text(
                                "Showing the last known resources.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        resourceRefresh.failure?.let { message ->
                            if (message != connection.failure?.message) {
                                Text(
                                    message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
                TextButton(
                    onClick = {
                        expanded = false
                        onServerSettings()
                    },
                    contentPadding = PaddingValues(horizontal = 0.dp),
                ) {
                    Text(if (connection.saved == null) "Add a server" else "Server settings")
                }
            }
        }
    }
}

private fun resourceRefreshLabel(connection: LiveConnectionState): String = when {
    !connection.connected -> "Reconnect and refresh"
    needsResourceAccessRecheck(connection) -> "Recheck access"
    else -> "Refresh now"
}

private data class ConnectionCheckUi(
    val running: Boolean = false,
    val route: ConnectionRoute? = null,
    val success: Boolean? = null,
    val message: String? = null,
    val backupAttempted: Boolean = false,
)

private val ConnectionRoute.label: String
    get() = when (this) {
        ConnectionRoute.primary -> "primary"
        ConnectionRoute.localBackup -> "local-backup"
    }

/**
 * The bell is drawn from the Lucide outline already covered by the bundled
 * ISC notice. Compose Multiplatform has no icon artifact, and this keeps the
 * shell's glyph consistent with the rail icons instead of using an emoji.
 */
@Composable
private fun BellIcon(tint: Color) {
    Canvas(Modifier.size(21.dp)) {
        val extent = size.minDimension
        val factor = extent / 24f
        val stroke = Stroke(
            width = 1.9f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        scale(factor, factor, pivot = Offset.Zero) {
            drawPath(BellBody, tint, style = stroke)
            drawPath(BellClapper, tint, style = stroke)
        }
    }
}

private val BellBody: Path = PathParser()
    .parsePathString("M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9")
    .toPath()

private val BellClapper: Path = PathParser()
    .parsePathString("M10.3 21a1.94 1.94 0 0 0 3.4 0")
    .toPath()
