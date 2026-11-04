package com.prady.proxmie.domain.inventory

import com.prady.proxmie.domain.companion.GuestKind
import kotlin.test.Test
import kotlin.test.assertEquals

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
        guest(200, "windows", kind = GuestKind.vm, node = "pve2"),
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
    fun activeOnlyWhenSomethingIsNarrowed() {
        assertEquals(false, GuestRosterFilter().active)
        assertEquals(false, GuestRosterFilter(query = "   ").active)
        assertEquals(true, GuestRosterFilter(includeTemplates = true).active)
    }
}
