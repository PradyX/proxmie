package com.prady.proxmie.domain.notifications

/**
 * The reference's delivery precedence, kept pure so every platform and the
 * background worker share one answer:
 *
 * 1. the OS surface must support delivery and permission must be granted;
 * 2. system alerts must be on for this exact saved server;
 * 3. a foreground alert is suppressed while its inbox is visible;
 * 4. a background alert additionally requires background monitoring to be on.
 *
 * Collection preferences (category mutes, severity, quiet hours, maintenance)
 * are applied earlier by [AlertEvaluator], so an alert reaching this layer has
 * already been admitted to the ledger.
 */
object AlertDeliveryPolicy {
    fun admits(
        notification: AlertNotification,
        preferences: AlertDeliveryPreferences,
        permission: Boolean,
        currentConnectionId: String?,
        visible: Boolean,
        headless: Boolean,
    ): Boolean {
        if (!notification.connectionId.startsWith("server-")) return false
        if (!preferences.enabled) return false
        if (!permission) return false
        if (preferences.connectionId != notification.connectionId) return false
        if (currentConnectionId != notification.connectionId) return false
        if (headless) {
            if (!preferences.backgroundEnabled) return false
        } else if (visible) {
            return false
        }
        return true
    }
}
