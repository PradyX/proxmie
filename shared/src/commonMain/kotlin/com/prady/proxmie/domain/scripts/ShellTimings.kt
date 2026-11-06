package com.prady.proxmie.domain.scripts

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Timeouts for one node-shell attempt, matching the Flutter console flow. */
object ShellTimings {
    val Handshake: Duration = 15.seconds
    val Acknowledgment: Duration = 15.seconds
    val KeepAlive: Duration = 30.seconds

    /** Installing tmux may need two bounded apt-get runs on a slow node. */
    val TmuxPrepare: Duration = 7.minutes

    /** A read-only receipt lookup is quick; a hung shell is not waited on. */
    val SavedResult: Duration = 60.seconds
}
