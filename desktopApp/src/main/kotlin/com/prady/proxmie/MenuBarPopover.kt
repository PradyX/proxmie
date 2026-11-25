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
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onQuit: () -> Unit,
) {
    val appearance = remember { GlobalContext.get().get<AppearanceRepository>() }
    val preferences by appearance.state.collectAsState()
    val dark = preferences.isDark(isSystemInDarkTheme())
    val focus = remember { FocusRequester() }
    val state = rememberWindowState(size = DpSize(PopoverWidth, PopoverHeight))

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
        LaunchedEffect(Unit) {
            val origin: Point = menuBarOrigin(PopoverWidth.value, PopoverHeight.value)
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
 * Top-right of the active screen, just under the menu bar. AWT bounds are
 * already in logical points on macOS, which is what a Compose dp maps to here,
 * so the panel lands under the tray icons without a second coordinate space.
 */
private fun menuBarOrigin(widthDp: Float, heightDp: Float): Point {
    val screen = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
    val bounds = screen.defaultConfiguration.bounds
    val insets = Toolkit.getDefaultToolkit().getScreenInsets(screen.defaultConfiguration)
    val x = bounds.x + bounds.width - insets.right - widthDp.toInt() - 10
    val y = bounds.y + insets.top + 6
    return Point(x, y)
}
