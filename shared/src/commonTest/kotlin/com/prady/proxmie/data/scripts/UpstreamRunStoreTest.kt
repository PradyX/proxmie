package com.prady.proxmie.data.scripts

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.scripts.UpstreamResult
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class MemoryPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) { values[key] = value }
    override suspend fun remove(key: String) { values.remove(key) }
}

class UpstreamRunStoreTest {
    private val source =
        "https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/ct/nginx.sh"
    private val fingerprint = "f".repeat(64)
    private val at = "2026-11-03T12:00:00Z"

    private suspend fun UpstreamRunStore.reserveNginx(
        connectionId: String = "conn-1",
        node: String = "pve1",
    ): UpstreamRun = reserve(connectionId, node, "nginx", source, fingerprint, at)

    @Test
    fun aReservationPersistsOnlyIdentityAndBlocksAnotherAttemptOnTheNode() = runTest {
        val prefs = MemoryPreferences()
        val store = UpstreamRunStore(prefs)
        val run = store.reserveNginx()
        assertTrue(run.id.matches(Regex("^upstream-[a-f0-9]{32}$")))
        assertEquals(1, run.tmuxVersion)
        assertEquals(1, run.resultVersion)
        assertEquals("proxmie-${run.id.substring(9)}", run.sessionName)
        val raw = prefs.values[UpstreamRunStore.Key]!!
        assertFalse(raw.contains("password"))
        assertFalse(raw.contains("curl"))
        assertEquals(run, store.load().single())

        assertFailsWith<ConnectionFailure> { store.reserveNginx() }
        assertEquals(1, store.load().size)
    }

    @Test
    fun evidenceIsMonotonicAndReviewKeepsTheExitCode() = runTest {
        val store = UpstreamRunStore(MemoryPreferences())
        val run = store.reserveNginx()
        store.observe(run.id, UpstreamRunEvidence.submissionAttempted)
        store.observe(run.id, UpstreamRunEvidence.started)
        store.observe(run.id, UpstreamRunEvidence.exited, 22)
        store.observe(run.id, UpstreamRunEvidence.started)
        store.observe(run.id, UpstreamRunEvidence.exited, 0)
        val saved = store.load().single()
        assertEquals(UpstreamRunEvidence.exited, saved.evidence)
        assertEquals(22, saved.exitCode)
        assertFalse(saved.reviewed)

        assertFailsWith<ConnectionFailure> { store.reserveNginx() }
        store.acknowledge(run.id)
        val reviewed = store.load().single()
        assertTrue(reviewed.reviewed)
        assertEquals(22, reviewed.exitCode)
        assertNotEquals(run.id, store.reserveNginx().id)
    }

    @Test
    fun malformedEvidenceNeverBecomesASavedResult() = runTest {
        val store = UpstreamRunStore(MemoryPreferences())
        val run = store.reserveNginx()
        assertFailsWith<ConnectionFailure> {
            store.observe(run.id, UpstreamRunEvidence.exited)
        }
        assertFailsWith<ConnectionFailure> {
            store.observe(run.id, UpstreamRunEvidence.exited, 256)
        }
        assertFailsWith<ConnectionFailure> {
            store.observe(run.id, UpstreamRunEvidence.started, 0)
        }
        assertEquals(UpstreamRunEvidence.reserved, store.load().single().evidence)
    }

    @Test
    fun schemaOneRowsStayUnknownAndDoNotRewriteOnLoad() = runTest {
        val prefs = MemoryPreferences()
        val store = UpstreamRunStore(prefs)
        val run = store.reserveNginx()
        val legacy = buildJsonObject {
            put("schemaVersion", 1)
            put(
                "records",
                kotlinx.serialization.json.buildJsonArray {
                    add(
                        buildJsonObject {
                            put("id", run.id)
                            put("connectionId", run.connectionId)
                            put("node", run.node)
                            put("slug", run.slug)
                            put("source", run.source)
                            put("fingerprint", run.fingerprint)
                            put("at", run.at)
                            put("reviewed", false)
                        },
                    )
                },
            )
        }.toString()
        prefs.values[UpstreamRunStore.Key] = legacy
        val restored = UpstreamRunStore(prefs).load().single()
        assertEquals(UpstreamRunEvidence.reserved, restored.evidence)
        assertNull(restored.exitCode)
        assertEquals(0, restored.tmuxVersion)
        assertNull(restored.sessionName)
        assertEquals(legacy, prefs.values[UpstreamRunStore.Key])

        store.acknowledge(run.id)
        val rewritten = prefs.values[UpstreamRunStore.Key]!!
        assertTrue(rewritten.contains("schemaVersion"))
        assertTrue(rewritten.contains("4"))
    }

