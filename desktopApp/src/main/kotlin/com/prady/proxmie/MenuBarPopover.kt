package com.prady.proxmie

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposePanel
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ApplicationScope
import com.prady.proxmie.data.appearance.AppearanceRepository
import com.prady.proxmie.domain.appearance.isDark
import com.prady.proxmie.presentation.desktop.MenuBarPanel
import com.prady.proxmie.presentation.theme.homeDesign
import com.prady.proxmie.presentation.theme.ProxmieTheme
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.awt.BorderLayout
import java.awt.Color
import java.awt.EventQueue
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.MouseInfo
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import javax.swing.JComponent
import javax.swing.JWindow
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import org.koin.core.context.GlobalContext

/** The panel's own width, matching the approved mock. */
private val PanelWidth = 322.dp

/** Gap between the menu bar and the panel, room for its pointer. */
private val PanelTopGap = 10.dp

/** Room around the panel for its shadow. */
private val PanelMargin = 18.dp

/** Room above the panel for its pointer. */
private val PanelNotchRoom = 8.dp

/** Height guessed until the panel reports its own, so nothing waits on it. */
private const val InitialPanelHeight = 360

/** How often an outside click is looked for while the panel is open. */
private const val ClickPollMillis = 16L

/** Long enough to ignore the click on the tray icon that opened the panel. */
private const val OpeningClickGuardMillis = 200L

/**
 * The menu bar panel, floating under the icon that was clicked.
 *
 * The window is only as large as the panel: if it covered the screen it would
 * take the click that dismisses it, and handing a click to a Proxmie window
 * activates the app, which lifts every Proxmie window over whatever the user
 * was working in. Instead the click outside goes where it belongs, and the
 * panel notices it on its own (see [MacMouse]) and closes.
 */
@Composable
fun ApplicationScope.MenuBarPopover(
    anchorX: Int?,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onQuit: () -> Unit,
) {
    val device = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice }
    val bounds = remember(device) { device.defaultConfiguration.bounds }
    val insets = remember(device) { Toolkit.getDefaultToolkit().getScreenInsets(device.defaultConfiguration) }
    val panelLeft = remember(bounds, insets, anchorX) {
        panelLeftOnScreen(bounds, insets, PanelWidth.value, anchorX)
    }

    // The window lives until the panel closes, so its content must call the
    // latest handlers rather than the ones captured when it was created.
    val dismiss = rememberUpdatedState(onDismiss)
    val open = rememberUpdatedState(onOpen)
    val quit = rememberUpdatedState(onQuit)

    DisposableEffect(Unit) {
        val margin = PanelMargin.value.toInt()
        val notchRoom = PanelNotchRoom.value.toInt()
        val screenTop = bounds.y + insets.top
        val windowLeft = panelLeft - margin
        val windowTop = screenTop + PanelTopGap.value.toInt() - notchRoom
        val windowWidth = PanelWidth.value.toInt() + margin * 2
        var panelHeight = InitialPanelHeight

        val window = PopoverWindow(device.defaultConfiguration).apply {
            background = Color(0, 0, 0, 0)
            contentPane.background = Color(0, 0, 0, 0)
            (contentPane as? JComponent)?.isOpaque = false
            layout = BorderLayout()
            setBounds(windowLeft, windowTop, windowWidth, panelHeight)
        }
        val scale = window.graphicsConfiguration.defaultTransform.scaleX
        val panel = ComposePanel().apply {
            isOpaque = false
            setContent {
                PopoverContent(
                    onMeasured = { heightPx ->
                        val height = (heightPx / scale).roundToInt()
                        if (height != panelHeight) {
                            panelHeight = height
                            window.setBounds(windowLeft, windowTop, windowWidth, height)
                        }
                    },
                    onDismiss = { dismiss.value() },
                    onOpen = { open.value() },
                    onQuit = { quit.value() },
                )
            }
        }
        window.add(panel, BorderLayout.CENTER)
        window.isVisible = true
        enableLayerTransparency(window)

        val watcher = thread(isDaemon = true, name = "proxmie-menu-bar-clicks") {
            try {
                Thread.sleep(OpeningClickGuardMillis)
                while (true) {
                    if (MacMouse.anyButtonDown()) {
                        val pointer = MouseInfo.getPointerInfo()?.location
                        if (pointer != null && !window.bounds.contains(pointer)) {
                            EventQueue.invokeLater { dismiss.value() }
                            return@thread
                        }
                    }
                    Thread.sleep(ClickPollMillis)
                }
            } catch (_: InterruptedException) {
                // The panel closed; nothing left to watch for.
            }
        }

        onDispose {
            watcher.interrupt()
            window.isVisible = false
            window.dispose()
        }
    }
}

