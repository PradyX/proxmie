package com.prady.proxmie.data.notifications

import com.prady.proxmie.domain.notifications.AlertDeliveryPreferences

/**
 * Android's boot/package-replaced path only resumes monitoring when the
 * persisted record still belongs to a saved server and the user left
 * background checks enabled. The receiver must not invent a schedule or
 * contact a server after the user has disabled monitoring.
 */
object BackgroundMonitoringResume {
    fun shouldResume(preferences: AlertDeliveryPreferences): Boolean =
        preferences.backgroundEnabled && preferences.connectionId != null
}
