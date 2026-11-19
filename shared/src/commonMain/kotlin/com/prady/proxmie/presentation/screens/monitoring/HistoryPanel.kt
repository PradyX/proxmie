package com.prady.proxmie.presentation.screens.monitoring

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.domain.companion.clock
import com.prady.proxmie.domain.monitoring.RrdHistory
import com.prady.proxmie.domain.monitoring.RrdMetric
import com.prady.proxmie.domain.monitoring.RrdPoint
import com.prady.proxmie.domain.monitoring.RrdSeries
import com.prady.proxmie.domain.monitoring.RrdTimeframe
import com.prady.proxmie.domain.monitoring.formatRrdAxis
import com.prady.proxmie.domain.monitoring.formatRrdValue
import com.prady.proxmie.domain.monitoring.reportedRuns
import com.prady.proxmie.domain.monitoring.rrdAxisMaximum
import com.prady.proxmie.presentation.screens.operations.GuestDetailPanel
import com.prady.proxmie.presentation.theme.homeDesign
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The newest reading from the guest page's two-second read. It is an
 * instantaneous sample, so it is drawn as a ring on the right edge and named in
 * the copy: the line behind it stays the server's minute-by-minute RRD.
 */
data class RrdLiveRead(val cpu: Double?, val memory: Double?) {
    fun fraction(metric: RrdMetric): Double? = when (metric) {
        RrdMetric.cpu -> cpu
        RrdMetric.memory -> memory
        else -> null
    }
}

/**
 * Server RRD history for one node or guest. The charts are drawn with the
 * project's tokens: one line for CPU and memory, one per direction for network
 * and disk, a missing sample left as a gap, and the range stated in words. A
 * failed refresh keeps the last successful range on screen, labelled. A guest
 * page also passes its two-second read, which becomes the charts' right edge.
 */
@Composable
fun RrdHistoryPanel(
    state: HistoryUiState,
    onSelectTimeframe: (RrdTimeframe) -> Unit,
    onRetry: () -> Unit,
    live: RrdLiveRead? = null,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    GuestDetailPanel(
        title = "History",
        meta = historyMeta(state),
        modifier = modifier,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RrdTimeframe.entries.forEach { timeframe ->
                    RrdTimeframeChip(
                        timeframe = timeframe,
                        selected = state.timeframe == timeframe,
                        onClick = { onSelectTimeframe(timeframe) },
                    )
                }
            }
            Text(
                "Server-recorded ${state.timeframe.description}. A gap is a sample the " +
                    "server did not report; it is never drawn as zero.",
                style = design.body.copy(
                    fontSize = 11.sp,
                    lineHeight = 14.5.sp,
                    color = design.inkMuted,
                ),
            )
            if (live != null) {
                Text(
                    "CPU and memory end on the two-second live read, marked with a " +
                        "ring; the line behind it is server RRD.",
                    style = design.body.copy(
                        fontSize = 11.sp,
                        lineHeight = 14.5.sp,
                        color = design.inkMuted,
                    ),
                )
            }
            state.failure?.let { message ->
                Text(
                    message,
                    style = design.body.copy(fontSize = 11.sp, color = MaterialTheme.colorScheme.error),
                )
                TextButton(onClick = onRetry) { Text("Try again") }
            }
            if (state.loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            val history = state.history
            when {
                history == null && !state.loading && state.failure == null -> Text(
                    "No history has been read yet.",
                    style = design.body.copy(color = design.inkMuted),
                )

                history != null && !history.hasData && !state.loading -> Text(
                    "The server returned no samples for ${state.timeframe.description}. " +
                        "Its RRD may not cover this range yet.",
                    style = design.body.copy(color = design.inkMuted),
                )

                history != null -> {
                    chartGroups.forEach { group ->
                        RrdChart(group = group, history = history, live = live)
                    }
                    historyFooter(state, history)?.let { note ->
                        Text(
                            note,
                            style = design.unit.copy(fontSize = 10.sp, color = design.inkMuted),
                        )
                    }
                }
            }
        }
    }
}

/**
 * How often an open range is re-read: the same two-second beat as the guest's
 * live read, so the whole page is one cadence. Proxmox records an RRD sample
 * about once a minute, so the line moves when the server writes a point; the
 * read stamp carries seconds, so the read itself is visible meanwhile.
 */
val HistoryRefreshInterval: Duration = 2.seconds

/**
 * Keeps the history panel honest while it is on screen: re-reads the shown
 * range every [HistoryRefreshInterval]. It starts and stops with the page, so
 * leaving the screen stops the reads.
 */
@Composable
fun HistoryAutoRefresh(onRefresh: () -> Unit, target: Any?) {
    LaunchedEffect(target) {
        while (true) {
            delay(HistoryRefreshInterval)
            onRefresh()
        }
    }
}

/** The panel's own line: what is charted and when it was last read. */
private fun historyMeta(state: HistoryUiState): String {
    val readAt = state.readAt ?: return "Server RRD"
    return "Server RRD · ${readStamp(readAt)} UTC"
}

/** `HH:MM:SS` of a read, so a two-second cadence is visible on screen. */
private fun readStamp(instant: Instant): String {
    val text = instant.toString()
    val start = text.indexOf('T')
    return if (start < 0) text else text.substring(start + 1).take(8)
}

private fun historyFooter(state: HistoryUiState, history: RrdHistory): String? {
    val readAt = state.readAt
    return when {
        state.stale && readAt != null ->
            "Showing the last successful read at ${clock(readAt)} UTC; the newest refresh failed."

        state.stale -> "Showing the last successful read; the newest refresh failed."
        history.partial -> "${history.skippedPoints} sample" +
            (if (history.skippedPoints == 1) "" else "s") +
            " carried no usable value and stay gaps."
        else -> null
    }
}

