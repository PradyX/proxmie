package com.prady.proxmie.data.storage

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.storage.TaskLogRequests
import com.prady.proxmie.domain.storage.TaskLogRun
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val TASK = "UPID:pve:0000ABCD:00000001:00000002:vzdump:100:root@pam:"

class TaskLogParserTest {
    private fun row(number: Int, text: String): Map<String, Any?> =
        mapOf("n" to number, "t" to text)

    private fun page(
        lines: List<Map<String, Any?>>,
        total: Any? = lines.size,
        start: Int = 0,
        limit: Int = 100,
    ): Map<String, Any?> = mapOf("lines" to lines, "total" to total)

    @Test
    fun requestUsesTheDocumentedPathPagingAndEncodedUpid() {
        val request = TaskLogRequests.page("pve", TASK, start = 100, limit = 50)
        assertEquals("GET", request.method)
        assertEquals(
            "nodes/pve/tasks/UPID%3Apve%3A0000ABCD%3A00000001%3A00000002%3Avzdump" +
                "%3A100%3Aroot%40pam%3A/log?start=100&limit=50",
            request.path,
        )
    }

    @Test
    fun successKeepsServerOrderAndUsesTotalForPaging() {
        val parsed = TaskLogParser.page(
            page(listOf(row(2, "second"), row(1, "first")), total = 3),
            start = 0,
            limit = 100,
        )

        assertEquals(listOf(1L, 2L), parsed.lines.map { it.number })
        assertEquals(listOf("first", "second"), parsed.lines.map { it.text })
        assertEquals(3, parsed.total)
        assertEquals(2, parsed.nextStart)
        assertTrue(parsed.hasMore)
    }

    @Test
    fun aFullPageThatEndsTheLogDoesNotOfferMore() {
        val parsed = TaskLogParser.page(
            page(listOf(row(1, "one"), row(2, "two")), total = 2),
            start = 0,
            limit = 2,
        )
        assertEquals(2, parsed.lines.size)
        assertEquals(false, parsed.hasMore)
    }

    @Test
    fun laterPagesRetainTheAbsoluteTotalAndNextStart() {
        val parsed = TaskLogParser.page(
            page(listOf(row(101, "later")), total = 150),
            start = 100,
            limit = 50,
        )
        assertEquals(150, parsed.total)
        assertEquals(101, parsed.nextStart)
        assertTrue(parsed.hasMore)
    }

    @Test
    fun proxmoxEmptyAndMissingFileMarkersAreNotShownAsTaskOutput() {
        val empty = TaskLogParser.page(
            page(listOf(row(1, "no content")), total = 1),
            start = 0,
            limit = 50,
        )
        assertTrue(empty.lines.isEmpty())
        assertEquals(false, empty.hasMore)

        val missing = TaskLogParser.page(
            page(listOf(row(1, "unable to open file - No such file or directory")), total = 1),
            start = 0,
            limit = 50,
        )
        assertTrue(missing.lines.isEmpty())
        assertTrue(missing.unavailable)
    }

    @Test
    fun statusMapsTheDocumentedRunningAndTerminalStates() {
        assertEquals(
            TaskLogRun.running,
            TaskLogParser.status(
                mapOf("upid" to TASK, "node" to "pve", "status" to "running"),
                "pve",
                TASK,
            ),
        )
        assertEquals(
            TaskLogRun.succeeded,
            TaskLogParser.status(
                mapOf(
                    "upid" to TASK,
                    "node" to "pve",
                    "status" to "stopped",
                    "exitstatus" to "OK",
                ),
                "pve",
                TASK,
            ),
        )
        assertEquals(
            TaskLogRun.warning,
            TaskLogParser.status(
                mapOf(
                    "upid" to TASK,
                    "node" to "pve",
                    "status" to "stopped",
                    "exitstatus" to "WARNINGS: 2",
                ),
                "pve",
                TASK,
            ),
        )
        assertEquals(
            TaskLogRun.failed,
            TaskLogParser.status(
                mapOf(
                    "upid" to TASK,
                    "node" to "pve",
                    "status" to "stopped",
                    "exitstatus" to "backup failed",
                ),
                "pve",
                TASK,
            ),
        )
    }

    @Test
    fun aMismatchedTaskOrUndocumentedStatusIsRefused() {
        val valid = mapOf(
            "upid" to TASK,
            "node" to "pve",
            "status" to "stopped",
            "exitstatus" to "OK",
        )
        assertFailsWith<ConnectionFailure> {
            TaskLogParser.status(valid, "pve2", TASK)
        }
        assertFailsWith<ConnectionFailure> {
            TaskLogParser.status(valid + mapOf("upid" to TASK.replace(":100:", ":101:")), "pve", TASK)
        }
        assertFailsWith<ConnectionFailure> {
            TaskLogParser.status(valid + mapOf("status" to "unknown"), "pve", TASK)
        }
        assertFailsWith<ConnectionFailure> {
            TaskLogParser.taskId("pve", "UPID:../bad")
        }
    }

    @Test
    fun malformedDuplicateOrOverLimitRowsAreRefused() {
        assertFailsWith<ConnectionFailure> {
            TaskLogParser.page(page(listOf(row(1, "one"), row(1, "duplicate"))), 0, 50)
        }
        assertFailsWith<ConnectionFailure> {
            TaskLogParser.page(page(listOf(row(1, "one"), row(2, "two"))), 0, 1)
        }
        assertFailsWith<ConnectionFailure> {
            TaskLogParser.page(page(listOf(row(2, "two")), total = 1), 0, 50)
        }
        assertFailsWith<ConnectionFailure> {
            TaskLogParser.page(mapOf("lines" to "not a list"), 0, 50)
        }
        assertFailsWith<ConnectionFailure> {
            TaskLogParser.page(page(emptyList(), total = 0), -1, 50)
        }
    }
}
