package com.prady.proxmie.data.scripts

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.scripts.UpstreamTerminalPhase
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private class FakeShell : InstallShell {
    val frames = Channel<ByteArray>(Channel.UNLIMITED)
    val sent = mutableListOf<String>()
    var closed = false

    override suspend fun receive(): ByteArray = frames.receive()

    override suspend fun sendText(text: String) {
        sent += text
    }

    override suspend fun keepAlive() {
        sent += "<keepalive>"
    }

    override suspend fun close() {
        closed = true
        frames.close()
    }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class InstallRunnerTest {
    private val runner = CommunityScriptInstallRunner()
    private val command = "bash -c 'script=\$(curl -fsSL -- \"https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/nginx.sh\") || exit \$?; bash -c \"\$script\"'"

    private fun nonceOf(probe: String): String =
        Regex("[a-f0-9]{32}").find(probe)?.value ?: error("no nonce in $probe")

    @Test
    fun aSuccessfulScriptStreamsOrderedOutputAndExitsZero() = runTest {
        val shell = FakeShell()
        val phases = mutableListOf<UpstreamTerminalPhase>()
        val output = StringBuilder()
        val job = backgroundScope.async {
            runner.run(
                open = { shell },
                command = command,
                onPhase = { phases += it },
                onOutput = { output.append(it) },
            )
        }
        runCurrent()
        assertEquals(1, shell.sent.size)
        assertTrue(shell.sent.single().contains("PROXMIE_READY_"))
        val nonce = nonceOf(shell.sent.single())

        shell.frames.send("\r\nPROXMIE_READY_$nonce\r\n".encodeToByteArray())
        runCurrent()
        assertTrue(shell.sent.last().contains("PROXMIE_STARTED_%s"))
        assertTrue(shell.sent.last().contains("curl -fsSL"))
        assertTrue(shell.sent.last().endsWith("\r"))

        shell.frames.send("\r\nPROXMIE_STARTED_$nonce\r\n".encodeToByteArray())
        shell.frames.send("first line\r\nsecond line\r\n".encodeToByteArray())
        shell.frames.send("\r\nPROXMIE_EXIT_$nonce:0\r\n".encodeToByteArray())
        runCurrent()

        val outcome = job.await()
        assertTrue(outcome.succeeded)
        assertEquals(0, outcome.exitCode)
        assertEquals(UpstreamTerminalPhase.exited, outcome.phase)
        assertEquals(
            "Script finished — check the result.",
            outcome.message,
        )
        val transcript = output.toString()
        assertTrue(transcript.contains("first line"))
        assertTrue(transcript.indexOf("first line") < transcript.indexOf("second line"))
        assertTrue(phases.contains(UpstreamTerminalPhase.running))
        assertTrue(shell.closed)
    }

    @Test
    fun aNonZeroScriptExitIsAFailedOutcome() = runTest {
        val shell = FakeShell()
        val job = backgroundScope.async {
            runner.run({ shell }, command, {}, {})
        }
        runCurrent()
        val nonce = nonceOf(shell.sent.single())
        shell.frames.send("PROXMIE_READY_$nonce\n".encodeToByteArray())
        runCurrent()
        shell.frames.send("PROXMIE_STARTED_$nonce\n".encodeToByteArray())
        shell.frames.send("installer failed\n".encodeToByteArray())
        shell.frames.send("PROXMIE_EXIT_$nonce:22\n".encodeToByteArray())
        runCurrent()

        val outcome = job.await()
        assertFalse(outcome.succeeded)
        assertEquals(22, outcome.exitCode)
        assertEquals("Installer reported an error (exit code 22).", outcome.message)
    }

    @Test
    fun aMissingStartAcknowledgmentBecomesUnconfirmedWithoutReplay() = runTest {
        val shell = FakeShell()
        var latest: UpstreamTerminalPhase = UpstreamTerminalPhase.idle
        val job = backgroundScope.async {
            runner.run({ shell }, command, { latest = it }, {})
        }
        runCurrent()
        val nonce = nonceOf(shell.sent.single())
        shell.frames.send("PROXMIE_READY_$nonce\n".encodeToByteArray())
        runCurrent()
        assertEquals(2, shell.sent.size)

        advanceTimeBy(16.seconds)
        runCurrent()
        assertEquals(UpstreamTerminalPhase.unconfirmed, latest)
        assertEquals(1, shell.sent.count { it.contains("PROXMIE_STARTED_%s") })

        shell.frames.send("PROXMIE_STARTED_$nonce\n".encodeToByteArray())
        shell.frames.send("PROXMIE_EXIT_$nonce:0\n".encodeToByteArray())
        runCurrent()
        assertTrue(job.await().succeeded)
        assertEquals(1, shell.sent.count { it.contains("PROXMIE_STARTED_%s") })
    }

    @Test
    fun anUnresponsiveShellSendsNoInstallerCommand() = runTest {
        val shell = FakeShell()
        var latest: UpstreamTerminalPhase = UpstreamTerminalPhase.idle
        val job = backgroundScope.async {
            runner.run({ shell }, command, { latest = it }, {})
        }
        runCurrent()
        advanceTimeBy(16.seconds)
        runCurrent()

        val outcome = job.await()
        assertFalse(outcome.succeeded)
        assertEquals(UpstreamTerminalPhase.interrupted, latest)
        assertTrue(outcome.message.contains("No installer command was sent"))
        assertEquals(1, shell.sent.size)
        assertFalse(shell.sent.any { it.contains("curl") })
    }

    @Test
    fun aDroppedShellFailsAndStaysFailed() = runTest {
        val shell = FakeShell()
        var latest: UpstreamTerminalPhase = UpstreamTerminalPhase.idle
        val job = backgroundScope.async {
            runner.run({ shell }, command, { latest = it }, {})
        }
        runCurrent()
        val nonce = nonceOf(shell.sent.single())
        shell.frames.send("PROXMIE_READY_$nonce\n".encodeToByteArray())
        runCurrent()
        shell.frames.send("PROXMIE_STARTED_$nonce\n".encodeToByteArray())
        runCurrent()
        shell.frames.close()
        runCurrent()

        val outcome = job.await()
        assertFalse(outcome.succeeded)
        assertEquals(UpstreamTerminalPhase.interrupted, latest)
        assertEquals(
            "Installer connection lost. Any submitted installation may still be running; " +
                "nothing was resent.",
            outcome.message,
        )
        assertEquals(2, shell.sent.size)
    }

    @Test
    fun aTicketFailureHappensBeforeAnyCommandIsSent() = runTest {
        val outcome = runner.run(
            open = {
                throw ConnectionFailure(
                    ConnectionProblem.authentication,
                    "The server refused this node shell.",
                )
            },
            command = command,
            onPhase = {},
            onOutput = {},
        )
        assertFalse(outcome.succeeded)
        assertEquals(null, outcome.exitCode)
        assertEquals("The server refused this node shell.", outcome.message)
        assertEquals(UpstreamTerminalPhase.interrupted, outcome.phase)
    }

    @Test
    fun aDurableLaunchReservesOnlyAfterReadinessAndRunsInsideTmux() = runTest {
        val shell = FakeShell()
        val runId = "upstream-${"a".repeat(32)}"
        val digest = "b".repeat(64)
        var reserves = 0
        val job = backgroundScope.async {
            runner.runPersistent(
                open = { shell },
                command = command,
                reserve = {
                    reserves++
                    PersistentRun(runId, digest)
                },
                onPhase = {},
                onOutput = {},
            )
        }
        runCurrent()
        assertEquals(1, shell.sent.size)
        assertTrue(shell.sent.single().contains("apt-get"))
        assertEquals(0, reserves)
        val nonce = nonceOf(shell.sent.single())

        shell.frames.send("PROXMIE_READY_$nonce\n".encodeToByteArray())
        runCurrent()
        assertEquals(1, reserves)
        val start = shell.sent.last()
        assertTrue(start.contains("new-session -d -s proxmie-${"a".repeat(32)}"))
        assertTrue(start.contains("attach-session"))
        assertFalse(start.contains("curl -fsSL"))

        shell.frames.send("PROXMIE_STARTED_${runId.substring(9)}\n".encodeToByteArray())
        shell.frames.send("PROXMIE_EXIT_${runId.substring(9)}:0\n".encodeToByteArray())
        runCurrent()
        val outcome = job.await()
        assertTrue(outcome.succeeded)
        assertEquals(1, reserves)
    }

    @Test
    fun reattachmentUsesOnlyTheSavedSessionWithoutReserving() = runTest {
        val shell = FakeShell()
        val runId = "upstream-${"a".repeat(32)}"
        val digest = "b".repeat(64)
        val job = backgroundScope.async {
            runner.reattach({ shell }, runId, digest, {}, {})
        }
        runCurrent()
        val probe = shell.sent.single()
        // A reconnect still needs tmux on the node, so it gets the same
        // install-when-missing check before the saved session is touched.
        assertTrue(probe.contains("command -v tmux"))
        assertTrue(probe.contains("apt-get"))
        val nonce = nonceOf(probe)
        shell.frames.send("PROXMIE_READY_$nonce\n".encodeToByteArray())
        runCurrent()
        val attach = shell.sent.last()
        assertTrue(attach.contains("attach-session -d -t =proxmie-${"a".repeat(32)}"))
        assertFalse(attach.contains("new-session"))
        assertFalse(attach.contains("curl"))

        shell.frames.send("PROXMIE_STARTED_${runId.substring(9)}\n".encodeToByteArray())
        shell.frames.send("PROXMIE_EXIT_${runId.substring(9)}:7\n".encodeToByteArray())
        runCurrent()
        val outcome = job.await()
        assertEquals(7, outcome.exitCode)
        assertFalse(outcome.succeeded)
    }

    @Test
    fun aMissingSavedSessionFailsWithoutCreatingOne() = runTest {
        val shell = FakeShell()
        val runId = "upstream-${"a".repeat(32)}"
        val digest = "b".repeat(64)
        val job = backgroundScope.async {
            runner.reattach({ shell }, runId, digest, {}, {})
        }
        runCurrent()
        val nonce = nonceOf(shell.sent.single())
        shell.frames.send("PROXMIE_READY_$nonce\n".encodeToByteArray())
        runCurrent()
        shell.frames.send("PROXMIE_MISSING_${runId.substring(9)}\n".encodeToByteArray())
        runCurrent()
        val outcome = job.await()
        assertEquals(UpstreamTerminalPhase.interrupted, outcome.phase)
        assertTrue(outcome.message.contains("nothing was rerun"))
        assertFalse(shell.sent.any { it.contains("new-session") })
    }

    @Test
    fun aSavedResultLookupReadsTheReceiptWithoutOpeningTheInstaller() = runTest {
        val shell = FakeShell()
        val runId = "upstream-${"a".repeat(32)}"
        val digest = "b".repeat(64)
        val job = backgroundScope.async {
            runner.checkSavedResult({ shell }, runId, digest)
        }
        runCurrent()
        val nonce = nonceOf(shell.sent.single())
        shell.frames.send("PROXMIE_READY_$nonce\n".encodeToByteArray())
        runCurrent()
        val lookup = shell.sent.last()
        assertTrue(lookup.contains("result.json"))
        assertTrue(lookup.contains("O_NOFOLLOW"))
        assertFalse(lookup.contains("new-session"))
        assertFalse(lookup.contains("curl"))

        shell.frames.send(
            "{\"id\":\"$runId\",\"digest\":\"$digest\",\"phase\":\"exited\",\"exitCode\":7}\n"
                .encodeToByteArray(),
        )
        shell.frames.send("PROXMIE_EXIT_$nonce:0\n".encodeToByteArray())
        runCurrent()
        val saved = job.await()
        assertTrue(saved.found)
        assertEquals(7, saved.exitCode)
    }

    @Test
    fun aMismatchedSavedReceiptDoesNotBecomeAnOutcome() = runTest {
        val shell = FakeShell()
        val runId = "upstream-${"a".repeat(32)}"
        val digest = "b".repeat(64)
        val job = backgroundScope.async {
            runner.checkSavedResult({ shell }, runId, digest)
        }
        runCurrent()
        val nonce = nonceOf(shell.sent.single())
        shell.frames.send("PROXMIE_READY_$nonce\n".encodeToByteArray())
        runCurrent()
        shell.frames.send(
            "{\"id\":\"$runId\",\"digest\":\"${"c".repeat(64)}\",\"phase\":\"exited\",\"exitCode\":0}\n"
                .encodeToByteArray(),
        )
        shell.frames.send("PROXMIE_EXIT_$nonce:0\n".encodeToByteArray())
        runCurrent()
        val saved = job.await()
        assertFalse(saved.found)
        assertEquals(null, saved.exitCode)
    }
}
