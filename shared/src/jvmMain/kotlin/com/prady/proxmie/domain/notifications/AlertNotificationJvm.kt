package com.prady.proxmie.domain.notifications

/**
 * The desktop shell has no native notification host beyond macOS. The macOS
 * implementation uses AWT SystemTray (backed by Notification Center); Windows
 * and Linux stay explicit no-ops because the reference has no delivery there.
 */
actual fun platformAlertNotificationDelivery(): AlertNotificationDelivery =
    DesktopAlertNotificationDelivery()

actual fun alertPlatformCapabilities(): AlertPlatformCapabilities {
    val mac = System.getProperty("os.name").lowercase().contains("mac")
    return AlertPlatformCapabilities(
        systemAlerts = mac,
        periodicWorker = false,
        whileRunningMonitor = mac,
    )
}

actual fun platformAlertBackgroundScheduler(): AlertBackgroundScheduler =
    NoopAlertBackgroundScheduler
