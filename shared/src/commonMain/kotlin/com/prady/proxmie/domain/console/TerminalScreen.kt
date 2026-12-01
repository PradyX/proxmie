package com.prady.proxmie.domain.console

/**
 * A small VT screen model for interactive output that redraws by moving the
 * cursor: tmux panes and whiptail dialogs. [ConsoleTranscript] is a line buffer
 * and is right for a shell prompt, but it cannot show a dialog that positions
 * text, which is why such output used to print as escape soup. This keeps the
 * actual grid instead: printable text, cursor addressing, erase, scrolling and
 * the alternate screen.
 *
 * Colour changes are accepted and dropped; the pane renders in one ink. The
 * grid is fixed at construction, matching the size the shell was told.
 */
class TerminalScreen(
    val columns: Int = 150,
    val rows: Int = 48,
) {
    private var primary = blank()
    private var alternate = blank()
    private var screen = primary
    private var onAlternate = false

    var row = 0
        private set
    var column = 0
        private set

    private var primaryRow = 0
    private var primaryColumn = 0
    private var alternateRow = 0
    private var alternateColumn = 0

    private var escape = Escape.none
    private val sequence = StringBuilder()

    private enum class Escape { none, esc, csi, osc, oscEsc, charset }

    private fun blank(): Array<CharArray> = Array(rows) { CharArray(columns) { ' ' } }

    /** The visible screen, trailing blanks trimmed off each line. */
    fun lines(): List<String> {
        val rendered = screen.map { line ->
            var end = line.size
            while (end > 0 && line[end - 1] == ' ') end--
            line.concatToString(0, end)
        }
        var last = rendered.size
        while (last > 0 && rendered[last - 1].isEmpty()) last--
        return rendered.subList(0, last).toList()
    }

    fun clear() {
        primary = blank()
        alternate = blank()
        screen = primary
        onAlternate = false
        row = 0
        column = 0
        primaryRow = 0
        primaryColumn = 0
        alternateRow = 0
        alternateColumn = 0
        escape = Escape.none
        sequence.clear()
    }

    /** Feeds one decoded chunk. Returns true when the visible grid changed. */
    fun append(chunk: String): Boolean {
        var changed = false
        for (char in chunk) {
            changed = when (escape) {
                Escape.none -> print(char) || changed
                Escape.esc -> {
                    enterEscape(char)
                    true
                }
                Escape.csi -> {
                    if (char in '@'..'~') {
                        val applied = applyControl(char)
                        escape = Escape.none
                        applied
                    } else {
                        if (sequence.length < 64) sequence.append(char)
                        true
                    }
                }
                Escape.osc -> {
                    if (char == '\u0007') {
                        escape = Escape.none
                    } else if (char == '\u001b') {
                        escape = Escape.oscEsc
                    }
                    true
                }
                Escape.oscEsc -> {
                    escape = if (char == '\\') Escape.none else Escape.osc
                    true
                }
                Escape.charset -> {
                    escape = Escape.none
                    true
                }
            }
        }
        return changed
    }

    private fun enterEscape(char: Char) {
        escape = when (char) {
            '[' -> {
                sequence.clear()
                Escape.csi
            }
            ']' -> Escape.osc
            '(', ')', '*', '+', '-', '.', '/' -> Escape.charset
            '7' -> {
                saveCursor()
                Escape.none
            }
            '8' -> {
                restoreCursor()
                Escape.none
            }
            'D' -> {
                lineFeed()
                Escape.none
            }
            'E' -> {
                column = 0
                lineFeed()
                Escape.none
            }
            'M' -> {
                reverseIndex()
                Escape.none
            }
            'c' -> {
                clear()
                Escape.none
            }
            else -> Escape.none
        }
    }

    private fun print(char: Char): Boolean {
        when (char) {
            '\u001b' -> {
                escape = Escape.esc
                return false
            }
            '\n' -> {
                lineFeed()
                return true
            }
            '\r' -> {
                column = 0
                return false
            }
            '\b' -> {
                if (column > 0) column--
                return false
            }
            '\t' -> {
                column = minOf(columns - 1, (column / 8 + 1) * 8)
                return true
            }
            '\u0007', '\u0000' -> return false
            else -> {
                if (char.code < 0x20) return false
                write(char)
                return true
            }
        }
    }

    private fun write(char: Char) {
        if (row !in 0 until rows || column !in 0 until columns) return
        screen[row][column] = char
        if (column < columns - 1) {
            column++
        } else {
            column = 0
            lineFeed()
        }
    }

    private fun lineFeed() {
        if (row < rows - 1) {
            row++
        } else {
            scrollUp(1)
        }
    }

    private fun reverseIndex() {
        if (row > 0) {
            row--
        } else {
            scrollDown(1)
        }
    }

    // Rows are moved, never shared: filling a row that another index still
    // points at would blank both.
    private fun scrollUp(count: Int) {
        val amount = count.coerceIn(1, rows)
        val moved = screen.copyOfRange(amount, rows)
        for (index in moved.indices) screen[index] = moved[index]
        for (index in rows - amount until rows) screen[index] = CharArray(columns) { ' ' }
    }

    private fun scrollDown(count: Int) {
        val amount = count.coerceIn(1, rows)
        val moved = screen.copyOfRange(0, rows - amount)
        for (index in moved.indices) screen[index + amount] = moved[index]
        for (index in 0 until amount) screen[index] = CharArray(columns) { ' ' }
    }

    private fun saveCursor() {
        if (onAlternate) {
            alternateRow = row
            alternateColumn = column
        } else {
            primaryRow = row
            primaryColumn = column
        }
    }

    private fun restoreCursor() {
        if (onAlternate) {
            row = alternateRow
            column = alternateColumn
        } else {
            row = primaryRow
            column = primaryColumn
        }
        clampCursor()
    }

    private fun clampCursor() {
        row = row.coerceIn(0, rows - 1)
        column = column.coerceIn(0, columns - 1)
    }

    private fun applyControl(final: Char): Boolean {
        val private = sequence.startsWith("?")
        val params = sequence.toString()
            .removePrefix("?")
            .split(';')
            .map { part -> part.toIntOrNull() ?: 0 }
        fun param(index: Int, fallback: Int = 1): Int {
            val value = params.getOrNull(index) ?: 0
            return if (value == 0) fallback else value
        }
        when (final) {
            'H', 'f' -> {
                row = param(0) - 1
                column = param(1) - 1
                clampCursor()
            }
            'A' -> {
                row -= param(0)
                clampCursor()
            }
            'B' -> {
                row += param(0)
                clampCursor()
            }
            'C' -> {
                column += param(0)
                clampCursor()
            }
            'D' -> {
                column -= param(0)
                clampCursor()
            }
            'E' -> {
                row += param(0)
                column = 0
                clampCursor()
            }
            'F' -> {
                row -= param(0)
                column = 0
                clampCursor()
            }
            'G' -> {
                column = param(0) - 1
                clampCursor()
            }
            'd' -> {
                row = param(0) - 1
                clampCursor()
            }
            'J' -> when (params.firstOrNull() ?: 0) {
                1 -> {
                    for (index in 0 until row) screen[index].fill(' ')
                    for (index in 0 until column) screen[row][index] = ' '
                }
                2, 3 -> screen.forEach { it.fill(' ') }
                else -> {
                    for (index in column until columns) screen[row][index] = ' '
                    for (index in row + 1 until rows) screen[index].fill(' ')
                }
            }
            'K' -> when (params.firstOrNull() ?: 0) {
                1 -> for (index in 0..minOf(column, columns - 1)) screen[row][index] = ' '
                2 -> screen[row].fill(' ')
                else -> for (index in column until columns) screen[row][index] = ' '
            }
            'L' -> {
                val amount = param(0).coerceAtMost(rows - row)
                val moved = screen.copyOfRange(row, rows - amount)
                for (index in moved.indices) screen[row + amount + index] = moved[index]
                for (index in row until row + amount) screen[index] = CharArray(columns) { ' ' }
            }
            'M' -> {
                val amount = param(0).coerceAtMost(rows - row)
                val moved = screen.copyOfRange(row + amount, rows)
                for (index in moved.indices) screen[row + index] = moved[index]
                for (index in rows - amount until rows) screen[index] = CharArray(columns) { ' ' }
            }
            'P' -> {
                val amount = param(0).coerceAtMost(columns - column)
                screen[row].copyInto(
                    destination = screen[row],
                    destinationOffset = column,
                    startIndex = column + amount,
                    endIndex = columns,
                )
                for (index in columns - amount until columns) screen[row][index] = ' '
            }
            '@' -> {
                val amount = param(0).coerceAtMost(columns - column)
                screen[row].copyInto(
                    destination = screen[row],
                    destinationOffset = column + amount,
                    startIndex = column,
                    endIndex = columns - amount,
                )
                for (index in column until column + amount) screen[row][index] = ' '
            }
            'X' -> {
                val amount = param(0).coerceAtMost(columns - column)
                for (index in column until column + amount) screen[row][index] = ' '
            }
            'S' -> scrollUp(param(0))
            'T' -> scrollDown(param(0))
            's' -> saveCursor()
            'u' -> restoreCursor()
            'h', 'l' -> {
                if (private) applyPrivateModes(final == 'h', params)
            }
        }
        return true
    }

    private fun applyPrivateModes(enabled: Boolean, params: List<Int>) {
        for (mode in params) {
            when (mode) {
                47, 1047, 1049 -> switchScreen(enabled)
            }
        }
    }

    private fun switchScreen(toAlternate: Boolean) {
        if (toAlternate == onAlternate) return
        saveCursor()
        onAlternate = toAlternate
        screen = if (toAlternate) alternate else primary
        restoreCursor()
    }
}
