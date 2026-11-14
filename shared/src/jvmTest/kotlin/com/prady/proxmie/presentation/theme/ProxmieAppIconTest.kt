package com.prady.proxmie.presentation.theme

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The launcher tile is one shared vector renderer feeding Android, macOS and
 * any preview, so this checks both appearance variants.
 */
class ProxmieAppIconTest {

    private fun render(dark: Boolean, pixels: Int): ImageBitmap {
        val bitmap = ImageBitmap(pixels, pixels)
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = Canvas(bitmap),
            size = Size(pixels.toFloat(), pixels.toFloat()),
        ) {
            drawProxmieAppIcon(dark = dark)
        }
        return bitmap
    }

    @Test
    fun bothVariantsPaintTheRackUnitsAndStatusLed() {
        listOf(false, true).forEach { dark ->
            val map = render(dark, 128).toPixelMap()
            val seen = buildSet {
                for (y in 0 until 128) {
                    for (x in 0 until 128) add(map[x, y].value)
                }
            }
            assertTrue(Color(0xFFBB3A29).value in seen, "dark=$dark: brick unit missing")
            assertTrue(Color(0xFFCC768F).value in seen, "dark=$dark: rose unit or LED missing")
            assertTrue(map[0, 0].alpha < 0.01f, "dark=$dark: rounded corner should be clear")
        }
    }

    @Test
    fun darkModeUsesAnInkField() {
        val light = render(dark = false, 128).toPixelMap()
        val dark = render(dark = true, 128).toPixelMap()
        assertTrue(light[64, 64].value != dark[64, 64].value, "the middle unit must change with appearance")
        assertTrue(dark[15, 64].value != Color(0xFFFFF8F7).value, "dark field should not stay cream")
    }

    /** The macOS dock draws at full tile height, so the tile keeps a margin. */
    @Test
    fun writesDockPreview() {
        val pixels = 1024
        val bitmap = ImageBitmap(pixels, pixels)
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = Canvas(bitmap),
            size = Size(pixels.toFloat(), pixels.toFloat()),
        ) {
            drawProxmieAppIcon(dark = false, radiusFraction = 0.225f, coverage = 0.805f)
        }
        val map = bitmap.toPixelMap()
        assertTrue(map[0, 0].alpha < 0.01f, "dock icon corner must stay clear")
        assertTrue(map[pixels / 2, pixels / 2].alpha > 0.99f, "dock tile must cover the centre")
        assertTrue(map[4, pixels / 2].alpha < 0.01f, "dock icon needs a margin")
        runCatching {
            val dir = File(System.getProperty("java.io.tmpdir"), "proxmie-test-icons")
                .apply { mkdirs() }
            ImageIO.write(bitmap.toAwtImage(), "png", File(dir, "dock.png"))
        }
    }

    @Test
    fun writesReviewImages() {
        // Temporary storage: review images must not land in the repository.
        val dir = File(System.getProperty("java.io.tmpdir"), "proxmie-test-icons").apply { mkdirs() }
        listOf(false, true).forEach { dark ->
            runCatching {
                ImageIO.write(
                    render(dark, 512).toAwtImage(),
                    "png",
                    File(dir, if (dark) "bento-rack-dark.png" else "bento-rack.png"),
                )
            }
        }
    }
}
