package com.prady.proxmie.domain.journal

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private fun entry(
    at: Long,
    cursor: String = "c$at",
    message: String = "message $at",
    severity: JournalSeverity = JournalSeverity.informational,
    kernel: Boolean = false,
    boot: String = "boot-a",
) = JournalEntry(
    timestamp = Instant.fromEpochMilliseconds(at),
    cursor = cursor,
    message = message,
    severity = severity,
    kernel = kernel,
    bootId = boot,
)

private fun page(vararg entries: JournalEntry, partial: Boolean = false) =
    JournalPage(entries = entries.toList(), monitored = true, partial = partial)

class JournalDomainTest {
    @Test
    fun aWindowOrdersOldestFirstAndKeepsTheNewestCursor() {
        val window = JournalWindow().merge(
            page(entry(at = 2_000), entry(at = 1_000)),
        )

        assertEquals(listOf(1_000L, 2_000L), window.entries.map { it.timestamp!!.toEpochMilliseconds() })
        // Upstream sends newest-first, so catch-up must resume from c2000.
        assertEquals("c2000", window.lastCursor)
        assertFalse(window.partial)
        assertFalse(window.capped)
    }

    @Test
    fun catchUpDeduplicatesAndAppendsOnlyNewLines() {
        val window = JournalWindow()
            .merge(page(entry(at = 2_000), entry(at = 1_000)))
            .merge(page(entry(at = 3_000), entry(at = 2_000)))

        assertEquals(3, window.entries.size)
        assertEquals("c3000", window.lastCursor)
        assertEquals(
            listOf(1_000L, 2_000L, 3_000L),
            window.entries.map { it.timestamp!!.toEpochMilliseconds() },
        )
    }

    @Test
    fun aBootChangeResetsTheWindowInsteadOfJoiningTwoTimelines() {
        val window = JournalWindow()
            .merge(page(entry(at = 1_000, boot = "boot-a")))
            .merge(page(entry(at = 2_000, boot = "boot-b")))

        assertEquals(1, window.entries.size)
        assertEquals("boot-b", window.bootId)
        assertEquals("c2000", window.lastCursor)
    }

    @Test
    fun theWindowIsBoundedAndSaysSo() {
        val newestFirst = (601 downTo 1).map { entry(at = it.toLong()) }
        val window = JournalWindow().merge(JournalWindowPage.of(newestFirst))

        assertEquals(JournalWindow.maxEntries, window.entries.size)
        assertTrue(window.capped)
        assertTrue(window.partial)
        assertEquals(2L, window.entries.first().timestamp!!.toEpochMilliseconds())
        assertEquals(601L, window.entries.last().timestamp!!.toEpochMilliseconds())
    }

    @Test
    fun unknownSeverityNeverPassesAProblemBand() {
        val unknown = entry(at = 1_000, severity = JournalSeverity.unknown)
        val warning = entry(at = 2_000, severity = JournalSeverity.warning)
        val error = entry(at = 3_000, severity = JournalSeverity.error)
        val debug = entry(at = 4_000, severity = JournalSeverity.debug)

        assertEquals(
            listOf(warning, error),
            JournalViewFilter(severity = JournalSeverityFilter.warningsAndUp)
                .apply(listOf(unknown, warning, error, debug)),
        )
        assertEquals(
            listOf(error),
            JournalViewFilter(severity = JournalSeverityFilter.errorsAndUp)
                .apply(listOf(unknown, warning, error, debug)),
        )
        assertEquals(
            listOf(error),
            JournalViewFilter(severity = JournalSeverityFilter.problems)
                .apply(listOf(unknown, warning, error, debug)),
        )
    }

    @Test
    fun searchAndSourceFiltersOnlyNarrowTheWindow() {
        val kernel = entry(at = 1_000, message = "zfs pool degraded", kernel = true)
        val unit = entry(at = 2_000, message = "pved started", kernel = false)
        val entries = listOf(kernel, unit)

        assertEquals(
            listOf(kernel),
            JournalViewFilter(search = "ZFS").apply(entries),
        )
        assertEquals(
            listOf(kernel),
            JournalViewFilter(source = JournalSourceFilter.kernel).apply(entries),
        )
        assertEquals(
            listOf(unit),
            JournalViewFilter(source = JournalSourceFilter.services).apply(entries),
        )
        assertEquals(2, entries.size, "filtering must not mutate the source window")
    }

    @Test
    fun reviewedRulesGroupKnownEvidenceAndKeepSevereUnknowns() {
        val oom = entry(
            at = 1_000,
            message = "kernel: Out of memory: Killed process 123 (postgres)",
            severity = JournalSeverity.error,
            kernel = true,
        )
        val io = entry(at = 2_000, message = "blk_update_request: I/O error, dev sda", severity = JournalSeverity.error)
        val filesystem = entry(at = 3_000, message = "zfs pool tank is degraded", severity = JournalSeverity.error)
        val service = entry(at = 4_000, message = "Failed to start pveproxy.service", severity = JournalSeverity.error)
        val severe = entry(at = 5_000, message = "unexpected critical state", severity = JournalSeverity.critical)

        val findings = classifyJournal(listOf(oom, io, filesystem, service, severe))

        assertEquals(
            setOf("oom", "io", "filesystem", "service", "severe"),
            findings.map { it.kind }.toSet(),
        )
        assertTrue(findings.none { it.example.message.isEmpty() })
    }

    @Test
    fun aQuietWindowHasNoFindingsRatherThanACleanClaim() {
        val findings = classifyJournal(
            listOf(
                entry(at = 1_000, severity = JournalSeverity.informational),
                entry(at = 2_000, severity = JournalSeverity.debug),
            ),
        )
        assertTrue(findings.isEmpty())
    }

    @Test
    fun aPageOutsideTheMonitoredContractNeverOpensAWindow() {
        val window = JournalWindow().merge(
            JournalPage(entries = listOf(entry(at = 1_000)), monitored = false, partial = true),
        )
        assertTrue(window.entries.isEmpty())
        assertNull(window.lastCursor)
    }
}

/** Small adapter so the cap test reads as one page without repeating the helper. */
private object JournalWindowPage {
    fun of(entries: List<JournalEntry>): JournalPage =
        JournalPage(entries = entries, monitored = true, partial = false)
}
