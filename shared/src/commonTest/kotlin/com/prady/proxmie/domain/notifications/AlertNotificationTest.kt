package com.prady.proxmie.domain.notifications

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val AT = Instant.parse("2026-11-05T12:00:00Z")

class AlertNotificationTest {

    @Test
    fun anAlertBuildsTheStableChannelAndPerConnectionPayload() {
        val alert = Alert(
            id = "storage:pve1:local@1",
            key = "storage:pve1:local",
            code = AlertCode.StoragePressure,
            subject = "local on pve1",
            detail = "local is 95% full (alert at 90%).",
            at = AT,
        )

        val notification = alert.toNotification("server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")

        assertEquals(AlertCode.StoragePressure.title, notification.title)
        assertEquals("local on pve1 — local is 95% full (alert at 90%).", notification.body)
        assertEquals(AlertNotification.ChannelId, notification.channelId)
        assertEquals("server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", notification.tag)
        assertEquals(
            notification.notificationId,
            alert.toNotification("server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa").notificationId,
        )
        assertNotEquals(
            notification.notificationId,
            alert.toNotification("server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb").notificationId,
        )
    }

    @Test
    fun anAlertWithoutDetailStillHasReadableBodyText() {
        val notification = Alert(
            id = "connection:a@1",
            key = "connection:a",
            code = AlertCode.ConnectionIssue,
            subject = "Home lab",
            detail = "",
            at = AT,
        ).toNotification("a")

        assertEquals("Home lab", notification.body)
        assertEquals(NotificationSeverity.Warning, notification.severity)
    }
}
