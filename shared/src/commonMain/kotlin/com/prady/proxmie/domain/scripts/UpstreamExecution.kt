package com.prady.proxmie.domain.scripts

import kotlin.random.Random

/**
 * The life of one Community Scripts submission inside a node shell, matching
 * Flutter's `UpstreamTerminalPhase`. Acknowledgment markers are transient
 * protocol evidence; raw output stays in the terminal view.
 */
enum class UpstreamTerminalPhase {
    idle,
    checking,
    ready,
    submitted,
    unconfirmed,
    running,
    exited,
    interrupted,
}

val UpstreamTerminalPhase.active: Boolean
    get() = this == UpstreamTerminalPhase.checking ||
        this == UpstreamTerminalPhase.ready ||
        this == UpstreamTerminalPhase.submitted ||
        this == UpstreamTerminalPhase.unconfirmed ||
        this == UpstreamTerminalPhase.running

val UpstreamTerminalPhase.label: String
    get() = when (this) {
        UpstreamTerminalPhase.idle -> "Ready to install"
        UpstreamTerminalPhase.checking -> "Checking the node shell"
        UpstreamTerminalPhase.ready -> "Shell ready"
        UpstreamTerminalPhase.submitted -> "Starting the installer"
        UpstreamTerminalPhase.unconfirmed -> "Waiting for the installer to start"
        UpstreamTerminalPhase.running -> "Installer is running"
        UpstreamTerminalPhase.exited -> "Installer exited"
        UpstreamTerminalPhase.interrupted -> "Installer interrupted"
    }

/**
 * Pure port of Flutter's `UpstreamTerminalExecution`.
 *
 * The execution owns the nonce-bearing start/exit markers, accepts terminal
 * output line by line, and reports exactly one exit code. It never infers app
 * success: exit code 0 means the script exited 0, nothing more. A missing start
 * acknowledgment becomes [UpstreamTerminalPhase.unconfirmed], never a replay.
 */
class UpstreamTerminalExecution(
    private val submit: suspend (String) -> Boolean,
    private val onChange: (UpstreamTerminalPhase) -> Unit = {},
    nonce: String = newInstallNonce(),
) {
    private val nonce = nonce
    var phase: UpstreamTerminalPhase = UpstreamTerminalPhase.idle
        private set
    var exitCode: Int? = null
        private set

    private var line = ""
    private var overflow = false
    private var closed = false
    private var sent = false

    private val readyMarker get() = "PROXMIE_READY_$nonce"
    private val startMarker get() = "PROXMIE_STARTED_$nonce"
    private val exitMarker get() = "PROXMIE_EXIT_$nonce"

    private fun set(value: UpstreamTerminalPhase) {
        phase = value
        onChange(value)
    }

    /**
     * Sends the readiness probe. The runner still has to observe [readyMarker]
     * in the shell output before any installer command is sent.
     */
    suspend fun prepare(): Boolean {
        if (closed || phase != UpstreamTerminalPhase.idle) return false
        set(UpstreamTerminalPhase.checking)
        // Enter is CR, exactly like Flutter's hardware keyboard input. The
        // printf proves that a shell is accepting commands, beyond termproxy's
        // OK login. Prefix and nonce are separate arguments so a wrapped echo
        // cannot produce the complete acknowledgment line.
        val accepted = try {
            submit("printf '\\nPROXMIE_READY_%s\\n' '$nonce'\r")
        } catch (_: Throwable) {
            false
        }
        if (!accepted) interrupt()
        return accepted
    }

    /**
     * Wraps the staged command in the reference's explicit start/exit markers.
     * Every single quote is escaped for the outer `bash -c '...'`, because the
     * operator's login shell may be fish or zsh.
     */
    fun command(scriptCommand: String): String {
        val body = "printf '\\nPROXMIE_STARTED_%s\\n' '$nonce'; $scriptCommand; " +
            "__proxmie_status=\$?; " +
            "printf '\\nPROXMIE_EXIT_%s:%s\\n' '$nonce' \"\$__proxmie_status\""
        return "bash -c '${body.replace("'", "'\\''")}'\r"
    }

    /** Sends the installer once, only after the readiness marker arrived. */
    suspend fun start(scriptCommand: String): Boolean {
        if (closed || sent || phase != UpstreamTerminalPhase.ready) return false
        sent = true
        set(UpstreamTerminalPhase.submitted)
        val accepted = try {
            submit(command(scriptCommand))
        } catch (_: Throwable) {
            false
        }
        if (!accepted) interrupt()
        return accepted
    }

    /**
     * The runner calls this when no start acknowledgment arrived in time. It is
     * a status, not a failure: the installer may still be running, and no input
     * is ever replayed.
     */
    fun markUnconfirmed() {
        if (!closed && phase == UpstreamTerminalPhase.submitted) {
            set(UpstreamTerminalPhase.unconfirmed)
        }
    }

    /**
     * A small bounded line scanner recognizes exact nonce-bearing frames. An
     * echoed command, split output, unrelated markers or long lines cannot
     * establish readiness or a result.
     */
    fun acceptOutput(text: String) {
        if (closed) return
        for (unit in text) {
            when {
                unit == '\n' -> {
                    if (!overflow) acceptLine(line)
                    line = ""
                    overflow = false
                }
                unit != '\r' && !overflow -> {
                    if (line.length >= 256) {
                        line = ""
                        overflow = true
                    } else {
                        line += unit
                    }
                }
            }
        }
    }

    private fun acceptLine(value: String) {
        when {
            phase == UpstreamTerminalPhase.checking && value == readyMarker ->
                set(UpstreamTerminalPhase.ready)

            sent && value == startMarker -> {
                if (phase == UpstreamTerminalPhase.submitted ||
                    phase == UpstreamTerminalPhase.unconfirmed
                ) {
                    set(UpstreamTerminalPhase.running)
                }
            }

            sent && value.startsWith("$exitMarker:") -> {
                val code = value.substring(exitMarker.length + 1)
                if (!Regex("^[0-9]{1,3}$").matches(code)) return
                val parsed = code.toInt()
                if (parsed > 255 || phase == UpstreamTerminalPhase.exited) return
                exitCode = parsed
                set(UpstreamTerminalPhase.exited)
            }
        }
    }

    fun interrupt() {
        if (closed) return
        closed = true
        line = ""
        if (phase != UpstreamTerminalPhase.exited) {
            set(UpstreamTerminalPhase.interrupted)
        }
    }
}

/** 16 random bytes as hex, the reference's marker nonce length. */
fun newInstallNonce(): String = buildString {
    repeat(16) { append(Random.nextInt(256).toString(16).padStart(2, '0')) }
}

/** The reference's shell single-quote escaping, used for the launch wrapper. */
fun shellQuote(value: String): String = "'${value.replace("'", "'\\''")}'"
