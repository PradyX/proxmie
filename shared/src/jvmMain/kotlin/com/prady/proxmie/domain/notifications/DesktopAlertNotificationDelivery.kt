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
import java.io.File
import org.koin.core.context.GlobalContext

/**
 * macOS desktop delivery through AWT's native tray notification host. The
 * reference uses UNUserNotificationCenter directly; AWT is the JVM shell's
 * native notification surface and gives the same banner semantics without a
 * second Swift runtime. It is a no-op on headless, Windows and Linux shells.
 *
 * AWT does not expose a notification-click callback, so the desktop path
 * cannot resolve an opaque alert link the way Android and the reference's
 * macOS runner do. The notification still opens the system notification
 * center; this is recorded as the desktop tap-routing gap.
 */
class DesktopAlertNotificationDelivery : AlertNotificationDelivery {

    private val mac = System.getProperty("os.name").lowercase().contains("mac")

    override val supported: Boolean
        get() = mac && !GraphicsEnvironment.isHeadless() && SystemTray.isSupported()

    private var tray: TrayIcon? = null

    private fun ensureTray(): TrayIcon? {
        if (!supported) return null
        tray?.let { return it }
        return try {
            val icon = TrayIcon(trayImage(), "Proxmie").apply { isImageAutoSize = true }
            SystemTray.getSystemTray().add(icon)
            tray = icon
            icon
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun permission(): Boolean = ensureTray() != null

    override suspend fun requestPermission(): Boolean = ensureTray() != null

    override suspend fun post(notification: AlertNotification) {
        val icon = ensureTray() ?: return
        // The banner takes its badge from this image, so keep it in step with
        // the icon field chosen in Appearance.
        runCatching { icon.image = trayImage() }
        runCatching {
            icon.displayMessage(
                notification.title,
                notification.body,
                TrayIcon.MessageType.INFO,
            )
        }
    }

    override suspend fun preview() {
        val icon = ensureTray() ?: return
        runCatching { icon.image = trayImage() }
        // The macOS reference uses this wording for its local preview; there
        // is no tappable link on the AWT desktop surface.
        runCatching {
            icon.displayMessage(
                "Proxmie notification preview",
                "Local test only. No server was contacted.",
                TrayIcon.MessageType.INFO,
            )
        }
    }

    override suspend fun cancelAll() {
        // The tray host owns delivery; there is no supported API to clear
        // already delivered Notification Center banners from AWT.
    }

    override suspend fun openSettings() {
        if (!mac) return
        runCatching {
            ProcessBuilder(
                "open",
                "x-apple.systempreferences:com.apple.Notifications-Settings.extension",
            ).start()
        }.onFailure {
            runCatching {
                ProcessBuilder(
                    "open",
                    File("/System/Library/PreferencePanes/Notifications.prefPane").path,
                ).start()
            }
        }
    }

    /**
     * The real launcher tile, drawn by the same shared vector renderer as the
     * app and dock icons. Previously this was a text "P" in the JVM's default
     * font, which showed up in Notification settings as a generic glyph.
     */
    private fun trayImage(): Image {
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
