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

        assertEquals("Proxmie · Health", notification.title)
        assertEquals(
            "A new observed event is in your inbox. Open Proxmie to review it.",
            notification.body,
        )
        assertEquals("proxmie.health", notification.channelId)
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
    fun aConnectionAlertUsesTheSecurityChannelAndNeverLeaksTheSubject() {
        val notification = Alert(
            id = "connection:a@1",
            key = "connection:a",
            code = AlertCode.ConnectionIssue,
            subject = "Home lab",
            detail = "The server is unreachable.",
            at = AT,
        ).toNotification("server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")

        assertEquals("Proxmie · Security and connection", notification.title)
        assertEquals("proxmie.connection", notification.channelId)
        assertEquals(NotificationSeverity.Warning, notification.severity)
        assertTrue(!notification.body.contains("Home lab"))
        assertTrue(!notification.body.contains("unreachable"))
    }

    @Test
    fun everyCategorySelectsItsClosedReferenceChannel() {
        val channels = NotificationCategory.entries.associateWith { it.deliveryChannel.id }
        assertEquals(
            mapOf(
                NotificationCategory.Connection to "proxmie.connection",
                NotificationCategory.Resources to "proxmie.health",
                NotificationCategory.Backups to "proxmie.backups",
                NotificationCategory.PowerActions to "proxmie.diagnostics",
            ),
            channels,
        )
        // The reference's native bridge posts one app icon for every category;
        // service artwork is link metadata and never a notification icon.
        assertEquals(NotificationCategory.entries.size, channels.size)
    }

    @Test
    fun aPreviewIsLocalDiagnosticsOnlyAndKeepsAStableIdentity() {
        val preview = AlertNotification.preview()

        assertEquals("Proxmie notification preview", preview.title)
        assertEquals("Local test only. Tap to open your notification inbox.", preview.body)
        assertEquals(AlertNotification.DiagnosticsChannelId, preview.channelId)
        assertEquals(1010, preview.notificationId)
        assertTrue(preview.preview)
    }
}
