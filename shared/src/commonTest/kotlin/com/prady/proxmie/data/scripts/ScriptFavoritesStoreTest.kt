package com.prady.proxmie.data.scripts

import com.prady.proxmie.data.preferences.PreferenceStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class FavoritesMemoryPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    var failWrites = false
    var failReads = false
    var corruptReadBack = false

    override suspend fun read(key: String): String? {
        if (failReads) throw IllegalStateException("read failed")
        return values[key]
    }

    override suspend fun write(key: String, value: String) {
        if (failWrites) throw IllegalStateException("write failed")
        values[key] = if (corruptReadBack) "$value " else value
    }

    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

class ScriptFavoritesStoreTest {

    @Test
    fun nothingSavedIsAnEmptyReadablePreference() = runTest {
        val snapshot = ScriptFavoritesStore(FavoritesMemoryPreferences()).load()
        assertTrue(snapshot.readable)
        assertTrue(snapshot.slugs.isEmpty())
        assertEquals(null, snapshot.problem)
    }

    @Test
    fun savesSchemaOneSortedAndReadsItBack() = runTest {
        val prefs = FavoritesMemoryPreferences()
        val store = ScriptFavoritesStore(prefs)
        store.save(setOf("zsh", "adguard"))
        assertEquals(
            """{"schemaVersion":1,"values":["adguard","zsh"]}""",
            prefs.values.getValue(ScriptFavoritesStore.Key),
        )
        assertEquals(setOf("adguard", "zsh"), store.load().slugs)
    }

    @Test
    fun duplicateValuesCollapseIntoOneFavorite() = runTest {
        val prefs = FavoritesMemoryPreferences()
        prefs.values[ScriptFavoritesStore.Key] =
            """{"schemaVersion":1,"values":["adguard","adguard"]}"""
        assertEquals(setOf("adguard"), ScriptFavoritesStore(prefs).load().slugs)
    }

    @Test
    fun corruptNewerAndOversizedRecordsArePreservedAndUnwritable() = runTest {
        val tooMany = (0..200).joinToString(",", "[", "]") { "\"s$it\"" }
        val badRecords = listOf(
            "x".repeat(ScriptFavoritesStore.MaxBytes + 1),
            """{"schemaVersion":2,"values":[]}""",
            """{"schemaVersion":1,"values":["Bad Slug"]}""",
            """{"schemaVersion":1,"values":[1]}""",
            """{"schemaVersion":1,"values":$tooMany}""",
            """not json""",
        )
        for (raw in badRecords) {
            val prefs = FavoritesMemoryPreferences()
            prefs.values[ScriptFavoritesStore.Key] = raw
            val snapshot = ScriptFavoritesStore(prefs).load()
            assertFalse(snapshot.readable, raw.take(60))
            assertEquals(
                "Saved script favorites could not be read. They were preserved.",
                snapshot.problem,
            )
            assertEquals(raw, prefs.values[ScriptFavoritesStore.Key])
        }
    }

    @Test
    fun aReadFailureIsReportedAsUnreadableRatherThanEmpty() = runTest {
        val prefs = FavoritesMemoryPreferences().apply { failReads = true }
        val snapshot = ScriptFavoritesStore(prefs).load()
        assertFalse(snapshot.readable)
        assertEquals(
            "Saved script favorites could not be read. They were preserved.",
            snapshot.problem,
        )
    }

    @Test
    fun savingMoreThanTheLimitIsRefusedBeforeWriting() = runTest {
        val prefs = FavoritesMemoryPreferences()
        assertFailsWith<IllegalArgumentException> {
            ScriptFavoritesStore(prefs).save((0..ScriptFavoritesStore.MaxSlugs).map { "s$it" }.toSet())
        }
        assertTrue(prefs.values.isEmpty())
    }

    @Test
    fun savingAnInvalidSlugIsRefusedBeforeWriting() = runTest {
        val prefs = FavoritesMemoryPreferences()
        assertFailsWith<IllegalArgumentException> {
            ScriptFavoritesStore(prefs).save(setOf("Bad Slug"))
        }
        assertTrue(prefs.values.isEmpty())
    }

    @Test
    fun aWriteFailureLeavesNoPublishedValue() = runTest {
        val prefs = FavoritesMemoryPreferences().apply { failWrites = true }
        assertFailsWith<IllegalStateException> {
            ScriptFavoritesStore(prefs).save(setOf("adguard"))
        }
        assertTrue(prefs.values.isEmpty())
    }

    @Test
    fun aReadBackMismatchFailsTheSave() = runTest {
        val prefs = FavoritesMemoryPreferences().apply { corruptReadBack = true }
        assertFailsWith<ScriptFavoritesWriteFailure> {
            ScriptFavoritesStore(prefs).save(setOf("adguard"))
        }
    }
}
