package com.prady.proxmie.domain.notifications

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.prady.proxmie.presentation.theme.drawProxmieAppIcon
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent

/**
 * The one macOS menu bar icon. It used to be a private field of the
 * notification delivery, created only when a banner was first posted, so a
 * click on it did nothing: there was no popup menu and no listener. Both
 * surfaces share this host now — banners borrow it to post, and the desktop
 * shell installs [onActivate] so a click opens the status panel.
 *
 * Windows and Linux stay unsupported on purpose: the desktop shell only claims
 * a menu bar on macOS, matching [DesktopAlertNotificationDelivery.supported].
 */
object ProxmieMenuBarTray {

    private val mac = System.getProperty("os.name").lowercase().contains("mac")

    /** True only where the app actually owns a menu bar item. */
    val supported: Boolean
        get() = mac && !GraphicsEnvironment.isHeadless() && SystemTray.isSupported()

    /**
     * Invoked on a primary click of the menu bar icon, with the click's screen
     * x so the panel can open under the icon rather than at the screen edge.
     * Null when the platform reports the click without a position.
     */
    var onActivate: ((anchorX: Int?) -> Unit)? = null

    private var host: TrayIcon? = null

    /** Last click we acted on, so one gesture cannot toggle the panel twice. */
    private var lastActivateAt = 0L

    /** The shared tray item, created once. Null when the platform has none. */
    @Synchronized
    fun ensure(): TrayIcon? {
        if (!supported) return null
        host?.let { return it }
        return try {
            val icon = TrayIcon(image(), "Proxmie").apply {
                isImageAutoSize = true
                // No popup menu: the panel is our window, and a menu would
                // take the click for itself.
                addActionListener { activate(null) }
                addMouseListener(object : MouseAdapter() {
                    override fun mouseReleased(event: MouseEvent) {
                        if (event.button == MouseEvent.BUTTON1 || event.button == MouseEvent.NOBUTTON) {
                            // Tray mouse coordinates are screen coordinates, so
                            // the click is also the icon's position.
                            activate(event.x.takeIf { it > 0 })
                        }
                    }
                })
            }
            SystemTray.getSystemTray().add(icon)
            host = icon
            icon
        } catch (_: Exception) {
            null
        }
    }

    /**
     * One click can arrive as an action event or as a mouse release depending
     * on the JDK build — this JBR sends only the latter, which is why the panel
     * never opened. Both routes land here, debounced so a build that reports
     * both does not open and immediately close the panel.
     */
    private fun activate(anchorX: Int?) {
        val now = System.currentTimeMillis()
        if (now - lastActivateAt < 400L) return
        lastActivateAt = now
        onActivate?.invoke(anchorX)
    }

    /** Repaints the menu bar item after an appearance change. */
    fun refreshImage() {
        val icon = host ?: return
        runCatching { icon.image = image() }
    }

    /** The real launcher tile, drawn by the shared vector renderer. */
    fun image(): Image {
        val pixels = 44 // 22 pt at 2×, so the menu bar and banners stay sharp.
        val bitmap = ImageBitmap(pixels, pixels)
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = Canvas(bitmap),
            size = Size(pixels.toFloat(), pixels.toFloat()),
        ) {
            drawProxmieAppIcon(radiusFraction = 0.225f)
        }
        return bitmap.toAwtImage()
    }
}
