package com.prady.proxmie.domain.console

import kotlin.test.Test
import kotlin.test.assertEquals

class TerminalScreenTest {

    @Test
    fun cursorAddressingPlacesTextAndDropsTheSequence() {
        val screen = TerminalScreen(columns = 20, rows = 4)
        screen.append("\u001b[2;3Hmenu")
        assertEquals(listOf("", "  menu"), screen.lines())
    }

    @Test
    fun colourAttributesAreAcceptedWithoutReachingTheGrid() {
        val screen = TerminalScreen(columns = 20, rows = 2)
        screen.append("\u001b[30m\u001b[47mred on white\u001b[m")
        assertEquals(listOf("red on white"), screen.lines())
    }

    @Test
    fun charsetDesignatorsAreConsumed() {
        val screen = TerminalScreen(columns = 20, rows = 2)
        screen.append("a\u001b(Bb\u001b)0c")
        assertEquals(listOf("abc"), screen.lines())
    }

    @Test
    fun clearScreenEmptiesTheGrid() {
        val screen = TerminalScreen(columns = 20, rows = 3)
        screen.append("one\r\ntwo\r\n\u001b[2J\u001b[H")
        assertEquals(emptyList(), screen.lines())
    }

    @Test
    fun eraseLineFromTheCursorKeepsWhatCameBefore() {
        val screen = TerminalScreen(columns = 20, rows = 2)
        screen.append("keep this\u001b[6G\u001b[K")
        assertEquals(listOf("keep"), screen.lines())
    }

    @Test
    fun theAlternateScreenHidesThePrimaryBufferAndComesBack() {
        val screen = TerminalScreen(columns = 20, rows = 3)
        screen.append("shell$ ")
        screen.append("\u001b[?1049h\u001b[2J\u001b[Hdialog")
        assertEquals(listOf("dialog"), screen.lines())
        screen.append("\u001b[?1049l")
        assertEquals(listOf("shell$"), screen.lines())
    }

    @Test
    fun aFullScreenRedrawKeepsItsRowsInOrder() {
        val screen = TerminalScreen(columns = 24, rows = 5)
        screen.append("\u001b[2J\u001b[H")
        screen.append("\u001b[1;1HDefault Install")
        screen.append("\u001b[2;1HAdvanced Install")
        screen.append("\u001b[3;1HUser Defaults")
        assertEquals(
            listOf("Default Install", "Advanced Install", "User Defaults"),
            screen.lines(),
        )
    }

    @Test
    fun writingPastTheLastColumnWrapsToTheNextRow() {
        val screen = TerminalScreen(columns = 4, rows = 3)
        screen.append("abcdef")
        assertEquals(listOf("abcd", "ef"), screen.lines())
    }

    @Test
    fun aNewlineAtTheBottomScrollsTheScreen() {
        val screen = TerminalScreen(columns = 10, rows = 3)
        screen.append("one\r\ntwo\r\nthree\r\nfour")
        assertEquals(listOf("two", "three", "four"), screen.lines())
    }

    @Test
    fun deleteLinePullsTheRowsBelowUp() {
        val screen = TerminalScreen(columns = 10, rows = 4)
        screen.append("\u001b[1;1Hone\u001b[2;1Htwo\u001b[3;1Hthree")
        screen.append("\u001b[2;1H\u001b[M")
        assertEquals(listOf("one", "three"), screen.lines())
    }

    @Test
    fun saveAndRestoreCursorReturnToTheSameCell() {
        val screen = TerminalScreen(columns = 20, rows = 3)
        screen.append("\u001b[2;5H\u001b[s\u001b[1;1Htop\u001b[uhere")
        assertEquals(listOf("top", "    here"), screen.lines())
    }
}
