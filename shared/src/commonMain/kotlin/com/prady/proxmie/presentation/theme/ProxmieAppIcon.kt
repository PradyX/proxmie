package com.prady.proxmie.presentation.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val Cream = Color(0xFFFFF8F7)
private val Ink = Color(0xFF301C24)
private val Brick = Color(0xFFBB3A29)
private val Rose = Color(0xFFCC768F)

/**
 * The final Bento Rack icon: three stacked rack units and one status LED.
 * The tile flips to ink in dark mode while the unit colours stay constant, so
 * the same mark works on light and dark surfaces.
 *
 * @param coverage share of the canvas the tile occupies. Launchers and previews
 *   fill it (1f); the macOS dock passes less than 1 so the tile sits inside the
 *   platform's icon grid like every other app.
 */
fun DrawScope.drawProxmieAppIcon(
    dark: Boolean = false,
    radiusFraction: Float = 0.26f,
    coverage: Float = 1f,
) {
    val side = size.minDimension * coverage
    val inset = Offset((size.width - side) / 2f, (size.height - side) / 2f)
    val unit = side / 200f
    val field = if (dark) Ink else Cream
    val middle = if (dark) Cream else Ink
    val slotOnDark = if (dark) Ink else Cream

    drawRoundRect(
        color = field,
        topLeft = inset,
        size = Size(side, side),
        cornerRadius = CornerRadius(side * radiusFraction, side * radiusFraction),
    )
    fun bar(x: Float, y: Float, width: Float, height: Float, color: Color) {
        drawRoundRect(
            color = color,
            topLeft = Offset(inset.x + x * unit, inset.y + y * unit),
            size = Size(width * unit, height * unit),
            cornerRadius = CornerRadius(13f * unit),
        )
    }
    fun slot(x: Float, y: Float, width: Float, color: Color, alpha: Float) {
        drawRoundRect(
            color = color.copy(alpha = alpha),
            topLeft = Offset(inset.x + x * unit, inset.y + y * unit),
            size = Size(width * unit, 8f * unit),
            cornerRadius = CornerRadius(4f * unit),
        )
    }

    bar(30f, 28f, 140f, 38f, Brick)
    bar(28f, 81f, 144f, 38f, middle)
    bar(30f, 134f, 140f, 38f, Rose)
    slot(46f, 43f, 44f, slotOnDark, 0.42f)
    slot(46f, 96f, 56f, slotOnDark, if (dark) 0.35f else 0.28f)
    slot(46f, 149f, 44f, slotOnDark, 0.38f)
    drawCircle(
        color = Rose,
        radius = 9f * unit,
        center = Offset(inset.x + 153f * unit, inset.y + 100f * unit),
    )
}

/** The launcher tile as a Compose element. */
@Composable
fun ProxmieAppIcon(
    size: Dp = 44.dp,
    dark: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier
            .size(size)
            .semantics { contentDescription = "Proxmie icon" },
    ) {
        drawProxmieAppIcon(dark = dark)
    }
}
