package com.prady.proxmie.presentation.adaptive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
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
            ConnectionAction(
                connection = connection,
                tint = design.chromeInk,
                onServerSettings = onServerSettings,
                onRecheckConnection = onRecheckConnection,
                resourceRefresh = resourceRefresh,
                onRefreshResources = onRefreshResources,
            )
            Spacer(Modifier.width(2.dp))
            NotificationAction(
                count = activeAlertCount,
                tint = design.chromeInk,
                badge = design.negative,
                onClick = onNotifications,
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
    // Green when the route is verified, red when a saved server cannot be
    // reached, the signal colour while a check runs, and quiet grey before any
    // server exists. The word is gone, so the glyph and its colour carry the
    // state; the content description still spells it out for screen readers.
    val statusColour = when {
        connection.connected -> design.positive
        connection.busy -> design.signal
        connection.saved != null -> design.negative
        else -> design.inkMuted
    }
    val linked = connection.connected || connection.busy
    Box(Modifier.widthIn(max = 150.dp)) {
        Box(
            Modifier
                .size(40.dp)
                .clip(design.controlShape)
                .clickable { expanded = true }
                .semantics {
                    role = Role.Button
                    contentDescription =
                        "Server connection, ${connection.label}. Opens connection details."
                },
            contentAlignment = Alignment.Center,
        ) {
            ConnectionLinkIcon(linked = linked, tint = statusColour)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = 320.dp, max = 380.dp),
        ) {
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(design.controlShape)
                            .background(design.tileMuted)
                            .border(1.dp, design.hairline, design.controlShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        ConnectionMenuIcon(ConnectionMenuGlyph.Server, tint = design.ink)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            connection.saved?.name ?: "No server selected",
                            style = design.title.copy(fontSize = 16.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(6.dp).background(statusColour, CircleShape))
                            Text(
                                connection.label,
                                style = design.mono.copy(
                                    fontSize = 10.sp,
                                    color = if (connection.connected) {
                                        design.positive
                                    } else {
                                        design.inkMuted
                                    },
                                ),
                            )
                            if (localRoute) {
                                Text(
                                    "· local backup",
                                    style = design.mono.copy(
                                        fontSize = 9.5.sp,
                                        color = design.inkMuted,
                                    ),
                                )
                            }
                        }
                    }
                }

                shownUrl?.let { url ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(design.controlShape)
                            .background(design.tileMuted)
                            .border(1.dp, design.hairline, design.controlShape)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            if (!connection.connected) {
                                "PRIMARY ADDRESS"
                            } else if (localRoute) {
                                "ACTIVE ROUTE · LOCAL BACKUP"
                            } else {
                                "ACTIVE ROUTE"
                            },
                            style = design.label.copy(fontSize = 8.5.sp),
                        )
                        Text(
                            url,
                            style = design.mono.copy(fontSize = 10.5.sp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // A verified route needs no sentence: the header already says
                // Connected and the actions below are self-explanatory. Only
                // states the user has to act on get a line here.
                val statusNote = when {
                    connection.saved == null -> "Add your Proxmox server to get started."
                    connection.busy -> "Connecting to the saved server."
                    connection.connected -> null
                    else -> "Saved connection · currently ${connection.label.lowercase()}."
                }
                statusNote?.let { note ->
                    Text(
                        note,
                        style = design.body.copy(fontSize = 11.sp, color = design.inkMuted),
                    )
                }
                connection.failure?.message?.let { message ->
                    ConnectionMenuNotice(message)
                }
                if (connection.saved != null) {
                    ConnectionMenuDivider()
                    ConnectionMenuAction(
                        glyph = ConnectionMenuGlyph.Refresh,
                        title = "Refresh connection",
                        subtitle = when {
                            recheck?.running == true && recheck?.backupAttempted == true ->
                                "Checking the primary, then the verified local backup."
                            recheck?.running == true ->
                                "Checking the active route."
                            resourceRefresh.running ->
                                "Reading nodes, guests and storage again."
                            else -> resourceRefresh.lastReadAt?.let { readAt ->
                                "Last successful read ${relative(readAt, nowInstant())}. Verifies the route first."
                            } ?: "Verify the active route, then read nodes, guests and storage."
                        },
                        loading = recheck?.running == true || resourceRefresh.running,
                        enabled = !connection.busy &&
                            recheck?.running != true &&
                            !resourceRefresh.running,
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
                                if (result?.success == true) {
                                    onRefreshResources()
                                }
                            }
                        },
                    )
                    recheck?.let { state ->
                        if (state.success != null) {
                            val label = state.route?.label ?: "saved"
                            ConnectionMenuStatus(
                                text = if (state.success) {
                                    "${label.replaceFirstChar { it.uppercase() }} route verified."
                                } else if (state.backupAttempted) {
                                    "Primary and local-backup routes failed."
                                } else {
                                    "${label.replaceFirstChar { it.uppercase() }} route failed."
                                },
                                positive = state.success,
                            )
                            if (state.success && state.backupAttempted) {
                                Text(
                                    "The primary did not respond; the verified local backup answered.",
                                    style = design.body.copy(fontSize = 10.5.sp, color = design.inkMuted),
                                )
                            }
                            if (!state.success &&
                                state.message != null &&
                                state.message != connection.failure?.message
                            ) {
                                ConnectionMenuNotice(state.message)
                            }
                        }
                    }
                    if (!resourceRefresh.running) {
                        if (resourceRefresh.stale) {
                            ConnectionMenuStatus(
                                text = "Showing the last known resources.",
                                positive = false,
                                muted = true,
                            )
                        }
                        resourceRefresh.failure?.let { message ->
                            if (message != connection.failure?.message) {
                                ConnectionMenuNotice(message)
                            }
                        }
                    }
                }
                ConnectionMenuDivider()
                ConnectionMenuAction(
                    glyph = ConnectionMenuGlyph.Settings,
                    title = if (connection.saved == null) "Add a server" else "Server settings",
                    subtitle = if (connection.saved == null) {
                        "Choose the Proxmox host Proxmie should read."
                    } else {
                        "Manage this server, its address and credentials."
                    },
                    onClick = {
                        expanded = false
                        onServerSettings()
                    },
                )
            }
        }
    }
}

