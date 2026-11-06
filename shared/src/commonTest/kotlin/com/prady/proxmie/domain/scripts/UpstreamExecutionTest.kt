package com.prady.proxmie.domain.scripts

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Ported from Flutter's `upstream_terminal_execution_test.dart` marker matrix. */
class UpstreamExecutionTest {
    private val nonce = "a".repeat(32)
    private val sent = mutableListOf<String>()

    private fun execution() = UpstreamTerminalExecution(
        submit = { text ->
            sent += text
            true
        },
        nonce = nonce,
    )

    private suspend fun UpstreamTerminalExecution.ready() {
        prepare()
        acceptOutput("\r\nPROXMIE_READY_$nonce\r\n")
    }

    @Test
    fun theCommandWrapperCarriesStartAndExitMarkers() {
        val execution = execution()
        val command = execution.command("bash -c 'echo hi'")
        assertTrue(command.startsWith("bash -c 'printf '"))
        assertTrue(command.contains("PROXMIE_STARTED_%s"))
        assertTrue(command.contains(nonce))
        assertTrue(command.contains("__proxmie_status=\$?"))
        assertTrue(command.contains("PROXMIE_EXIT_%s:%s"))
        assertTrue(command.contains("bash -c '\\''echo hi'\\''"))
        assertTrue(command.endsWith("'\r"))
    }

    @Test
    fun readinessIgnoresEchoUnrelatedAndOversizedLines() = runTest {
        val execution = execution()
        execution.prepare()
        assertEquals(UpstreamTerminalPhase.checking, execution.phase)
        assertEquals(1, sent.size)
        assertTrue(sent.single().endsWith("\r"))
        assertFalse(sent.single().contains("PROXMIE_READY_$nonce"))

        execution.acceptOutput("${sent.single()}\nPROXMIE_READY_unrelated\n")
        execution.acceptOutput("${"x".repeat(300)}PROXMIE_READY_$nonce\n")
        assertEquals(UpstreamTerminalPhase.checking, execution.phase)

        // Fragmented delivery of the exact line still becomes ready.
        for (unit in "\r\nPROXMIE_READY_$nonce\r\n") {
            execution.acceptOutput(unit.toString())
        }
        assertEquals(UpstreamTerminalPhase.ready, execution.phase)
    }

    @Test
    fun startIsSentOnceAndOnlyAfterReadiness() = runTest {
        val execution = execution()
        assertFalse(execution.start("bash -c 'echo hi'"))
        execution.ready()
        assertTrue(execution.start("bash -c 'echo hi'"))
        assertEquals(UpstreamTerminalPhase.submitted, execution.phase)
        assertFalse(execution.start("bash -c 'echo hi'"))
        assertEquals(2, sent.size)
    }

    @Test
    fun startAndExitAcknowledgmentsAreTransientAndStrictlyBounded() = runTest {
        val execution = execution()
        execution.ready()
        execution.start("bash -c 'echo hi'")
        execution.acceptOutput("${sent.last()}\n")
        assertEquals(UpstreamTerminalPhase.submitted, execution.phase)

        execution.acceptOutput("\nPROXMIE_STARTED_$nonce\n")
        assertEquals(UpstreamTerminalPhase.running, execution.phase)

        for (value in listOf("256", "-1", "0;id", "1 extra")) {
            execution.acceptOutput("PROXMIE_EXIT_$nonce:$value\n")
            assertNull(execution.exitCode)
            assertEquals(UpstreamTerminalPhase.running, execution.phase)
        }
        // CR alone is not a line: the exit code is only accepted after LF.
        execution.acceptOutput("PROXMIE_EXIT_$nonce:22\r")
        assertNull(execution.exitCode)
        assertEquals(UpstreamTerminalPhase.running, execution.phase)

        execution.acceptOutput("\n")
        assertEquals(UpstreamTerminalPhase.exited, execution.phase)
        assertEquals(22, execution.exitCode)

        execution.interrupt()
        execution.acceptOutput("PROXMIE_EXIT_$nonce:0\n")
        assertEquals(22, execution.exitCode)
        assertEquals(UpstreamTerminalPhase.exited, execution.phase)
    }

    @Test
    fun aMissingStartAcknowledgmentBecomesUnconfirmedWithoutReplay() = runTest {
        val execution = execution()
        execution.ready()
        execution.start("bash -c 'echo hi'")
        execution.markUnconfirmed()
        assertEquals(UpstreamTerminalPhase.unconfirmed, execution.phase)
        execution.acceptOutput("\nPROXMIE_STARTED_$nonce\n")
        assertEquals(UpstreamTerminalPhase.running, execution.phase)
        assertFalse(execution.start("bash -c 'echo hi'"))
        assertEquals(2, sent.size)
    }

    @Test
    fun aSynchronousSendFailureInterruptsWithoutHanging() = runTest {
        val execution = UpstreamTerminalExecution(
            submit = { throw IllegalStateException("fixture socket closed") },
            nonce = nonce,
        )
        assertFalse(execution.prepare())
        assertEquals(UpstreamTerminalPhase.interrupted, execution.phase)
        assertFalse(execution.start("bash -c 'echo hi'"))
    }
}
