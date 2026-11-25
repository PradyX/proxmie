package com.prady.proxmie

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import com.prady.proxmie.data.appearance.AppearanceRepository
import com.prady.proxmie.domain.appearance.isDark
import com.prady.proxmie.presentation.desktop.MenuBarPanel
import com.prady.proxmie.presentation.theme.ProxmieTheme
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Toolkit
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import org.koin.core.context.GlobalContext

/** Window around the 322 dp panel, with room for its shadow. */
private val PopoverWidth = 340.dp
private val PopoverHeight = 410.dp

/**
 * The menu bar panel: an undecorated, always-on-top window that hugs the
 * right end of the menu bar. It closes on Escape, on a click outside (focus
 * loss) and on a second click of the tray item — the three ways a menu bar
 * popover is expected to dismiss.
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
    val state = rememberWindowState(size = DpSize(PopoverWidth, PopoverHeight))
    // Screen bounds and insets are both in logical points here, so the panel is
    // placed in points; Compose would otherwise ask macOS for a default spot.
    val origin = remember(anchorX) { menuBarOrigin(PopoverWidth.value, anchorX) }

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
        // Showing a window lets macOS cascade it over the main window, which
        // put the panel in the middle of the app instead of under the icon.
        // Anything that moves the panel is nudged back to the menu bar edge.
        DisposableEffect(window) {
            val keep = object : ComponentAdapter() {
                override fun componentShown(event: ComponentEvent?) = place()
                override fun componentMoved(event: ComponentEvent?) {
                    if (window.location != origin) place()
                }

                private fun place() {
                    window.setLocation(origin.x, origin.y)
                }
            }
            window.addComponentListener(keep)
            onDispose { window.removeComponentListener(keep) }
        }

        LaunchedEffect(origin) {
            window.setLocation(origin.x, origin.y)
            var gainedFocus = false
            window.addWindowFocusListener(object : WindowAdapter() {
                override fun windowGainedFocus(event: WindowEvent?) {
                    gainedFocus = true
                }

                override fun windowLostFocus(event: WindowEvent?) {
                    // A click anywhere else is a dismissal. The guard keeps a
                    // window that never took focus from closing itself.
                    if (gainedFocus) onDismiss()
                }
            })
            window.toFront()
            window.requestFocus()
            focus.requestFocus()
        }

        ProxmieTheme(darkTheme = dark, preferences = preferences) {
            Box(Modifier.fillMaxSize().padding(9.dp)) {
                val shape = RoundedCornerShape(13.dp)
                Surface(
                    shape = shape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxSize().shadow(18.dp, shape, clip = false),
                ) {
                    MenuBarPanel(
                        onOpen = onOpen,
                        onQuit = onQuit,
                        modifier = Modifier
                            .focusRequester(focus)
                            .focusable()
                            .onPreviewKeyEvent { event ->
                                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                                    onDismiss()
                                    true
                                } else {
                                    false
                                }
                            },
                    )
                }
            }
        }
    }
}

/**
 * Just under the menu bar, centred on the tray icon that was clicked. AWT
 * bounds are already in logical points on macOS, which is what a Compose dp
 * maps to here, so the panel lands under the icon without a second space.
 */
private fun menuBarOrigin(widthDp: Float, anchorX: Int?): Point {
    val screen = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
    val bounds = screen.defaultConfiguration.bounds
    val insets = Toolkit.getDefaultToolkit().getScreenInsets(screen.defaultConfiguration)
    val width = widthDp.toInt()
    val leftmost = bounds.x + insets.left + 8
    val rightmost = bounds.x + bounds.width - insets.right - width - 8
    // Centre the panel on the icon that was clicked, so it hangs off the menu
    // bar exactly where the user clicked. Without a reported position (or if
    // that would run off-screen) it falls back to the right end of the bar.
    val x = anchorX?.let { (it - width / 2).coerceIn(leftmost, rightmost) } ?: rightmost
    val y = bounds.y + insets.top + 6
    return Point(x, y)
}