/**
 * AWT builds a POPUP typed window as the one macOS window that is ordered
 * front without activating its app, so opening the panel leaves the user in
 * whatever they were doing.
 */
private class PopoverWindow(configuration: GraphicsConfiguration) :
    JWindow(null as Window?, configuration) {
    init {
        type = Window.Type.POPUP
        // The panel only catches clicks; it must never take key focus.
        focusableWindowState = false
        setAutoRequestFocus(false)
        // Every pane between the window and the panel must let the desktop
        // show through, or the margins around the rounded panel paint black.
        rootPane.isOpaque = false
        rootPane.background = Color(0, 0, 0, 0)
    }
}

@Composable
private fun PopoverContent(
    onMeasured: (Int) -> Unit,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onQuit: () -> Unit,
) {
    val appearance = remember { GlobalContext.get().get<AppearanceRepository>() }
    val preferences by appearance.state.collectAsState()
    val dark = preferences.isDark(isSystemInDarkTheme())

    ProxmieTheme(darkTheme = dark, preferences = preferences) {
        // The notch and the panel body both take the app's field, so the panel
        // is the same surface as the window behind it in either appearance.
        val panelSurface = homeDesign().field
        Box(
            Modifier
                .width(PanelWidth + PanelMargin * 2)
                // Measured against no height limit: the window is sized from the
                // panel, so a taller panel (a new section, another service row)
                // must be allowed to report its full height instead of being
                // clipped to the window it is currently drawn in.
                .wrapContentHeight(unbounded = true)
                .onGloballyPositioned { coordinates -> onMeasured(coordinates.size.height) },
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = PanelMargin, end = PanelMargin, top = PanelNotchRoom, bottom = PanelMargin),
            ) {
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = (-5).dp)
                        .size(10.dp)
                        .rotate(45f)
                        .background(panelSurface, RoundedCornerShape(2.dp)),
                )
                val shape = RoundedCornerShape(13.dp)
                Surface(
                    shape = shape,
                    color = panelSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(18.dp, shape, clip = false),
                ) {
                    MenuBarPanel(onOpen = onOpen, onQuit = onQuit)
                }
            }
        }
    }
}

/**
 * Whether a mouse button is down anywhere on the machine, which is how the
 * panel notices a click that was never delivered to it. macOS only gives that
 * away to an accessibility-trusted event tap, but the current button state is
 * readable by anyone.
 */
private object MacMouse {
    private val bridge = if (System.getProperty("os.name").orEmpty().contains("Mac")) {
        runCatching { Bridge() }.getOrNull()
    } else {
        null
    }

    fun anyButtonDown(): Boolean = bridge?.anyButtonDown() ?: false

    private class Bridge {
        private val msgSend: Function
        private val eventClass: Pointer
        private val pressedMouseButtons: Pointer

        init {
            val library = NativeLibrary.getInstance("objc")
            msgSend = library.getFunction("objc_msgSend")
            eventClass = library.getFunction("objc_getClass")
                .invokePointer(arrayOf(name("NSEvent")))!!
            pressedMouseButtons = library.getFunction("sel_registerName")
                .invokePointer(arrayOf(name("pressedMouseButtons")))!!
        }

        fun anyButtonDown(): Boolean =
            msgSend.invokeLong(arrayOf(eventClass, pressedMouseButtons)) != 0L
    }
}

/**
 * Skia draws its surface without alpha unless it is told the window is
 * see-through, which is why the margins around the rounded panel painted
 * black. Compose exposes no setting for this, but the component that owns the
 * surface carries the flag, so it is switched on once the panel is realized.
 */
private fun enableLayerTransparency(component: java.awt.Component) {
    val setter = component.javaClass.methods.firstOrNull { method ->
        method.name == "setTransparency" &&
            method.parameterTypes.contentEquals(arrayOf(java.lang.Boolean.TYPE))
    }
    if (setter != null) {
        runCatching { setter.invoke(component, true) }
        return
    }
    (component as? java.awt.Container)?.let { container ->
        container.components.forEach { child -> enableLayerTransparency(child) }
    }
}

private fun name(value: String): Memory = Memory((value.length + 1).toLong()).apply {
    setString(0, value)
}

/**
 * Left edge of the panel: centred on the icon that was clicked, so it hangs off
 * the menu bar where the user clicked, and clamped to the screen. Without a
 * reported position it falls back to the right end of the bar.
 */
private fun panelLeftOnScreen(bounds: Rectangle, insets: Insets, widthDp: Float, anchorX: Int?): Int {
    val width = widthDp.toInt()
    val leftmost = bounds.x + insets.left + 8
    val rightmost = bounds.x + bounds.width - insets.right - width - 8
    return anchorX?.let { (it - width / 2).coerceIn(leftmost, rightmost) } ?: rightmost
}
