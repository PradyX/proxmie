package com.prady.proxmie.domain.notifications

/** The desktop shell has no notification host with tap routing yet. */
actual fun platformAlertNotificationDelivery(): AlertNotificationDelivery =
    NoopAlertNotificationDelivery
