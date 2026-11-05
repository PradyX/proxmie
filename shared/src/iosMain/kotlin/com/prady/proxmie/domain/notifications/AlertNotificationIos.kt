package com.prady.proxmie.domain.notifications

/** iOS keeps the shared alert ledger in-app until a native notification host lands. */
actual fun platformAlertNotificationDelivery(): AlertNotificationDelivery =
    NoopAlertNotificationDelivery