    @Test
    fun corruptOrFutureJournalsAreRejectedWithoutReplacingTheBytes() = runTest {
        val samples = listOf(
            "not-json",
            """{"schemaVersion":5,"records":[]}""",
            """{"schemaVersion":4,"records":[{"id":"upstream-${"a".repeat(32)}","connectionId":"c","node":"p","slug":"nginx","source":"$source","fingerprint":"$fingerprint","at":"$at","reviewed":false,"evidence":"exited","exitCode":256,"resultVersion":1,"tmuxVersion":1}]}""",
            """{"schemaVersion":4,"records":[{"id":"upstream-${"a".repeat(32)}","connectionId":"c","node":"p","slug":"nginx","source":"$source","fingerprint":"$fingerprint","at":"$at","reviewed":false,"evidence":"started","exitCode":0,"resultVersion":1,"tmuxVersion":1}]}""",
            """{"schemaVersion":4,"records":[{"id":"upstream-${"a".repeat(32)}","connectionId":"c","node":"p","slug":"nginx","source":"$source","fingerprint":"$fingerprint","at":"$at","reviewed":false,"evidence":"reserved","exitCode":null,"resultVersion":1,"tmuxVersion":2}]}""",
        )
        samples.forEach { raw ->
            val prefs = MemoryPreferences().apply {
                values[UpstreamRunStore.Key] = raw
            }
            assertFailsWith<ConnectionFailure> { UpstreamRunStore(prefs).load() }
            assertEquals(raw, prefs.values[UpstreamRunStore.Key])
        }
    }

    @Test
    fun retentionPrunesOnlyTheOldestReviewedAttempt() = runTest {
        val prefs = MemoryPreferences()
        val records = (0 until 50).map { index ->
            UpstreamRun(
                id = "upstream-${index.toString(16).padStart(32, '0')}",
                connectionId = "conn-1",
                node = "old$index",
                slug = "nginx",
                source = source,
                fingerprint = fingerprint,
                at = "2026-11-03T12:00:${(index % 60).toString().padStart(2, '0')}Z",
                reviewed = index != 0,
            )
        }
        prefs.values[UpstreamRunStore.Key] = UpstreamRunStore.encode(records)
        val store = UpstreamRunStore(prefs)
        store.reserveNginx()
        val saved = store.load()
        assertEquals(50, saved.size)
        assertTrue(saved.any { it.node == "old0" })
        assertTrue(saved.none { it.node == "old1" })
        assertEquals("pve1", saved.last().node)
    }

    @Test
    fun unresolvedAttemptsAreNeverPrunedToMakeRoom() = runTest {
        val prefs = MemoryPreferences()
        val records = (0 until 50).map { index ->
            UpstreamRun(
                id = "upstream-${index.toString(16).padStart(32, '0')}",
                connectionId = "conn-1",
                node = "old$index",
                slug = "nginx",
                source = source,
                fingerprint = fingerprint,
                at = "2026-11-03T12:00:00Z",
            )
        }
        prefs.values[UpstreamRunStore.Key] = UpstreamRunStore.encode(records)
        assertFailsWith<ConnectionFailure> {
            UpstreamRunStore(prefs).reserveNginx()
        }
        assertEquals(50, UpstreamRunStore(prefs).load().size)
    }

    @Test
    fun forgettingAConnectionDropsOnlyItsRecords() = runTest {
        val store = UpstreamRunStore(MemoryPreferences())
        val kept = store.reserveNginx(connectionId = "conn-2", node = "pve2")
        val dropped = store.reserveNginx(connectionId = "conn-1", node = "pve1")
        store.forgetConnection("conn-1")
        val saved = store.load().single()
        assertEquals(kept.id, saved.id)
        assertTrue(saved.id != dropped.id)
    }

    @Test
    fun legacyIdentityHasADifferentReceiptDigest() = runTest {
        val store = UpstreamRunStore(MemoryPreferences())
        val run = store.reserveNginx()
        val legacy = run.copy(tmuxVersion = 0)
        assertNotEquals(run.resultDigest, legacy.resultDigest)
        assertEquals(UpstreamResult.digest(legacyIdentity(run)), legacy.resultDigest)
    }

    private fun legacyIdentity(run: UpstreamRun): Map<String, Any?> = mapOf(
        "id" to run.id,
        "target" to "${run.connectionId}:${run.node}:node",
        "source" to run.source,
        "fingerprint" to run.fingerprint,
        "at" to run.at,
        "version" to run.resultVersion,
    )
}
