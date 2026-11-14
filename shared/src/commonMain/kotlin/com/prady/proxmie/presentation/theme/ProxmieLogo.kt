package com.prady.proxmie.presentation.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The full Proxmie wordmark in its original colours: brick lettering with the
 * blush dot. Geometry comes from the Flutter `assets/branding/wordmark.svg`
 * (see [BrandWordmark]); no SVG engine is needed at runtime.
 */
@Composable
fun ProxmieWordmark(
    modifier: Modifier = Modifier,
    height: Dp = 32.dp,
    tint: Color? = null,
) {
    BrandArtwork(
        glyphs = BrandWordmark.glyphs,
        designWidth = BrandWordmark.Width,
        designHeight = BrandWordmark.Height,
        label = "Proxmie",
        modifier = modifier.height(height),
        tint = tint,
    )
}

/** The compact P-and-dot launcher mark, same colours as the wordmark. */
@Composable
fun ProxmieMark(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    BrandArtwork(
        glyphs = BrandMark.glyphs,
        designWidth = BrandMark.Width,
        designHeight = BrandMark.Height,
        label = "Proxmie mark",
        modifier = modifier.height(size),
    )
}

/**
 * The final Bento Rack tile: three stacked rack units and one status LED.
 * The field flips to ink in dark mode while the unit colours stay constant,
 * so the same mark sits comfortably on both light and dark rails.
 */
@Composable
fun BentoRackMark(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
) {
    val dark = homeDesign().isDark
    Canvas(
        modifier
            .size(size)
            .semantics { contentDescription = "Proxmie" },
    ) {
        drawBentoRack(dark)
    }
}

private fun DrawScope.drawBentoRack(dark: Boolean) {
    val unit = size.minDimension / 200f
    val field = if (dark) Color(0xFF301C24) else Color(0xFFFFF8F7)
    val middle = if (dark) Color(0xFFFFF8F7) else Color(0xFF301C24)
    val slotOnDark = if (dark) Color(0xFF301C24) else Color(0xFFFFF8F7)

    drawRoundRect(field, cornerRadius = CornerRadius(46f * unit))
    fun bar(x: Float, y: Float, width: Float, height: Float, color: Color) {
        drawRoundRect(
            color = color,
            topLeft = Offset(x * unit, y * unit),
            size = Size(width * unit, height * unit),
            cornerRadius = CornerRadius(13f * unit),
        )
    }
    fun slot(x: Float, y: Float, width: Float, color: Color, alpha: Float) {
        drawRoundRect(
            color = color.copy(alpha = alpha),
            topLeft = Offset(x * unit, y * unit),
            size = Size(width * unit, 8f * unit),
            cornerRadius = CornerRadius(4f * unit),
        )
    }

    bar(30f, 28f, 140f, 38f, Color(0xFFBB3A29))
    bar(28f, 81f, 144f, 38f, middle)
    bar(30f, 134f, 140f, 38f, Color(0xFFCC768F))
    slot(46f, 43f, 44f, slotOnDark, 0.42f)
    slot(46f, 96f, 56f, slotOnDark, if (dark) 0.35f else 0.28f)
    slot(46f, 149f, 44f, slotOnDark, 0.38f)
    drawCircle(Color(0xFFCC768F), radius = 9f * unit, center = Offset(153f * unit, 100f * unit))
}

@Composable
private fun BrandArtwork(
    glyphs: List<BrandGlyph>,
    designWidth: Float,
    designHeight: Float,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color? = null,
) {
    val paths = remember(glyphs, tint) {
        glyphs.map { glyph ->
            PathParser().parsePathString(glyph.path).toPath() to (tint ?: Color(glyph.color))
        }
    }
    Canvas(
        modifier
            .aspectRatio(designWidth / designHeight)
            .semantics { contentDescription = label },
    ) {
        // Uniform scale from the design space, anchored at the top-left.
        val factor = size.height / designHeight
        scale(factor, factor, pivot = Offset.Zero) {
            paths.forEach { (path: Path, color: Color) -> drawPath(path = path, color = color) }
        }
    }
}
