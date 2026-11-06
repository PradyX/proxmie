package com.prady.proxmie.domain.console

/**
 * A bounded terminal line buffer. It understands what a real shell needs to be
 * readable without a cursor-addressing emulator: CR overwrite, backspace,
 * newline, tabs, and ANSI control sequences stripped out (including screen
 * clear). Anything that would address the cursor directly is dropped rather
 * than printed as escape soup.
 *
 * It never grows without limit: at most [maxLines] completed lines and
 * [maxChars] characters are retained, and the oldest lines fall off first.
 */
class ConsoleTranscript(
    private val maxLines: Int = 2_000,
    private val maxChars: Int = 200_000,
    private val maxLineLength: Int = 4_096,
) {
    private val completed = ArrayDeque<String>()
    private val current = StringBuilder()
    private var column = 0
    private var retainedChars = 0

    private var escape = Escape.none
    private val sequence = StringBuilder()

    private enum class Escape { none, esc, csi, osc, oscEsc }

    val lines: List<String>
        get() = buildList {
            addAll(completed)
            add(current.toString())
        }

    val text: String get() = lines.joinToString("\n")

    fun clear() {
        completed.clear()
        current.clear()
        column = 0
        retainedChars = 0
        escape = Escape.none
        sequence.clear()
    }

    /** Feeds one decoded chunk. Returns true when the visible buffer changed. */
    fun append(chunk: String): Boolean {
        var changed = false
        for (char in chunk) {
            when (escape) {
                Escape.none -> changed = print(char) || changed
                Escape.esc -> {
                    escape = when (char) {
                        '[' -> {
                            sequence.clear()
                            Escape.csi
                        }
                        ']' -> {
                            sequence.clear()
                            Escape.osc
                        }
                        else -> Escape.none
                    }
                }
                Escape.csi -> {
                    if (char in '@'..'~') {
                        changed = applyControl(char) || changed
                        escape = Escape.none
                    } else {
                        sequence.append(char)
                    }
                }
                Escape.osc -> {
                    if (char == '\u0007') {
                        escape = Escape.none
                    } else if (char == '\u001b') {
                        escape = Escape.oscEsc
                    }
                }
                Escape.oscEsc -> {
                    escape = if (char == '\\') Escape.none else Escape.osc
                }
            }
        }
        return changed
    }

    private fun print(char: Char): Boolean {
        when (char) {
            '\u001b' -> {
                escape = Escape.esc
                return false
            }
            '\n' -> return newLine()
            '\r' -> {
                column = 0
                return false
            }
            '\b' -> {
                if (column > 0) column--
                return false
            }
            '\t' -> {
                val next = (column / 8 + 1) * 8
                while (column < next) write(' ')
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

    private fun applyControl(final: Char): Boolean {
        if (final == 'J' && sequence.contains('2')) {
            clear()
            return true
        }
        return false
    }

    private fun write(char: Char) {
        when {
            column < current.length -> {
                current.deleteAt(column)
                current.insert(column, char)
            }
            column > current.length -> {
                while (current.length < column && current.length < maxLineLength) {
                    current.append(' ')
                }
                if (current.length < maxLineLength) current.append(char)
            }
            current.length < maxLineLength -> current.append(char)
        }
        if (column < maxLineLength) column++
    }

    private fun newLine(): Boolean {
        val line = current.toString()
        current.clear()
        column = 0
        completed.addLast(line)
        retainedChars += line.length
        while (completed.size > maxLines ||
            (retainedChars > maxChars && completed.size > 1)
        ) {
            retainedChars -= completed.removeFirst().length
        }
        return true
    }
}

/**
 * Re-assembles UTF-8 split across WebSocket frames, so a multi-byte character
 * is never replaced by a pair of broken glyphs.
 */
class Utf8Stream {
    private var pending = ByteArray(0)

    fun append(bytes: ByteArray): String {
        val data = if (pending.isEmpty()) bytes else pending + bytes
        pending = ByteArray(0)
        if (data.isEmpty()) return ""
        var index = data.size - 1
        var continuations = 0
        while (index >= 0 && (data[index].toInt() and 0xC0) == 0x80 && continuations < 3) {
            index--
            continuations++
        }
        if (index < 0) {
            // Nothing but continuation bytes: keep a short tail, dump the rest.
            val cut = maxOf(0, data.size - 3)
            pending = data.copyOfRange(cut, data.size)
            return data.decodeToString(0, cut)
        }
        val lead = data[index].toInt() and 0xff
        val expected = when {
            lead < 0x80 -> 1
            lead in 0xC2..0xDF -> 2
            lead in 0xE0..0xEF -> 3
            lead in 0xF0..0xF4 -> 4
            else -> 0
        }
        if (expected == 0) return data.decodeToString()
        val available = data.size - index
        if (available >= expected) return data.decodeToString()
        pending = data.copyOfRange(index, data.size)
        return data.decodeToString(0, index)
    }
}
