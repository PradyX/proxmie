package com.prady.proxmie.domain.scripts

import com.prady.proxmie.domain.connections.ConnectionFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpstreamResultTest {
    private val id = "upstream-${"a".repeat(32)}"
    private val digest = "b".repeat(64)
    private val command = "bash -c 'script=\$(curl -fsSL -- \"https://example.invalid/ct/nginx.sh\")'"

    @Test
    fun wrapClaimsTheReceiptBeforeRunningAndKeepsTheExactCommand() {
        val wrapped = UpstreamResult.wrap(command, id, digest)
        assertTrue(wrapped.startsWith("__proxmie_record() { python3 -I -c "))
        assertTrue(wrapped.contains("__proxmie_record start || exit 125"))
        assertTrue(wrapped.indexOf("__proxmie_record start") < wrapped.indexOf(command))
        assertTrue(wrapped.contains("os.O_EXCL"))
        assertTrue(wrapped.contains("os.O_NOFOLLOW"))
        assertTrue(wrapped.contains("trap 'exit 143' TERM"))
        assertTrue(wrapped.endsWith(command))
    }

    @Test
    fun readIsAReadOnlyLookupWithNoCreationOrInstallCommand() {
        val read = UpstreamResult.read(id, digest)
        assertTrue(read.startsWith("python3 -I -c "))
        assertFalse(read.contains("mkdir"))
        assertFalse(read.contains("curl"))
        assertFalse(read.contains("new-session"))
        assertTrue(read.contains("result.json"))
        assertTrue(read.contains("O_NOFOLLOW"))
    }

    @Test
    fun guestReadsRunInsideTheExactGuest() {
        assertTrue(
            UpstreamResult.read(id, digest, 101)
                .startsWith("pct exec 101 -- python3 -I -c "),
        )
    }

    @Test
    fun aStartedReceiptMeansStillRunningAndAnExitedReceiptCarriesItsCode() {
        assertNull(
            UpstreamResult.parse(
                """{"id":"$id","digest":"$digest","phase":"started","exitCode":null}""",
                id,
                digest,
            ),
        )
        assertEquals(
            7,
            UpstreamResult.parse(
                """{"id":"$id","digest":"$digest","phase":"exited","exitCode":7}""",
                id,
                digest,
            ),
        )
    }

    @Test
    fun changedIdentityAndMalformedCodesCannotBecomeResults() {
        val rows = listOf(
            """{"id":"$id","digest":"${"c".repeat(64)}","phase":"exited","exitCode":0}""",
            """{"id":"$id","digest":"$digest","phase":"exited","exitCode":true}""",
            """{"id":"$id","digest":"$digest","phase":"exited","exitCode":"7"}""",
            """{"id":"$id","digest":"$digest","phase":"exited","exitCode":256}""",
            """{"id":"$id","digest":"$digest","phase":"started","exitCode":0}""",
            """{"id":"$id","digest":"$digest","phase":"installed","exitCode":0}""",
        )
        rows.forEach { row ->
            assertFailsWith<ConnectionFailure> { UpstreamResult.parse(row, id, digest) }
        }
    }

    @Test
    fun theDigestCoversTheVersionedIdentity() {
        val identity = mapOf(
            "id" to id,
            "target" to "conn-1:pve1:node",
            "source" to "https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/nginx.sh",
            "fingerprint" to digest,
            "at" to "2026-11-03T12:00:00Z",
            "version" to 1,
        )
        val legacy = UpstreamResult.digest(identity)
        assertEquals(64, legacy.length)
        assertNotEquals(legacy, UpstreamResult.digest(identity + ("tmuxVersion" to 1)))
        assertEquals(legacy, UpstreamResult.digest(identity))
    }
}
