package com.prady.proxmie.presentation.screens.inventory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.core.common.localMinuteOfDay
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.presentation.theme.homeDesign
import kotlinx.coroutines.delay
import kotlin.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * Home's shared chrome, driven only by [com.prady.proxmie.presentation.theme.HomeDesign]
 * tokens: the freshness line, panel framing, progress tracks, actions and
 * numeral/unit metric cells. Both Home compositions are built from these, so
 * hairlines, mono numerals and signal colours stay identical between styles.
 */
@Composable
fun HomeStatusLine(model: HomeModel, modifier: Modifier = Modifier) {
    val design = homeDesign()
    var now by remember { mutableStateOf(nowInstant()) }
    LaunchedEffect(model.checkedAt, model.fresh) {
        while (true) {
            now = nowInstant()
            delay(10.seconds)
        }
    }
    val colour = when {
        model.failure != null -> design.warning
        model.fresh -> design.positive
        else -> design.inkMuted
    }
    val age = relative(model.checkedAt, now).uppercase()
    val label = when {
        model.failure != null -> "READ FAILED · $age"
        model.fresh -> "LIVE · UPDATED $age"
        else -> "LAST KNOWN · $age"
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(if (design.isRack) 6.dp else 7.dp)
                .clip(CircleShape)
                .background(colour),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            style = design.label.copy(
                color = if (model.failure != null) design.warning else design.inkMuted,
            ),
            maxLines = 1,
        )
        if (model.loading) {
            Spacer(Modifier.width(8.dp))
            Text("READING…", style = design.label.copy(color = design.signal))
        }
    }
}

/** A quiet text action sized for the Home chrome. */
@Composable
fun HomeAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val design = homeDesign()
    Text(
        label.uppercase(),
        style = design.label.copy(color = design.signal),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(design.controlShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

/**
 * One Home panel. Rack squares it off and draws a hairline instrument frame;
 * Bento rounds it and lets the tile sit on the field. Geometry comes from the
 * token set, never from a Material card.
 */
@Composable
fun HomePanelFrame(
    title: String? = null,
    meta: String? = null,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val design = homeDesign()
    val shape = if (design.isRack) design.tileShape else RoundedCornerShape(design.panelCorner)
    Column(
        modifier
            .clip(shape)
            .background(design.tile)
            .border(1.dp, design.hairline, shape)
            .padding(contentPadding),
    ) {
        if (title != null || meta != null || action != null) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (title != null) {
                    Text(
                        if (design.isRack) title.uppercase() else title,
                        style = if (design.isRack) design.label else design.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (meta != null) {
                    Text(meta.uppercase(), style = design.label, maxLines = 1)
                }
                action?.invoke()
            }
            Spacer(Modifier.height(if (design.isRack) 10.dp else 16.dp))
        }
        content()
    }
}

/** Hairline divider, exactly one device-independent pixel of token colour. */
@Composable
fun HomeHairline(modifier: Modifier = Modifier) {
    val design = homeDesign()
    Box(modifier.fillMaxWidth().height(1.dp).background(design.hairline))
}

/** A signal-filled track on the token track, used by every Home metric. */
@Composable
fun HomeTrack(fraction: Double?, modifier: Modifier = Modifier, height: Dp = 4.dp) {
    val design = homeDesign()
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height))
            .background(design.track),
    ) {
        if (fraction != null) {
            Box(
                Modifier
                    .fillMaxWidth(fraction.coerceIn(0.0, 1.0).toFloat())
                    .fillMaxHeight()
                    .background(design.signal),
            )
        }
    }
}

/** A label, a numeral with its own unit style, then a track. */
@Composable
fun HomeMetric(
    label: String,
    value: String,
    unit: String?,
    fraction: Double?,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    val design = homeDesign()
    Column(modifier) {
        Text(label.uppercase(), style = design.label, maxLines = 1)
        Spacer(Modifier.height(if (design.isRack) 7.dp else 4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value,
                style = design.numeral,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!unit.isNullOrEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(
                    unit,
                    style = design.unit,
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
        }
        if (!detail.isNullOrEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                detail,
                style = design.mono.copy(fontSize = 10.sp, lineHeight = 13.sp),
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(if (design.isRack) 10.dp else 10.dp))
        HomeTrack(fraction, height = if (design.isRack) 3.dp else 4.dp)
    }
}

/** The compact Rack caption used above narrow Home content. */
@Composable
fun RackStatusCaption(
    serverName: String,
    connected: Boolean,
    checkedAt: Instant?,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            serverName,
            style = design.body.copy(fontSize = 12.5.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(3.dp).clip(CircleShape).background(design.inkMuted.copy(alpha = .5f)))
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(if (connected) design.positive else design.negative),
        )
        Spacer(Modifier.width(5.dp))
        Text(if (connected) "Online" else "Offline", style = design.label.copy(fontSize = 9.sp))
        checkedAt?.let { readAt ->
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(3.dp).clip(CircleShape).background(design.inkMuted.copy(alpha = .5f)))
            Spacer(Modifier.width(8.dp))
            Text(
                "READ ${rackClock(localMinuteOfDay(readAt))}",
                style = design.label.copy(fontSize = 9.5.sp),
            )
        }
    }
}

private fun rackClock(minuteOfDay: Int): String {
    val hour = (minuteOfDay / 60).toString().padStart(2, '0')
    val minute = (minuteOfDay % 60).toString().padStart(2, '0')
    return "$hour:$minute"
}

/** `22.8` / `of 39.0 GiB` — number and unit split so they can be styled apart. */
fun usedValue(used: Long?): String = if (used == null) "—" else bytes(used).substringBefore(' ')

fun usedUnit(used: Long?, total: Long?): String? =
    if (used == null || total == null) null else "of ${bytes(total)}"
