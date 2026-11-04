package com.prady.proxmie.presentation.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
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
