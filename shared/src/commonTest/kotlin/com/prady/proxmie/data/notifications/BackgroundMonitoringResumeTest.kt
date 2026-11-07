package com.prady.proxmie.data.notifications

import com.prady.proxmie.domain.notifications.AlertDeliveryPreferences
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BackgroundMonitoringResumeTest {

    private val owner = "server-" + "a".repeat(32)

    @Test
    fun resumesOnlyWhenMonitoringIsEnabledAndOwned() {
        assertTrue(
            BackgroundMonitoringResume.shouldResume(
                AlertDeliveryPreferences(
                    connectionId = owner,
                    enabled = true,
                    backgroundEnabled = true,
                ),
            ),
        )
        assertFalse(
            BackgroundMonitoringResume.shouldResume(
                AlertDeliveryPreferences(
                    connectionId = owner,
                    enabled = true,
                    backgroundEnabled = false,
                ),
            ),
        )
        assertFalse(
            BackgroundMonitoringResume.shouldResume(
                AlertDeliveryPreferences(
                    connectionId = null,
                    enabled = true,
                    backgroundEnabled = true,
                ),
            ),
        )
    }
}
