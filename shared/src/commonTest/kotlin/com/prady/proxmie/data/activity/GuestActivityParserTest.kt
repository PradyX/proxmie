package com.prady.proxmie.data.activity

import com.prady.proxmie.domain.activity.GuestActivityOutcome
import com.prady.proxmie.domain.activity.GuestActivityQuery
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val NODE = "pve"
private const val GUEST = 100L

private fun upidOf(
    start: Long,
    type: String = "qmstart",
    node: String = NODE,
    guest: Long = GUEST,
) = "UPID:$node:0001A2B3:0000C4D5:${start.toString(16).uppercase().padStart(8, '0')}:$type:$guest:root@pam:"

private fun row(
    start: Long,
    type: String = "qmstart",
    status: String = "OK",
    end: Long? = start + 60,
    guest: Long = GUEST,
    node: String = NODE,
    upid: String = upidOf(start, type, node, guest),
    rowId: String = guest.toString(),
    starttime: Long = start,
): Map<String, Any?> = buildMap {
    put("upid", upid)
    put("node", node)
    put("type", type)
    put("id", rowId)
    put("starttime", starttime)
    if (end != null) put("endtime", end)
    put("status", status)
    put("user", "root@pam")
}

class GuestActivityParserTest {
    private val query = GuestActivityQuery(GUEST)

    @Test
    fun aPageKeepsOnlyWhitelistedGuestTasksAndSortsNewestFirst() {
        val older = row(start = 1_610_612_736, type = "qmstart")
        val newer = row(
            start = 1_610_612_992,
            type = "vzdump",
            status = "WARNINGS: 2",
        )

        val page = GuestActivityParser.parse(listOf(older, newer), NODE, GUEST, query)

        assertEquals(2, page.entries.size)
        assertEquals(listOf("vzdump", "qmstart"), page.entries.map { it.type })
        assertEquals(GuestActivityOutcome.warning, page.entries[0].outcome)
        assertEquals(GuestActivityOutcome.succeeded, page.entries[1].outcome)
        assertEquals(0, page.skipped)
        assertEquals("UPID:pve:60000000:qmstart:100", page.entries[1].taskId)
        assertTrue(page.entries.none { it.taskId.contains("root@pam") })
        assertTrue(page.entries.none { it.taskId.contains("0001A2B3") })
    }

    @Test
    fun outcomeVocabularyDistinguishesRunningWarningsFailuresAndUnknowns() {
        val rows = listOf(
            row(start = 1_610_612_736, status = "running", end = null, type = "qmigrate"),
            row(start = 1_610_612_737, status = "WARNINGS: 1", type = "vzdump"),
            row(start = 1_610_612_738, status = "some failure", type = "qmstop"),
            row(start = 1_610_612_739, status = "unexpected status", type = "qmreboot"),
            row(start = 1_610_612_740, status = "OK", end = null, type = "qmstart"),
        )

        val page = GuestActivityParser.parse(rows, NODE, GUEST, query)

        assertEquals(
            listOf(
                GuestActivityOutcome.unknown,
                GuestActivityOutcome.unknown,
                GuestActivityOutcome.failed,
                GuestActivityOutcome.warning,
                GuestActivityOutcome.running,
            ),
            page.entries.map { it.outcome },
        )
    }

    @Test
    fun crossGuestAndMalformedRowsAreSkippedAndCounted() {
        val valid = row(start = 1_610_612_736)
        val rows = listOf(
            valid,
            valid, // duplicate task
            row(start = 1_610_612_737, guest = 101),
            row(start = 1_610_612_738, rowId = "101"),
            row(start = 1_610_612_739, node = "other", upid = upidOf(1_610_612_739, node = "other")),
            row(start = 1_610_612_740, type = "qmstart", upid = upidOf(1_610_612_740, type = "qmstop")),
            row(start = 1_610_612_741, starttime = 1_610_612_742),
            mapOf("upid" to valid["upid"], "node" to NODE),
        )

        val page = GuestActivityParser.parse(rows, NODE, GUEST, query)

        assertEquals(1, page.entries.size)
        assertEquals(7, page.skipped)
        assertTrue(page.partial)
        assertEquals(8, page.rawCount)
    }

    @Test
    fun aNonEmptyPageWithNoReadableRowsIsAnErrorNotAnEmptyHistory() {
        val failure = assertFailsWith<ConnectionFailure> {
            GuestActivityParser.parse(
                listOf(row(start = 1_610_612_736, guest = 101)),
                NODE,
                GUEST,
                query,
            )
        }
        assertEquals(ConnectionProblem.response, failure.problem)
    }

    @Test
    fun aShapeOrPageOverTheBoundIsRejected() {
        assertFailsWith<ConnectionFailure> {
            GuestActivityParser.parse(mapOf("data" to emptyList<Any?>()), NODE, GUEST, query)
        }
        val tooMany = List(query.limit + 1) { row(start = 1_610_612_736L + it) }
        assertFailsWith<ConnectionFailure> {
            GuestActivityParser.parse(tooMany, NODE, GUEST, query)
        }
    }

    @Test
    fun anEmptyListIsARealEmptyPage() {
        val page = GuestActivityParser.parse(emptyList<Any?>(), NODE, GUEST, query)
        assertEquals(0, page.entries.size)
        assertEquals(0, page.skipped)
        assertTrue(page.reachedEnd)
    }

    @Test
    fun requestPathsAreBoundedAndGuestScoped() {
        assertEquals(
            "nodes/pve/tasks?vmid=100&start=0&limit=50",
            GuestActivityRequests.list(NODE, GuestActivityQuery(GUEST)),
        )
        assertEquals(
            "nodes/pve/tasks?vmid=100&start=50&limit=25",
            GuestActivityRequests.list(NODE, GuestActivityQuery(GUEST, start = 50, limit = 25)),
        )
        assertFailsWith<ConnectionFailure> {
            GuestActivityRequests.list("../node", GuestActivityQuery(GUEST))
        }
        assertFailsWith<ConnectionFailure> {
            GuestActivityRequests.list(NODE, GuestActivityQuery(99))
        }
        assertFailsWith<ConnectionFailure> {
            GuestActivityRequests.list(NODE, GuestActivityQuery(GUEST, start = -1, limit = 51))
        }
    }
}
