package com.prady.proxmie.presentation.navigation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Rail glyphs, taken from [Lucide](https://lucide.dev) (ISC licence, see
 * `LICENSES/lucide-isc.txt`). Each glyph is the upstream 24×24 stroke geometry
 * kept as path data and drawn with Compose — Compose Multiplatform ships no SVG
 * renderer, and this project deliberately carries no icon artifacts, so the
 * shapes are bundled as vectors instead of `.svg` assets.
 */
enum class RailGlyph(internal val paths: List<String>, internal val fills: Boolean = false) {
    /** lucide `house` */
    Home(
        listOf(
            "M15 21v-8a1 1 0 0 0-1-1h-4a1 1 0 0 0-1 1v8",
            "M3 10a2 2 0 0 1 .709-1.528l7-5.999a2 2 0 0 1 2.582 0l7 5.999A2 2 0 0 1 21 10v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
        ),
    ),

    /** lucide `activity` */
    Activity(listOf("M22 12h-4l-3 9L9 3l-3 9H2")),

    /** lucide `terminal` */
    Terminal(listOf("m4 17 6-6-6-6", "M12 19h8")),

    /** lucide `layout-grid`, Flutter's VMs & LXCs rail glyph. */
    Guests(
        listOf(
            "M4 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z",
            "M15 3h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z",
            "M4 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z",
            "M15 14h5a1 1 0 0 1 1 1v5a1 1 0 0 1-1 1h-5a1 1 0 0 1-1-1v-5a1 1 0 0 1 1-1z",
        ),
    ),

    /** lucide `square-terminal`, Flutter's Scripts rail glyph. */
    SquareTerminal(
        listOf(
            "m7 11 2-2-2-2",
            "M11 13h4",
            "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z",
        ),
    ),

    /** lucide `scroll-text` */
    Script(
        listOf(
            "M15 12h-5",
            "M15 8h-5",
            "M19 17V5a2 2 0 0 0-2-2H4",
            "M8 21h12a2 2 0 0 0 2-2v-1a1 1 0 0 0-1-1H11a1 1 0 0 0-1 1v1a2 2 0 1 1-4 0V5a2 2 0 1 0-4 0v2a1 1 0 0 0 1 1h3",
        ),
    ),

    /** lucide `history` */
    History(
        listOf(
            "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8",
            "M3 3v5h5",
            "M12 7v5l4 2",
        ),
    ),

    /** lucide `sliders-horizontal` */
    Settings(
        listOf(
            "M10 5H3",
            "M12 19H3",
            "M14 3v4",
            "M16 17v4",
            "M21 12h-9",
            "M21 19h-5",
            "M21 5h-7",
            "M8 10v4",
            "M8 12H3",
        ),
    ),

    /** lucide `star`, the rail's Star action. */
    Star(
        listOf(
            "M11.525 2.295a.53.53 0 0 1 .95 0l2.31 4.679a2.123 2.123 0 0 0 " +
                "1.595 1.16l5.166.756a.53.53 0 0 1 .294.904l-3.736 3.638a2.123 " +
                "2.123 0 0 0-.611 1.878l.882 5.14a.53.53 0 0 1-.771.56l-4.618-2.428a2.122 " +
                "2.122 0 0 0-1.973 0L6.396 21.01a.53.53 0 0 1-.77-.56l.881-5.139a2.122 " +
                "2.122 0 0 0-.611-1.879L2.16 9.795a.53.53 0 0 1 .294-.906l5.165-.755a2.122 " +
                "2.122 0 0 0 1.597-1.16z",
        ),
    ),

    /** lucide `heart`, the rail's Sponsor action. */
    Heart(
        listOf(
            "M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2" +
                "-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z",
        ),
    ),

    /** lucide `server`, Flutter's Nodes rail glyph. */
    Server(
        listOf(
            "M4 2h16a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z",
            "M4 14h16a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2v-4a2 2 0 0 1 2-2z",
            "M6 6h.01",
            "M6 18h.01",
        ),
    ),
}

/**
 * Draws [glyph] as a stroked 24dp icon, tinted with the current content colour.
 */
@Composable
fun RailIcon(
    glyph: RailGlyph,
    modifier: Modifier = Modifier,
    tint: Color = androidx.compose.material3.LocalContentColor.current,
    size: Dp = 24.dp,
) {
    val parsed = remember(glyph) { glyph.paths.map { PathParser().parsePathString(it).toPath() } }
    Canvas(modifier.size(size)) {
        val factor = this.size.minDimension / 24f
        val stroke = Stroke(
            width = 2f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        scale(factor, factor, pivot = Offset.Zero) {
            parsed.forEach { path: Path ->
                if (glyph.fills) {
                    drawPath(path, tint)
                } else {
                    drawPath(path, tint, style = stroke)
                }
            }
        }
    }
}
