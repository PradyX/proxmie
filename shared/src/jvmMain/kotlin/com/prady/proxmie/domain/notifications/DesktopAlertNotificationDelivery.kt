package com.prady.proxmie.domain.notifications

import java.awt.GraphicsEnvironment
import java.awt.SystemTray
import java.awt.TrayIcon
import java.io.File

/**
 * macOS desktop delivery through AWT's native tray notification host. The
 * reference uses UNUserNotificationCenter directly; AWT is the JVM shell's
 * native notification surface and gives the same banner semantics without a
 * second Swift runtime. It is a no-op on headless, Windows and Linux shells.
 *
 * The tray item itself is [ProxmieMenuBarTray]: the same icon the desktop
 * shell opens its status panel from, so a banner never creates a second,
 * unclickable menu bar item.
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

    private fun ensureTray(): TrayIcon? = ProxmieMenuBarTray.ensure()

    override suspend fun permission(): Boolean = ensureTray() != null

    override suspend fun requestPermission(): Boolean = ensureTray() != null

    override suspend fun post(notification: AlertNotification) {
        val icon = ensureTray() ?: return
        // The banner takes its badge from this image, so keep it in step with
        // the icon field chosen in Appearance.
        ProxmieMenuBarTray.refreshImage()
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
        ProxmieMenuBarTray.refreshImage()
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
}
