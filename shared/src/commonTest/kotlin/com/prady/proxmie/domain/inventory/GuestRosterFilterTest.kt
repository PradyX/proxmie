package com.prady.proxmie.domain.inventory

import com.prady.proxmie.domain.companion.GuestKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GuestRosterFilterTest {
    private fun guest(
        id: Long,
        name: String,
        kind: GuestKind = GuestKind.container,
        status: GuestStatus = GuestStatus.running,
        node: String = "pve",
        tags: List<String> = emptyList(),
        template: Boolean = false,
    ) = LiveGuest(
        connectionId = "server",
        id = id,
        kind = kind,
        node = node,
        name = name,
        status = status,
        template = template,
        metrics = ResourceMetrics(),
        tags = tags,
    )

    private val guests = listOf(
        guest(100, "docker", tags = listOf("apps")),
        guest(101, "postgres", status = GuestStatus.stopped),
        guest(200, "windows", kind = GuestKind.vm, node = "pve2", tags = listOf("windows")),
        guest(900, "ubuntu-template", template = true),
    )

    @Test
    fun templatesStayOutOfTheRosterUntilAskedFor() {
        assertEquals(listOf(100L, 101L, 200L), guests.applyRosterFilter(GuestRosterFilter()).map { it.id })
        assertEquals(
            listOf(100L, 101L, 200L, 900L),
            guests.applyRosterFilter(GuestRosterFilter(includeTemplates = true)).map { it.id },
        )
    }

    @Test
    fun queryMatchesNameNodeIdAndTags() {
        fun ids(query: String) =
            guests.applyRosterFilter(GuestRosterFilter(query = query)).map { it.id }

        assertEquals(listOf(100L), ids("dock"))
        assertEquals(listOf(100L), ids("apps"))
        assertEquals(listOf(200L), ids("pve2"))
        assertEquals(listOf(101L), ids("101"))
        assertEquals(emptyList(), ids("nothing-here"))
    }

    @Test
    fun kindAndStatusNarrowTogether() {
        assertEquals(
            listOf(200L),
            guests.applyRosterFilter(GuestRosterFilter(kind = GuestKind.vm)).map { it.id },
        )
        assertEquals(
            listOf(101L),
            guests.applyRosterFilter(GuestRosterFilter(status = GuestStatus.stopped)).map { it.id },
        )
        assertEquals(
            emptyList(),
            guests.applyRosterFilter(
                GuestRosterFilter(kind = GuestKind.vm, status = GuestStatus.stopped),
            ),
        )
    }

    @Test
    fun tagsNarrowWithinTheOtherDimensions() {
        assertEquals(
            listOf(100L),
            guests.applyRosterFilter(GuestRosterFilter(tags = setOf("apps"))).map { it.id },
        )
        assertEquals(
            listOf(100L, 200L),
            guests.applyRosterFilter(GuestRosterFilter(tags = setOf("apps", "windows"))).map { it.id },
        )
        assertEquals(
            listOf(100L),
            guests.applyRosterFilter(
                GuestRosterFilter(kind = GuestKind.container, tags = setOf("apps")),
            ).map { it.id },
        )
        assertEquals(
            emptyList(),
            guests.applyRosterFilter(GuestRosterFilter(tags = setOf("missing"))).map { it.id },
        )
    }

    @Test
    fun tagsToggleAndClearWithTheOtherFilters() {
        val tagged = GuestRosterFilter().withTag("apps")
        assertEquals(setOf("apps"), tagged.tags)
        assertTrue(tagged.tags.isNotEmpty())
        assertTrue(tagged.withTag("apps").tags.isEmpty())

        val cleared = GuestRosterFilter(
            query = "pg",
            kind = GuestKind.vm,
            status = GuestStatus.running,
            tags = setOf("apps"),
        ).clearedFilters()
        assertEquals("pg", cleared.query)
        assertNull(cleared.kind)
        assertNull(cleared.status)
        assertTrue(cleared.tags.isEmpty())
    }

    @Test
    fun activeOnlyWhenSomethingIsNarrowed() {
        assertEquals(false, GuestRosterFilter().active)
        assertEquals(false, GuestRosterFilter(query = "   ").active)
        assertEquals(true, GuestRosterFilter(includeTemplates = true).active)
        assertEquals(true, GuestRosterFilter(templatesOnly = true).active)
        assertEquals(true, GuestRosterFilter(tags = setOf("apps")).active)
    }

    @Test
    fun aTemplatesPresetShowsOnlyTemplates() {
        assertEquals(
            listOf(900L),
            guests.applyRosterFilter(GuestRosterFilter(templatesOnly = true)).map { it.id },
        )
        assertEquals(
            listOf(900L),
            guests.applyRosterFilter(
                GuestRosterFilter(kind = GuestKind.container, templatesOnly = true),
            ).map { it.id },
        )
    }

    @Test
    fun theLiveFilterReportsTheSameStateAVipresetStores() {
        assertEquals(GuestStateFilter.all, GuestRosterFilter().state)
        assertEquals(
            GuestStateFilter.running,
            GuestRosterFilter(status = GuestStatus.running).state,
        )
        assertEquals(
            GuestStateFilter.stopped,
            GuestRosterFilter(status = GuestStatus.stopped).state,
        )
        assertEquals(
            GuestStateFilter.unknown,
            GuestRosterFilter(status = GuestStatus.unknown).state,
        )
        assertEquals(
            GuestStateFilter.templates,
            GuestRosterFilter(includeTemplates = true, templatesOnly = true).state,
        )
    }

    @Test
    fun applyingAPresetKeepsSearchTextAndClearsTheOtherDimension() {
        val narrowed = GuestRosterFilter(query = "pg", kind = GuestKind.vm, status = GuestStatus.running)
        val templated = narrowed.withState(GuestStateFilter.templates)
        assertEquals("pg", templated.query)
        assertEquals(GuestKind.vm, templated.kind)
        assertNull(templated.status)
        assertTrue(templated.templatesOnly)

        val running = templated.withState(GuestStateFilter.running)
        assertEquals(GuestStatus.running, running.status)
        assertEquals(false, running.templatesOnly)
        assertEquals("pg", running.query)
    }
}
