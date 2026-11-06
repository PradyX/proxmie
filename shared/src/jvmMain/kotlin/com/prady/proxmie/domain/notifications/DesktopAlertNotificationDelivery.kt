package com.prady.proxmie.domain.notifications

import java.awt.Color
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage
import java.io.File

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

    private fun trayImage(): Image {
        val image = BufferedImage(22, 22, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            graphics.color = Color(0xBB, 0x3A, 0x29)
            graphics.fillRoundRect(0, 0, 22, 22, 6, 6)
            graphics.color = Color.WHITE
            graphics.font = graphics.font.deriveFont(15f)
            graphics.drawString("P", 6, 17)
        } finally {
            graphics.dispose()
        }
        return image
    }
}
