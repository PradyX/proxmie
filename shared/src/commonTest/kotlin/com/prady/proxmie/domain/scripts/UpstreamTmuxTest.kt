package com.prady.proxmie.domain.scripts

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalEncodingApi::class)
class UpstreamTmuxTest {
    private val id = "upstream-${"a".repeat(32)}"
    private val digest = "b".repeat(64)
    private val session = "proxmie-${"a".repeat(32)}"

    @Test
    fun preparationChecksRootPythonAndTmuxBeforeReadiness() {
        val prepare = UpstreamTmux.prepare("printf READY", "printf UNAVAILABLE")
        assertTrue(prepare.contains("id -u"))
        assertTrue(prepare.contains("command -v python3"))
        assertTrue(prepare.contains("command -v tmux"))
        assertTrue(prepare.contains("timeout 180 apt-get update"))
        assertTrue(prepare.contains("--no-install-recommends tmux"))
        // Debian is the Proxmox default, but a node without apt still gets tmux.
        assertTrue(prepare.contains("command -v dnf") && prepare.contains("dnf install -y tmux"))
        assertTrue(prepare.contains("command -v yum") && prepare.contains("yum install -y tmux"))
        assertTrue(prepare.contains("command -v apk") && prepare.contains("apk add --no-cache tmux"))
        assertTrue(prepare.indexOf("command -v tmux") < prepare.indexOf("printf READY"))
        assertTrue(prepare.contains("printf UNAVAILABLE"))
    }

    @Test
    fun launchCreatesOnePrivateSessionAndEmbedsTheReceiptRunner() {
        val launch = UpstreamTmux.launch("echo hi; exit 7", id, digest)
        assertTrue(
            launch.startsWith(
                "${UpstreamTmux.Client} new-session -d -s $session " +
                    "-e PROXMIE_RESULT_DIGEST='$digest' ",
            ),
        )
        assertTrue(launch.contains("base64 -d"))
        assertFalse(launch.contains("echo hi"))
        val encoded = Regex("[A-Za-z0-9+/=\\n]{200,}").find(launch)?.value
            ?: error("no encoded runner")
        val runner = Base64.Default.decode(encoded.replace("\n", "")).decodeToString()
        assertTrue(runner.contains("set-option -w -t '$session:0' remain-on-exit on"))
        assertTrue(runner.contains(UpstreamResult.wrap("echo hi; exit 7", id, digest)))
    }

    @Test
    fun attachmentBindsTheExactDigestAndNeverCreatesASession() {
        val attach = UpstreamTmux.attach(id, digest, "printf STARTED", "printf MISSING")
        assertTrue(attach.contains("show-environment -t =$session PROXMIE_RESULT_DIGEST"))
        assertTrue(attach.contains("PROXMIE_RESULT_DIGEST=$digest"))
        assertTrue(attach.contains("attach-session -d -t =$session"))
        assertTrue(attach.contains("printf STARTED"))
        assertTrue(attach.contains("printf MISSING"))
        assertFalse(attach.contains("new-session"))
        assertFalse(attach.contains("curl"))
    }

    @Test
    fun invalidIdentitiesAreRefusedBeforeAnyCommandIsBuilt() {
        assertFailsWith<IllegalArgumentException> { UpstreamTmux.session("upstream-xyz") }
        assertFailsWith<IllegalArgumentException> {
            UpstreamTmux.launch("echo hi", id, "not-a-digest")
        }
        assertFailsWith<IllegalArgumentException> {
            UpstreamTmux.attach(id, "not-a-digest", "printf STARTED", "printf MISSING")
        }
    }

    @Test
    fun theClientIsTheReferencePrivateServer() {
        assertEquals("tmux -L proxmie-installers -f /dev/null", UpstreamTmux.Client)
    }
}
