package com.prady.proxmie.domain.inventory

import com.prady.proxmie.domain.companion.GuestKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SavedGuestFilterTest {
    @Test
    fun namesAreCleanedTrimmedAndBounded() {
        val parsed = assertNotNull(
            SavedGuestFilter.parse("  Running\u0000VMs  ", GuestKind.vm, GuestStateFilter.running),
        )
        assertEquals("Running VMs", parsed.name)
        assertEquals(GuestKind.vm, parsed.kind)
        assertEquals(GuestStateFilter.running, parsed.state)
        assertTrue(parsed.id.isNotEmpty() && parsed.id.length <= SavedGuestFilter.MaxIdLength)

        assertNull(SavedGuestFilter.parse("", null, GuestStateFilter.all))
        assertNull(SavedGuestFilter.parse("   ", null, GuestStateFilter.all))
        assertNull(SavedGuestFilter.parse(null, null, GuestStateFilter.all))
        assertEquals(
            40,
            assertNotNull(
                SavedGuestFilter.parse("n".repeat(40), null, GuestStateFilter.all),
            ).name.length,
        )
        assertNull(SavedGuestFilter.parse("n".repeat(41), null, GuestStateFilter.all))
    }

    @Test
    fun storedNamesRejectUnknownKindsAndStates() {
        assertNull(SavedGuestFilter.parse(name = "x", kindName = "lxc", stateName = "all"))
        assertNull(SavedGuestFilter.parse(name = "x", kindName = "vm", stateName = "paused"))

        val bare = assertNotNull(SavedGuestFilter.parse(name = "x", kindName = null, stateName = null))
        assertNull(bare.kind)
        assertEquals(GuestStateFilter.all, bare.state)

        val templates = assertNotNull(
            SavedGuestFilter.parse(name = "x", kindName = "container", stateName = "templates"),
        )
        assertEquals(GuestKind.container, templates.kind)
        assertEquals(GuestStateFilter.templates, templates.state)
    }

    @Test
    fun jsonKeepsTheStoredIdAndRejectsMalformedRecords() {
        val original = assertNotNull(
            SavedGuestFilter.parse("Nightly", GuestKind.container, GuestStateFilter.stopped),
        )
        assertEquals(original, SavedGuestFilter.fromJson(original.toJson()))
        assertTrue(original.toJson().contains("\"kind\":\"container\""))
        assertTrue(original.toJson().contains("\"state\":\"stopped\""))

        assertEquals(
            """{"id":"fixed","name":"All","kind":null,"state":"all"}""",
            assertNotNull(
                SavedGuestFilter.fromJson(
                    """{"id":"fixed","name":"All","kind":null,"state":"all"}""",
                ),
            ).toJson(),
        )

        assertNull(SavedGuestFilter.fromJson("not json"))
        assertNull(SavedGuestFilter.fromJson("""{"name":"All","state":"all"}"""))
        assertNull(
            SavedGuestFilter.fromJson(
                """{"id":"${"i".repeat(41)}","name":"All","state":"all"}""",
            ),
        )
        assertNull(SavedGuestFilter.fromJson("""{"id":"x","name":"All","kind":"lxc","state":"all"}"""))
        assertNull(SavedGuestFilter.fromJson("""{"id":"x","name":"All","state":"paused"}"""))
        assertNull(SavedGuestFilter.fromJson("""{"id":"x","name":"All","state":3}"""))
    }

    @Test
    fun everyStateSpeaksTheReferenceVocabulary() {
        assertEquals(
            listOf("All", "Running", "Stopped", "Templates", "Unknown"),
            GuestStateFilter.entries.map { it.label },
        )
        assertEquals(GuestStateFilter.templates, GuestStateFilter.byName("templates"))
        assertNull(GuestStateFilter.byName("paused"))
    }
}
