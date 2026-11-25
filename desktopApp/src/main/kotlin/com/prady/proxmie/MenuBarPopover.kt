package com.prady.proxmie

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import com.prady.proxmie.data.appearance.AppearanceRepository
import com.prady.proxmie.domain.appearance.isDark
import com.prady.proxmie.presentation.desktop.MenuBarPanel
import com.prady.proxmie.presentation.desktop.MenuBarPanelSurface
import com.prady.proxmie.presentation.theme.ProxmieTheme
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import org.koin.core.context.GlobalContext

/** The panel's own width, matching the approved mock. */
private val PanelWidth = 322.dp

/** Gap between the menu bar and the panel, room for its pointer and shadow. */
private val PanelTopGap = 10.dp

/**
 * The menu bar panel. It is drawn inside a transparent window that covers the
 * whole screen below the menu bar, because a menu-bar click never activates
 * the app: the panel never becomes the key window, so it can never notice a
 * click elsewhere through focus loss. The catcher underneath the panel is what
 * dismisses it, alongside Escape and a second click of the tray icon.
 */
@Composable
fun ApplicationScope.MenuBarPopover(
    anchorX: Int?,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onQuit: () -> Unit,
) {
    val appearance = remember { GlobalContext.get().get<AppearanceRepository>() }
    val preferences by appearance.state.collectAsState()
    val dark = preferences.isDark(isSystemInDarkTheme())
    val focus = remember { FocusRequester() }

    val device = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice }
    val bounds = remember(device) { device.defaultConfiguration.bounds }
    val insets = remember(device) { Toolkit.getDefaultToolkit().getScreenInsets(device.defaultConfiguration) }
    val overlayOrigin = remember(bounds, insets) { Point(bounds.x, bounds.y + insets.top) }
    val panelX = remember(bounds, insets, anchorX) {
        panelLeft(bounds, insets, PanelWidth.value, anchorX) - bounds.x
    }
    val state = rememberWindowState(
        size = DpSize(bounds.width.dp, (bounds.height - insets.top).dp),
    )

    Window(
        onCloseRequest = onDismiss,
        state = state,
        title = "Proxmie",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        focusable = true,
    ) {
        // Compose lets macOS cascade a new window; the overlay must cover the
        // screen exactly, so anything that moves it is nudged back.
        DisposableEffect(window) {
            val keep = object : ComponentAdapter() {
                override fun componentShown(event: ComponentEvent?) = place()
                override fun componentMoved(event: ComponentEvent?) {
                    if (window.location != overlayOrigin) place()
                }

                private fun place() {
                    window.setLocation(overlayOrigin.x, overlayOrigin.y)
                }
            }
            window.addComponentListener(keep)
            onDispose { window.removeComponentListener(keep) }
        }

        LaunchedEffect(Unit) {
            window.setLocation(overlayOrigin.x, overlayOrigin.y)
            window.toFront()
            window.requestFocus()
            focus.requestFocus()
        }

        ProxmieTheme(darkTheme = dark, preferences = preferences) {
            Box(
                Modifier
                    .fillMaxSize()
                    .focusRequester(focus)
                    .focusable()
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                            onDismiss()
                            true
                        } else {
                            false
                        }
                    }
                    // Anything not inside the panel is a dismissal.
                    .pointerInput(Unit) { detectTapGestures { onDismiss() } },
            ) {
                Box(
                    Modifier
                        .offset(x = panelX.dp, y = PanelTopGap)
                        .width(PanelWidth)
                        // Swallows clicks on the panel's own empty space so they
                        // do not fall through to the catcher and close it.
                        .pointerInput(Unit) { detectTapGestures { } },
                ) {
                    Box(
                        Modifier
                            .align(Alignment.TopCenter)
                            .offset(y = (-5).dp)
                            .size(10.dp)
                            .rotate(45f)
                            .background(MenuBarPanelSurface, RoundedCornerShape(2.dp)),
                    )
                    val shape = RoundedCornerShape(13.dp)
                    Surface(
                        shape = shape,
                        color = MenuBarPanelSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .wrapContentHeight()
                            .shadow(18.dp, shape, clip = false),
                    ) {
                        MenuBarPanel(onOpen = onOpen, onQuit = onQuit)
                    }
                }
            }
        }
    }
}

/**
 * Left edge of the panel: centred on the icon that was clicked, so it hangs off
 * the menu bar where the user clicked, and clamped to the screen. Without a
 * reported position it falls back to the right end of the bar.
 */
private fun panelLeft(bounds: Rectangle, insets: Insets, widthDp: Float, anchorX: Int?): Int {
    val width = widthDp.toInt()
    val leftmost = bounds.x + insets.left + 8
    val rightmost = bounds.x + bounds.width - insets.right - width - 8
    return anchorX?.let { (it - width / 2).coerceIn(leftmost, rightmost) } ?: rightmost
}
