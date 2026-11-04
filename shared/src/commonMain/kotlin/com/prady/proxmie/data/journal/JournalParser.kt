package com.prady.proxmie.data.journal

import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.journal.JournalEntry
import com.prady.proxmie.domain.journal.JournalPage
import com.prady.proxmie.domain.journal.JournalQuery
import com.prady.proxmie.domain.journal.JournalSeverity
import kotlin.math.roundToInt
import kotlin.time.Instant
import kotlinx.serialization.json.Json

/**
 * Parses one node journal read. Everything is whitelisted: rows that fail
 * bounds are counted and skipped, never surfaced. Proxmox answers with an
 * array of `{n, t}` lines; a JSON string containing that array is accepted
 * too because some deployments stream the framing.
 */
object JournalParser {
    const val maxMessage = 2000
    const val maxCharacters = 4_000_000
    const val maxLines = JournalQuery.maxLines

    val invalid: ConnectionFailure = ConnectionFailure(
        ConnectionProblem.response,
        "The node journal could not be read as a bounded list. Its content stays " +
            "unknown rather than guessed.",
    )

    private val CONTROL = Regex("[\\u0000-\\u001F\\u007F]")

    /**
     * Text-line framing carries no separate identifier field, so kernel origin
     * is observed from the conventional `kernel:` prefix journal text lines
     * use. It is an observation, not a guarantee.
     */
    private val KERNEL_PREFIX = Regex(
        """^(?:[A-Z][a-z]{2} +\d{1,2} +\d{2}:\d{2}:\d{2} )?\S* ?kernel: """,
    )

    fun parse(data: Any?, monitored: Boolean = true): JournalPage {
        if (!monitored) return JournalPage.unmonitored()
        val rows: List<Any?> = when (data) {
            is List<*> -> data
            is String -> {
                val trimmed = data.trim()
                if (trimmed.length > maxCharacters) throw invalid
                val decoded = try {
                    Json.parseToJsonElement(trimmed).toPlain()
                } catch (_: Exception) {
                    null
                }
                decoded as? List<*> ?: throw invalid
            }
            else -> throw invalid
        }
        if (rows.size > maxLines) throw invalid

        var skipped = 0
        val entries = ArrayList<JournalEntry>(rows.size)
        var lastCursor: String? = null
        var oldest: Instant? = null
        var newest: Instant? = null
        for (row in rows) {
            val entry = entry(row)
            if (entry == null) {
                skipped++
                continue
            }
            lastCursor = entry.cursor ?: lastCursor
            val at = entry.timestamp
            if (at != null) {
                if (oldest == null || at < oldest) oldest = at
                if (newest == null || at > newest) newest = at
            }
            entries.add(entry)
        }
        return JournalPage(
            entries = entries,
            monitored = true,
            // A row without a timestamp is readable evidence, but the window
            // cannot place it, so the read stays partial rather than complete.
            partial = skipped > 0 || entries.any { it.timestamp == null },
            oldest = oldest,
            newest = newest,
            lastCursor = lastCursor,
            skipped = skipped,
        )
    }

    /**
     * Accepts text lines (`{"n":1,"t":"Oct 05 10:00:00 host msg"}`), the
     * structured shape (`{"timestamp":…,"priority":…,"message":…}`) and plain
     * strings. Unknown shapes are skipped, not guessed.
     */
    private fun entry(row: Any?): JournalEntry? {
        if (row is String) {
            val message = message(row) ?: return null
            return JournalEntry(
                timestamp = null,
                cursor = null,
                message = message,
                severity = JournalSeverity.unknown,
                kernel = lineLooksKernel(message),
            )
        }
        val map = row as? Map<*, *> ?: return null
        val text = map["t"] ?: map["message"] ?: map["msg"]
        val message = (text as? String)?.let(::message) ?: return null
        val cursor = (map["cursor"] as? String)?.takeIf { it.length <= 256 }
        val identifierValue = map["ident"] ?: map["identifier"] ?: map["syslog_identifier"]
        val unitValue = map["unit"] ?: map["_SYSTEMD_UNIT"] ?: map["unit_name"]
        return JournalEntry(
            timestamp = timestamp(map),
            cursor = cursor,
            message = message,
            severity = JournalSeverity.fromPriority(map["priority"] ?: map["prio"]),
            identifier = short(identifierValue, 80),
            unit = short(unitValue, 120),
            pid = pid(map["pid"]),
            kernel = map["kernel"] == true ||
                (identifierValue is String && identifierValue == "kernel") ||
                (identifierValue == null && lineLooksKernel(message)),
            bootId = short(map["boot"] ?: map["boot_id"], 64),
        )
    }

    private fun lineLooksKernel(message: String): Boolean = KERNEL_PREFIX.containsMatchIn(message)

    private fun timestamp(map: Map<*, *>): Instant? {
        val raw = map["timestamp"] ?: map["time"]
        val number = when (raw) {
            is Number -> raw.toDouble()
            is String -> raw.toDoubleOrNull()
            else -> null
        }
        if (number == null || !number.isFinite() ||
            number < 946_684_800.0 || number > 7_258_118_400.0
        ) {
            return null
        }
        val seconds = number.toLong()
        val milliseconds = ((number - seconds) * 1000).roundToInt()
        return Instant.fromEpochMilliseconds(seconds * 1000L + milliseconds)
    }

    private fun message(value: Any?): String? {
        if (value !is String || value.isEmpty()) return null
        // Clean first, then cap: a long line is truncated evidence, not dropped
        // evidence. Only shapes with no readable text at all are skipped.
        val clean = value.replace(CONTROL, " ").trim()
        if (clean.isEmpty()) return null
        return if (clean.length > maxMessage) clean.substring(0, maxMessage) else clean
    }

    private fun short(value: Any?, limit: Int): String? {
        if (value !is String || value.isEmpty() || value.length > limit) return null
        val clean = value.replace(CONTROL, " ").trim()
        return clean.ifEmpty { null }
    }

    private fun pid(value: Any?): Int? {
        val number = when (value) {
            is Int -> value
            is Long -> value.takeIf { it in 1..4_194_304 }?.toInt()
            is Number -> value.toDouble().takeIf { it % 1.0 == 0.0 }?.toInt()
            is String -> value.toIntOrNull()
            else -> null
        } ?: return null
        return number.takeIf { it in 1..4_194_304 }
    }
}
