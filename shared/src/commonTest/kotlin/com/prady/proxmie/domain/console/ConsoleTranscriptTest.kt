package com.prady.proxmie.domain.console

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConsoleTranscriptTest {

    @Test
    fun carriageReturnOverwritesTheCurrentLine() {
        val transcript = ConsoleTranscript()
        transcript.append("hello\rHE")
        assertEquals(listOf("HEllo"), transcript.lines)
    }

    @Test
    fun backspaceMovesTheCursorBack() {
        val transcript = ConsoleTranscript()
        transcript.append("abc\bX")
        assertEquals(listOf("abX"), transcript.lines)
    }

    @Test
    fun newlinesCommitLines() {
        val transcript = ConsoleTranscript()
        transcript.append("one\ntwo\n")
        assertEquals(listOf("one", "two", ""), transcript.lines)
        assertEquals("one\ntwo\n", transcript.text)
    }

    @Test
    fun ansiColourSequencesAreStripped() {
        val transcript = ConsoleTranscript()
        transcript.append("\u001b[31mred\u001b[0m plain")
        assertEquals(listOf("red plain"), transcript.lines)
    }

    @Test
    fun anEscapeSplitAcrossChunksIsStillStripped() {
        val transcript = ConsoleTranscript()
        transcript.append("before\u001b[3")
        transcript.append("1mafter")
        assertEquals(listOf("beforeafter"), transcript.lines)
    }

    @Test
    fun aScreenClearSequenceEmptiesTheBuffer() {
        val transcript = ConsoleTranscript()
        transcript.append("one\ntwo\u001b[2J")
        assertEquals(listOf(""), transcript.lines)
    }

    @Test
    fun theBufferKeepsAtMostItsLineLimit() {
        val transcript = ConsoleTranscript(maxLines = 3)
        repeat(5) { transcript.append("line$it\n") }
        assertEquals(listOf("line2", "line3", "line4", ""), transcript.lines)
    }

    @Test
    fun utf8SplitAcrossFramesIsReassembled() {
        val decoder = Utf8Stream()
        val bytes = "é".encodeToByteArray()
        assertEquals("", decoder.append(bytes.copyOfRange(0, 1)))
        assertEquals("é", decoder.append(bytes.copyOfRange(1, 2)))
    }

    @Test
    fun aMultiByteCharacterAndAsciiInOneChunkSurvive() {
        val decoder = Utf8Stream()
        assertEquals("ok é", decoder.append("ok é".encodeToByteArray()))
    }

    @Test
    fun invalidBytesDoNotStopLaterOutput() {
        val decoder = Utf8Stream()
        decoder.append(byteArrayOf(0xff.toByte()))
        assertTrue(decoder.append("next".encodeToByteArray()).endsWith("next"))
    }
}
