package com.prady.proxmie.presentation.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotificationLinkTest {

    private val saved = "server-" + "a".repeat(32)
    private val foreign = "server-" + "b".repeat(32)

    @Test
    fun noIdentityIsTheLocalPreview() {
        assertEquals(NotificationLink.Preview, NotificationLinks.parse(null, null))
        assertTrue(NotificationLink.Preview.opensInbox(saved))
        assertTrue(NotificationLink.Preview.opensInbox(null))
    }

    @Test
    fun aServerLinkCarriesItsServerAndOpaqueAlert() {
        val link = NotificationLinks.parse(saved, "connection:$saved@1794044890597")

        assertEquals(
            NotificationLink.ForServer(saved, "connection:$saved@1794044890597"),
            link,
        )
    }

    @Test
    fun malformedOrPartialIdentityIsRejectedInsteadOfBecomingAPreview() {
        assertNull(NotificationLinks.parse("not-a-server-id", "alert"))
        assertNull(NotificationLinks.parse("server-" + "A".repeat(32), "alert"))
        assertNull(NotificationLinks.parse(null, "alert"))
        assertNull(NotificationLinks.parse("", "alert"))
    }

    @Test
    fun anUnusableAlertIdCannotBlockTheServerRoute() {
        val link = NotificationLinks.parse(saved, "not a valid alert id")

        assertEquals(NotificationLink.ForServer(saved, null), link)
        assertTrue(link!!.opensInbox(saved))
    }

    @Test
    fun onlyTheSavedServerOrAPreviewOpensTheInbox() {
        val own = NotificationLinks.parse(saved, "alert")!!
        val foreignLink = NotificationLinks.parse(foreign, "alert")!!

        assertTrue(own.opensInbox(saved))
        assertFalse(own.opensInbox(foreign))
        assertFalse(own.opensInbox(null))
        assertFalse(foreignLink.opensInbox(saved))
    }

    @Test
    fun aRejectedLinkIsNeverRouted() {
        val rejected = NotificationLinks.parse("server-stale", "alert")

        assertNull(rejected)
    }
}
