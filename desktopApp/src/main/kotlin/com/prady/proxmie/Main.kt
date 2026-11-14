package com.prady.proxmie

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.prady.proxmie.data.appearance.AppearanceRepository
import com.prady.proxmie.domain.appearance.isDark
import com.prady.proxmie.platform.initKoinDesktop
import com.prady.proxmie.presentation.App
import com.prady.proxmie.presentation.theme.drawProxmieAppIcon
import org.koin.core.context.GlobalContext

/** Enough pixels for a Retina dock; the artwork itself is vector. */
private const val IconPixels = 512

/**
 * macOS docks draw the image edge to edge, while platform icons keep a margin
 * inside the tile. 0.805 matches the Big Sur icon grid so Proxmie stands the
 * same height as its neighbours instead of swelling past them.
 */
private const val IconCoverage = 0.805f
private const val IconCorner = 0.225f

/**
 * Desktop entry point — same shared [App] as Android and iOS, hosted in a
 * native window. `WindowSizeProvider` adapts the layout to the window size.
 * The Appearance icon field is painted into both the window icon and the
 * macOS dock icon, so switching it in Settings changes the running app.
 */
fun main() {
    initKoinDesktop()
    application {
        val appearance = remember { GlobalContext.get().get<AppearanceRepository>() }
        val preferences by appearance.state.collectAsState()
        val dark = preferences.isDark(systemDark())
        val icon = remember(dark) { iconPainter(dark) }
        LaunchedEffect(dark) { paintDockIcon(dark) }

        val state = rememberWindowState(size = DpSize(1280.dp, 800.dp))
        Window(
            onCloseRequest = ::exitApplication,
            title = "Proxmie",
            state = state,
            icon = icon,
        ) {
            App()
        }
    }
}

/** Rasterises the shared vector tile once per appearance at dock resolution. */
private fun iconBitmap(dark: Boolean): ImageBitmap {
    val pixels = IconPixels
    val bitmap = ImageBitmap(pixels, pixels)
    CanvasDrawScope().draw(
        density = Density(1f),
        layoutDirection = LayoutDirection.Ltr,
        canvas = Canvas(bitmap),
        size = Size(pixels.toFloat(), pixels.toFloat()),
    ) {
        drawProxmieAppIcon(
            dark = dark,
            radiusFraction = IconCorner,
            coverage = IconCoverage,
        )
    }
    return bitmap
}

private fun iconPainter(dark: Boolean): Painter = BitmapPainter(iconBitmap(dark))

/** macOS shows `Window(icon=)` only in the title bar, so also repaint the dock. */
private fun paintDockIcon(dark: Boolean) {
    runCatching {
        val taskbar = java.awt.Taskbar.getTaskbar()
        taskbar.setIconImage(iconBitmap(dark).toAwtImage())
    }
}

/** The system appearance, used when Appearance mode is "system". */
private fun systemDark(): Boolean = runCatching {
    ProcessBuilder("defaults", "read", "-g", "AppleInterfaceStyle")
        .redirectErrorStream(true)
        .start()
        .inputStream
        .bufferedReader()
        .readText()
        .trim()
        .equals("Dark", ignoreCase = true)
}.getOrDefault(false)
