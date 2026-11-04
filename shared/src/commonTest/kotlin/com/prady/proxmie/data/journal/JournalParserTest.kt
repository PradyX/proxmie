package com.prady.proxmie.data.journal

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.journal.JournalQuery
import com.prady.proxmie.domain.journal.JournalSeverity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JournalParserTest {
    @Test
    fun textLinesAndStructuredRowsBothRead() {
        val page = JournalParser.parse(
            listOf(
                mapOf("n" to 1, "t" to "Oct 05 10:00:00 pve kernel: Out of memory: Killed process 1"),
                mapOf(
                    "timestamp" to 1_762_300_060,
                    "priority" to 3,
                    "message" to "pved[123]: Failed to start pveproxy.service",
                    "ident" to "pved",
                    "unit" to "pveproxy.service",
                    "pid" to 123,
                    "boot" to "boot-a",
                    "cursor" to "cursor-1",
                ),
                "a plain line",
            ),
        )

        assertTrue(page.monitored)
        assertEquals(3, page.entries.size)
        assertEquals(0, page.skipped)
        assertEquals(JournalSeverity.unknown, page.entries[0].severity)
        assertTrue(page.entries[0].kernel)
        assertNull(page.entries[0].timestamp)
        assertEquals(JournalSeverity.error, page.entries[1].severity)
        assertEquals("pved", page.entries[1].identifier)
        assertEquals(123, page.entries[1].pid)
        assertEquals("boot-a", page.entries[1].bootId)
        assertEquals("cursor-1", page.lastCursor)
        // One row has no timestamp, so the window is honestly partial.
        assertTrue(page.partial)
    }

    @Test
    fun aJsonStringArrayIsAcceptedWhenTheFramingStreams() {
        val page = JournalParser.parse("""
            [{"timestamp":1762300000,"priority":6,"message":"hello"}]
        """.trimIndent())
        assertEquals(1, page.entries.size)
        assertEquals(JournalSeverity.informational, page.entries.single().severity)
    }

    @Test
    fun invalidRowsAreCountedButTheirContentNeverSurfaces() {
        val page = JournalParser.parse(
            listOf(
                mapOf("n" to 1),
                42,
                mapOf("t" to ""),
                mapOf("t" to "kept"),
            ),
        )
        assertEquals(1, page.entries.size)
        assertEquals(3, page.skipped)
        assertTrue(page.partial)
    }

    @Test
    fun controlCharactersAreStrippedAndLongTextIsCapped() {
        val noisy = "a\u0000b\u001fc" + "x".repeat(JournalParser.maxMessage + 100)
        val page = JournalParser.parse(listOf(mapOf("t" to noisy)))
        val message = page.entries.single().message
        assertFalse(message.contains('\u0000'))
        assertFalse(message.contains('\u001f'))
        assertEquals(JournalParser.maxMessage, message.length)
    }

    @Test
    fun prioritiesOutsideSyslogStayUnknown() {
        assertEquals(JournalSeverity.emergency, JournalSeverity.fromPriority(0))
        assertEquals(JournalSeverity.debug, JournalSeverity.fromPriority(7))
        assertEquals(JournalSeverity.unknown, JournalSeverity.fromPriority(8))
        assertEquals(JournalSeverity.unknown, JournalSeverity.fromPriority(-1))
        assertEquals(JournalSeverity.unknown, JournalSeverity.fromPriority("nope"))
        assertEquals(JournalSeverity.unknown, JournalSeverity.fromPriority(null))
    }

    @Test
    fun anUnreadableShapeIsAnErrorNotAnEmptyLog() {
        val failure = assertFailsWith<ConnectionFailure> {
            JournalParser.parse(mapOf("data" to "not a list"))
        }
        assertEquals(ConnectionProblem.response, failure.problem)
    }

    @Test
    fun anOverlongListOrStringIsRejectedBeforeItIsRead() {
        val rows = List(JournalQuery.maxLines + 1) { mapOf("t" to "line $it") }
        assertFailsWith<ConnectionFailure> { JournalParser.parse(rows) }
        assertFailsWith<ConnectionFailure> {
            JournalParser.parse("[".repeat(JournalParser.maxCharacters + 1))
        }
    }

    @Test
    fun anUnmonitoredReadCanNeverLookEmpty() {
        val page = JournalParser.parse(emptyList<Any?>(), monitored = false)
        assertFalse(page.monitored)
        assertTrue(page.entries.isEmpty())
        assertTrue(page.partial)
    }

    @Test
    fun permissionAndJournalPathsAreBoundedBeforeTransport() {
        assertEquals(
            "access/permissions?path=%2Fnodes%2Fpve",
            NodeJournalRequests.permissions("pve"),
        )
        assertEquals(
            "nodes/pve/journal?lastentries=400",
            NodeJournalRequests.journal("pve", "lastentries=400"),
        )
        assertEquals(
            "lastentries=400&startcursor=cursor-1",
            NodeJournalRequests.query(JournalQuery(startCursor = "cursor-1")),
        )
        assertFailsWith<ConnectionFailure> { NodeJournalRequests.permissions("../etc") }
        assertFailsWith<ConnectionFailure> { NodeJournalRequests.journal("pve", "line\nbreak") }
        assertFailsWith<ConnectionFailure> {
            NodeJournalRequests.journal("pve", "x".repeat(NodeJournalRequests.MAX_QUERY_LENGTH + 1))
        }
    }

    @Test
    fun anOverlongCursorIsDroppedRatherThanInvalidatingTheRead() {
        val query = NodeJournalRequests.query(
            JournalQuery(startCursor = "c".repeat(300)),
        )
        assertEquals("lastentries=400", query)
    }
}
