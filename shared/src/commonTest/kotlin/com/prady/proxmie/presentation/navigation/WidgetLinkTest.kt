package com.prady.proxmie.presentation.navigation

import kotlin.test.Test
import kotlin.test.assertEquals

class WidgetLinkTest {

    private val active = "server-" + "a".repeat(32)
    private val foreign = "server-" + "b".repeat(32)

    @Test
    fun sameServerRootOpensHome() {
        assertEquals(WidgetRoute.Home, WidgetLink(active).destination(active))
    }

    @Test
    fun sameServerGuestOpensThatGuest() {
        assertEquals(
            WidgetRoute.Guest("container-101"),
            WidgetLink(active, "container-101").destination(active),
        )
    }

    @Test
    fun foreignServerNeverResolvesAgainstTheNewServer() {
        assertEquals(WidgetRoute.Connections, WidgetLink(foreign, "container-101").destination(active))
    }

    @Test
    fun noSavedConnectionOpensConnections() {
        assertEquals(WidgetRoute.Connections, WidgetLink(active, "container-101").destination(null))
    }

    @Test
    fun malformedGuestDoesNotFallBackToHome() {
        assertEquals(WidgetRoute.Connections, WidgetLink(active, "../settings").destination(active))
    }

    @Test
    fun malformedConnectionBindingOpensConnections() {
        assertEquals(WidgetRoute.Connections, WidgetLink("not-a-server", "container-101").destination(active))
    }
}
