package com.prady.proxmie.data.changes

import com.prady.proxmie.domain.changes.GuestSnapshots
import com.prady.proxmie.domain.connections.ConnectionFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The snapshot read must never invent a snapshot that cannot be rolled back to. */
class GuestSnapshotsParserTest {

    private fun snapshot(
        name: String,
        description: String? = null,
        snaptime: Any? = 1_767_225_600,
        snapstate: Any? = null,
        vmstate: Any? = null,
    ): Map<String, Any?> = buildMap {
        put("name", name)
        if (description != null) put("description", description)
        if (snaptime != null) put("snaptime", snaptime)
        if (snapstate != null) put("snapstate", snapstate)
        if (vmstate != null) put("vmstate", vmstate)
    }

    private fun payload(
        rows: List<Map<String, Any?>>,
        hasFeature: Any? = 1,
    ): Map<String, Any?> = mapOf(
        "snapshots" to rows,
        "feature" to mapOf("hasFeature" to hasFeature),
    )

    @Test
    fun currentIsTheLiveStateAndNotASnapshot() {
        val parsed = GuestSnapshots.parse(
            payload(listOf(snapshot("current"), snapshot("before-upgrade"))),
        )
        assertEquals(listOf("before-upgrade"), parsed.entries.map { it.name })
    }

    @Test
    fun entriesAreNewestNameFirstAndKeepTheirFacts() {
        val parsed = GuestSnapshots.parse(
            payload(
                listOf(
                    snapshot("alpha", description = "first", vmstate = 1),
                    snapshot("zulu", snaptime = 1_700_000_000),
                ),
            ),
        )
        assertEquals(listOf("zulu", "alpha"), parsed.entries.map { it.name })
        val alpha = parsed.entries.last()
        assertEquals("first", alpha.description)
        assertTrue(alpha.includesMemory)
        assertTrue(alpha.ready)
        assertEquals(Instant.fromEpochSeconds(1_767_225_600), alpha.createdAt)
        assertNull(parsed.entries.first().description.ifEmpty { null })
    }

    @Test
    fun aServerWithoutSnapshotsCannotCreateThem() {
        val parsed = GuestSnapshots.parse(
            payload(listOf(snapshot("alpha")), hasFeature = 0),
        )
        assertEquals(false, parsed.canCreate)
    }

    @Test
    fun anUnusableNameFailsTheWholeRead() {
        // `current` is skipped before validation (it is the live state), so it is
        // not an invalid-name case; the reserved `vzdump` name is.
        listOf("1starts-with-a-digit", "has space", "vzdump").forEach { bad ->
            assertFailsWith<ConnectionFailure>(bad) {
                GuestSnapshots.parse(payload(listOf(snapshot(bad))))
            }
        }
    }

    @Test
    fun duplicateNamesFailRatherThanPickingOne() {
        assertFailsWith<ConnectionFailure> {
            GuestSnapshots.parse(payload(listOf(snapshot("alpha"), snapshot("alpha"))))
        }
    }

    @Test
    fun aDescriptionWithControlCharactersIsRefused() {
        assertFailsWith<ConnectionFailure> {
            GuestSnapshots.parse(payload(listOf(snapshot("alpha", description = "bad\u0000text"))))
        }
    }

    @Test
    fun aMissingFeatureAnswerIsNotGuessed() {
        assertFailsWith<ConnectionFailure> {
            GuestSnapshots.parse(mapOf("snapshots" to emptyList<Any>()))
        }
    }
}
