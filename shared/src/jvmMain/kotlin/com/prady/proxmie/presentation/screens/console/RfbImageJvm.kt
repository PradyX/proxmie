package com.prady.proxmie.presentation.screens.console

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

actual fun framebufferImage(pixels: IntArray, width: Int, height: Int): ImageBitmap {
    // Skia wants blue, green, red, alpha in memory; the client stores ARGB ints.
    val bytes = ByteArray(pixels.size * 4)
    var at = 0
    for (pixel in pixels) {
        bytes[at++] = (pixel and 0xff).toByte()
        bytes[at++] = ((pixel shr 8) and 0xff).toByte()
        bytes[at++] = ((pixel shr 16) and 0xff).toByte()
        bytes[at++] = ((pixel ushr 24) and 0xff).toByte()
    }
    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
    return Image.makeRaster(info, bytes, width * 4).toComposeImageBitmap()
}