private enum class ConnectionMenuGlyph { Server, Refresh, Settings }

/** One full-width action row with a glyph, a reason and a quiet chevron. */
@Composable
private fun ConnectionMenuAction(
    glyph: ConnectionMenuGlyph,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val design = homeDesign()
    val shape = design.controlShape
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .alpha(if (enabled) 1f else .45f)
            .clickable(
                enabled = enabled && !loading,
                role = androidx.compose.ui.semantics.Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(shape)
                .background(design.tileMuted)
                .border(1.dp, design.hairline, shape),
            contentAlignment = Alignment.Center,
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                ConnectionMenuIcon(glyph, tint = design.inkMuted)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = design.body.copy(
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = design.body.copy(fontSize = 10.5.sp, color = design.inkMuted),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            "›",
            style = design.title.copy(fontSize = 14.sp, color = design.inkMuted),
        )
    }
}

@Composable
private fun ConnectionMenuDivider() {
    val design = homeDesign()
    Box(Modifier.fillMaxWidth().height(1.dp).background(design.hairline))
}

@Composable
private fun ConnectionMenuStatus(text: String, positive: Boolean, muted: Boolean = false) {
    val design = homeDesign()
    val tone = when {
        muted -> design.inkMuted
        positive -> design.positive
        else -> design.negative
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).background(tone, CircleShape))
        Text(
            text,
            style = design.body.copy(fontSize = 10.5.sp, color = tone),
        )
    }
}

@Composable
private fun ConnectionMenuNotice(message: String) {
    val design = homeDesign()
    val shape = design.controlShape
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(design.negative.copy(alpha = .08f))
            .border(1.dp, design.negative.copy(alpha = .22f), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            message,
            style = design.body.copy(fontSize = 10.5.sp, color = design.negative),
        )
    }
}

/**
 * The connection mark: two interlocked links while the route is live, the same
 * links pulled apart with a break through the gap when a saved server cannot be
 * reached. Colour repeats the state so it never depends on the shape alone.
 */
@Composable
private fun ConnectionLinkIcon(linked: Boolean, tint: Color) {
    Canvas(Modifier.size(18.dp)) {
        val side = size.width
        val strokeWidth = side * 0.085f
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val capsuleHeight = side * 0.26f
        val capsuleWidth = side * 0.40f
        val top = (side - capsuleHeight) / 2f
        val corner = CornerRadius(capsuleHeight / 2f)
        rotate(degrees = -45f, pivot = Offset(side / 2f, side / 2f)) {
            val leftX = if (linked) side * 0.115f else side * 0.02f
            val rightX = if (linked) side * 0.485f else side * 0.58f
            drawRoundRect(
                color = tint,
                topLeft = Offset(leftX, top),
                size = Size(capsuleWidth, capsuleHeight),
                cornerRadius = corner,
                style = stroke,
            )
            drawRoundRect(
                color = tint,
                topLeft = Offset(rightX, top),
                size = Size(capsuleWidth, capsuleHeight),
                cornerRadius = corner,
                style = stroke,
            )
            if (!linked) {
                drawLine(
                    color = tint,
                    start = Offset(side * 0.5f, top - side * 0.07f),
                    end = Offset(side * 0.5f, top + capsuleHeight + side * 0.07f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
private fun ConnectionMenuIcon(glyph: ConnectionMenuGlyph, tint: Color) {
    Canvas(Modifier.size(17.dp)) {
        val w = size.width
        val h = size.height
        val unit = w / 17f
        val stroke = Stroke(
            width = 1.4.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        when (glyph) {
            ConnectionMenuGlyph.Server -> {
                val left = w * .13f
                val width = w * .74f
                val height = h * .17f
                listOf(.14f, .41f, .68f).forEach { y ->
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(left, h * y),
                        size = Size(width, height),
                        cornerRadius = CornerRadius(1.2f * unit),
                        style = stroke,
                    )
                }
            }

            ConnectionMenuGlyph.Refresh -> {
                drawArc(
                    color = tint,
                    startAngle = -45f,
                    sweepAngle = 285f,
                    useCenter = false,
                    topLeft = Offset(w * .18f, h * .18f),
                    size = Size(w * .64f, h * .64f),
                    style = stroke,
                )
                drawLine(tint, Offset(w * .78f, h * .16f), Offset(w * .8f, h * .36f), 1.4.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(w * .8f, h * .36f), Offset(w * .61f, h * .31f), 1.4.dp.toPx(), StrokeCap.Round)
            }

            ConnectionMenuGlyph.Settings -> {
                listOf(.3f to .38f, .5f to .63f, .7f to .45f).forEach { (y, knob) ->
                    drawLine(
                        color = tint,
                        start = Offset(w * .13f, h * y),
                        end = Offset(w * .87f, h * y),
                        strokeWidth = 1.4.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(
                        color = tint,
                        radius = 1.7f * unit,
                        center = Offset(w * knob, h * y),
                    )
                }
            }
        }
    }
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
