package com.prady.proxmie.domain.scripts

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Port of Flutter's `UpstreamTmux`. Each attempt owns one server-side PTY.
 * Reattachment has no creation path and can never download or run the
 * installer again.
 */
object UpstreamTmux {
    const val Client = "tmux -L proxmie-installers -f /dev/null"

    private val ID = Regex("^upstream-[a-f0-9]{32}$")
    private val DIGEST = Regex("^[a-f0-9]{64}$")

    fun session(id: String): String {
        if (!ID.matches(id)) throw IllegalArgumentException("Invalid installer session")
        return "proxmie-${id.substring(9)}"
    }

    /**
     * Checks root + Python 3, installs tmux only when missing, then reports.
     * The installer is resumable only because it runs in a tmux pane, so a node
     * without tmux gets it here — before anything is downloaded — using
     * whichever package manager the node actually has.
     */
    fun prepare(ready: String, unavailable: String): String =
        "if test \"\$(id -u)\" = 0 && command -v python3 >/dev/null; then " +
            "if ! command -v tmux >/dev/null; then " +
            "printf '\\nInstalling tmux so this installer can resume…\\n'; " +
            "if command -v apt-get >/dev/null; then " +
            "timeout 180 apt-get update && " +
            "DEBIAN_FRONTEND=noninteractive timeout 180 apt-get install -y " +
            "--no-install-recommends tmux; " +
            "elif command -v dnf >/dev/null; then timeout 180 dnf install -y tmux; " +
            "elif command -v yum >/dev/null; then timeout 180 yum install -y tmux; " +
            "elif command -v apk >/dev/null; then timeout 180 apk add --no-cache tmux; " +
            "fi; " +
            "fi; " +
            "if command -v tmux >/dev/null; then $ready; else $unavailable; fi; " +
            "else $unavailable; fi"

    @OptIn(ExperimentalEncodingApi::class)
    fun launch(command: String, id: String, digest: String): String {
        val name = session(id)
        if (!DIGEST.matches(digest)) throw IllegalArgumentException("Invalid installer identity")
        val runner = "$Client set-option -w -t ${UpstreamResult.quote("$name:0")} " +
            "remain-on-exit on || exit 125; " +
            UpstreamResult.wrap(command, id, digest)
        // Short base64 lines avoid nested quote expansion and terminal line
        // limits. Decoding happens inside the new PTY, preserving its stdin.
        val encoded = Base64.Default.encode(runner.encodeToByteArray())
            .chunked(512)
            .joinToString("\n")
        val shell = "bash -c \"\$(printf %s ${UpstreamResult.quote(encoded)} | base64 -d)\""
        return "$Client new-session -d -s $name " +
            "-e PROXMIE_RESULT_DIGEST=${UpstreamResult.quote(digest)} " +
            UpstreamResult.quote(shell)
    }

    /**
     * Exact target matching and the full saved digest bind the PTY to the
     * durable attempt. Never uses `new-session -A` on a recovery path.
     */
    fun attach(id: String, digest: String, started: String, missing: String): String {
        val name = session(id)
        if (!DIGEST.matches(digest)) throw IllegalArgumentException("Invalid installer identity")
        return "if test \"\$($Client show-environment -t =$name PROXMIE_RESULT_DIGEST " +
            "2>/dev/null)\" = ${UpstreamResult.quote("PROXMIE_RESULT_DIGEST=$digest")}; then " +
            "$started; $Client attach-session -d -t =$name; else $missing; fi"
    }
}
