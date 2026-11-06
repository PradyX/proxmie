package com.prady.proxmie.domain.notifications

/**
 * Flutter's `PlatformCapabilities` has no system-alert or background-read
 * support on iOS, and its iOS runner implements no notification channel. Keep
 * that gap explicit rather than fabricating a delivery path.
 */
actual fun platformAlertNotificationDelivery(): AlertNotificationDelivery =
    NoopAlertNotificationDelivery

actual fun alertPlatformCapabilities(): AlertPlatformCapabilities =
    AlertPlatformCapabilities(
        systemAlerts = false,
        periodicWorker = false,
        whileRunningMonitor = false,
    )

actual fun platformAlertBackgroundScheduler(): AlertBackgroundScheduler =
    NoopAlertBackgroundScheduler