@Composable
private fun RrdTimeframeChip(
    timeframe: RrdTimeframe,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val design = homeDesign()
    Box(
        Modifier
            .heightIn(min = 32.dp)
            .clip(design.controlShape)
            .background(if (selected) design.signal else design.tileMuted)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics { contentDescription = timeframe.description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            timeframe.chipLabel,
            style = design.label.copy(
                fontSize = 10.sp,
                color = if (selected) Color.White else design.inkMuted,
            ),
        )
    }
}

private data class ChartGroup(val title: String, val metrics: List<RrdMetric>)

private val chartGroups = listOf(
    ChartGroup("CPU", listOf(RrdMetric.cpu)),
    ChartGroup("Memory", listOf(RrdMetric.memory)),
    ChartGroup("Network", listOf(RrdMetric.netIn, RrdMetric.netOut)),
    ChartGroup("Disk I/O", listOf(RrdMetric.diskRead, RrdMetric.diskWrite)),
)

@Composable
private fun RrdChart(group: ChartGroup, history: RrdHistory, live: RrdLiveRead?) {
    val design = homeDesign()
    val series = group.metrics.mapNotNull { history.series(it) }.filter { it.points.isNotEmpty() }
    if (series.isEmpty()) return
    val liveValue = live?.fraction(series.first().metric)
    // Only the charted metric takes the live sample; network and disk have no
    // equivalent in the two-second status read, so they stay pure RRD.
    val drawn = if (liveValue == null) {
        series
    } else {
        val first = series.first()
        listOf(first.copy(points = first.points + RrdPoint(first.points.last().time, liveValue))) +
            series.drop(1)
    }
    val axis = rrdAxisMaximum(drawn)
    val count = drawn.maxOf { it.points.size }
    val summary = drawn.joinToString(" · ") { chartSeries ->
        "${chartSeries.metric.label} ${formatRrdValue(chartSeries.latest, chartSeries.metric.unit)}"
    }

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                group.title.uppercase(),
                style = design.label.copy(fontSize = 9.sp),
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Text(
                summary,
                style = design.mono.copy(fontSize = 10.sp, color = design.ink),
                maxLines = 1,
            )
        }
        Text(
            "0 – ${formatRrdAxis(axis, series.first().metric.unit)}",
            style = design.unit.copy(fontSize = 9.sp, color = design.inkMuted),
            maxLines = 1,
        )
        Spacer(Modifier.height(4.dp))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(76.dp)
                .semantics { contentDescription = "${group.title} history: $summary" },
        ) {
            val width = size.width
            val height = size.height
            for (fraction in listOf(0f, 0.5f, 1f)) {
                drawLine(
                    color = design.hairline,
                    start = Offset(0f, height * fraction),
                    end = Offset(width, height * fraction),
                    strokeWidth = 1f,
                )
            }
            fun xOf(index: Int): Float =
                if (count <= 1) 0f else width * index / (count - 1).toFloat()

            fun yOf(value: Double): Float =
                height - (value / axis).coerceIn(0.0, 1.0).toFloat() * height

            drawn.forEachIndexed { seriesIndex, chartSeries ->
                val color = if (seriesIndex == 0) design.signal else design.inkMuted
                for (run in chartSeries.reportedRuns()) {
                    if (run.first == run.last) {
                        val value = chartSeries.points[run.first].value ?: continue
                        drawCircle(
                            color = color,
                            radius = 2.5.dp.toPx(),
                            center = Offset(xOf(run.first), yOf(value)),
                        )
                        continue
                    }
                    val line = Path()
                    var started = false
                    for (index in run) {
                        val value = chartSeries.points[index].value ?: continue
                        val x = xOf(index)
                        val y = yOf(value)
                        if (started) line.lineTo(x, y) else {
                            line.moveTo(x, y)
                            started = true
                        }
                    }
                    if (!started) continue
                    val area = Path().apply {
                        addPath(line)
                        lineTo(xOf(run.last), height)
                        lineTo(xOf(run.first), height)
                        close()
                    }
                    drawPath(area, color.copy(alpha = 0.10f))
                    drawPath(
                        line,
                        color,
                        style = Stroke(
                            width = 1.6.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
                // The live sample is a ring, so it never passes for an RRD point.
                if (seriesIndex == 0 && liveValue != null) {
                    val center = Offset(xOf(chartSeries.points.lastIndex), yOf(liveValue))
                    drawCircle(color = color, radius = 3.4.dp.toPx(), center = center)
                    drawCircle(color = design.tile, radius = 1.7.dp.toPx(), center = center)
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        series.forEachIndexed { index, chartSeries ->
            RrdSeriesReadout(
                series = chartSeries,
                color = if (index == 0) design.signal else design.inkMuted,
                live = if (index == 0) liveValue else null,
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun RrdSeriesReadout(series: RrdSeries, color: Color, live: Double? = null) {
    val design = homeDesign()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).background(color))
        Text(
            "${series.metric.label} · avg ${formatRrdValue(series.average, series.metric.unit)}" +
                " · max ${formatRrdValue(series.maximum, series.metric.unit)}" +
                (live?.let { " · now ${formatRrdValue(it, series.metric.unit)}" } ?: ""),
            style = design.unit.copy(fontSize = 10.sp, color = design.inkMuted),
            maxLines = 1,
        )
    }
}
