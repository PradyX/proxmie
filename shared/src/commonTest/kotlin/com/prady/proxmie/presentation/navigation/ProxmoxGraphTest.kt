package com.prady.proxmie.presentation.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The graph has to stay complete, unambiguous and honest about what is ported. */
class ProxmoxGraphTest {

    @Test
    fun everyDestinationHasAUniqueId() {
        val ids = ProxmoxDestination.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size, "duplicate destination id in $ids")
    }

    @Test
    fun routeNamesAreUniqueAndTraceable() {
        val names = ProxmoxDestination.entries.mapNotNull { it.routeName }
        assertEquals(names.size, names.toSet().size, "two destinations share a route: $names")
        ProxmoxDestination.entries.filter { it.implemented }.forEach { destination ->
            assertEquals(destination, ProxmoxDestination.forRouteName(destination.routeName))
        }
        // A destination without a screen has no route, so it can never be resolved.
        ProxmoxDestination.entries.filterNot { it.implemented }.forEach { destination ->
            assertNull(ProxmoxDestination.forRouteName(destination.routeName))
        }
    }

    @Test
    fun fullyQualifiedRoutesResolve() {
        assertEquals(
            ProxmoxDestination.Home,
            ProxmoxDestination.forRouteName("com.prady.proxmie.presentation.navigation.Rack"),
        )
        assertEquals(
            ProxmoxDestination.Detail,
            ProxmoxDestination.forRouteName("com.prady.proxmie.presentation.navigation.GuestDetail"),
        )
        assertEquals(
            ProxmoxDestination.Detail,
            ProxmoxDestination.forRouteName(
                "com.prady.proxmie.presentation.navigation.GuestDetail?guestKey={guestKey}",
            ),
        )
        assertEquals(
            ProxmoxDestination.Detail,
            ProxmoxDestination.forRouteName(
                "com.prady.proxmie.presentation.navigation.GuestDetail/{guestKey}",
            ),
        )
        assertNull(ProxmoxDestination.forRouteName(null))
        assertNull(ProxmoxDestination.forRouteName("com.example.Unknown"))
    }

    @Test
    fun railOnlyOffersPortedScreens() {
        ProxmoxDestination.railDestinations.forEach { destination ->
            assertTrue(destination.implemented, "${destination.id} is offered without a screen")
            assertEquals(ProxmoxDestination.Level.Rail, destination.level)
            assertTrue(!destination.routeName.isNullOrBlank())
        }
        assertEquals(
            listOf(
                ProxmoxDestination.Home,
                ProxmoxDestination.Guests,
                ProxmoxDestination.Nodes,
                ProxmoxDestination.ScriptsCatalog,
                ProxmoxDestination.Settings,
            ),
            ProxmoxDestination.railDestinations,
        )
    }

    @Test
    fun unportedScreensStayOutOfTheShell() {
        val pending = ProxmoxDestination.entries.filter { !it.implemented }
        // Roadmap 10 Phase 3 items 5-8 are ported: console, scripts, history and
        // settings all carry routes, so nothing may be left unimplemented.
        assertTrue(pending.isEmpty(), "unported destinations remain: ${pending.map { it.id }}")
    }

    @Test
    fun theGraphCarriesEverySectionTheRoadmapNames() {
        val ids = ProxmoxDestination.entries.map { it.id }.toSet()
        listOf(
            "connections", "home", "guests", "nodes", "detail", "console", "guest-config",
            "scripts", "guest-scripts", "create-guest", "notifications", "notification-preferences",
            "observer-setup", "licences", "licence-detail", "node-detail", "storage", "storage-detail",
            "storage-smart", "backups", "backup-detail", "backup-create", "settings",
        ).forEach { assertTrue(it in ids, "graph is missing '$it'") }
    }

    @Test
    fun thePreSessionFlowAndThePushedScreensAreNotSections() {
        assertEquals(ProxmoxDestination.Level.Root, ProxmoxDestination.Connections.level)
        assertEquals(ProxmoxDestination.Level.Pushed, ProxmoxDestination.Detail.level)
    }
}
