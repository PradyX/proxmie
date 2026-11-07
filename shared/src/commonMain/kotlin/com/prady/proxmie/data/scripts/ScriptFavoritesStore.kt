package com.prady.proxmie.data.scripts

import com.prady.proxmie.data.preferences.PreferenceStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The readable state of the saved script favorites. [readable] is false when a
 * stored value is corrupt or from a newer schema: the raw value is preserved
 * and the owner must refuse writes rather than overwrite it with an empty set.
 */
data class ScriptFavoritesSnapshot(
    val slugs: Set<String> = emptySet(),
    val readable: Boolean = true,
    val problem: String? = null,
)

/** A save that could not be verified after writing; the caller keeps the old set. */
class ScriptFavoritesWriteFailure : Exception("The favorite could not be saved.")

/**
 * Port of Flutter's `ScriptFavoritesController` storage
 * (`proxmie.scripts.favorites.v1`): schema 1, at most 50,000 raw characters and
 * 200 valid catalog slugs, sorted on write, and read back byte-for-byte before
 * a save is treated as successful. Favorites are device preferences, not
 * connection data, so the key is intentionally global.
 */
class ScriptFavoritesStore(private val prefs: PreferenceStore) {
    private val mutex = Mutex()

    suspend fun load(): ScriptFavoritesSnapshot = mutex.withLock { read() }

    private suspend fun read(): ScriptFavoritesSnapshot {
        val raw = try {
            prefs.read(Key)
        } catch (_: Exception) {
            return Unreadable
        } ?: return ScriptFavoritesSnapshot()
        val slugs = try {
            decode(raw)
        } catch (_: Exception) {
            return Unreadable
        }
        return ScriptFavoritesSnapshot(slugs)
    }

    suspend fun save(slugs: Set<String>): Set<String> = mutex.withLock {
        require(slugs.size <= MaxSlugs) {
            "You can save up to $MaxSlugs script favorites."
        }
        require(slugs.all(CommunityScriptsParser::validSlug)) {
            "A script favorite has an invalid slug."
        }
        val raw = encode(slugs)
        prefs.write(Key, raw)
        if (prefs.read(Key) != raw) throw ScriptFavoritesWriteFailure()
        slugs
    }

    companion object {
        const val Key = "proxmie.scripts.favorites.v1"
        const val MaxSlugs = 200
        const val MaxBytes = 50_000

        val Unreadable = ScriptFavoritesSnapshot(
            readable = false,
            problem = "Saved script favorites could not be read. They were preserved.",
        )

        fun encode(slugs: Set<String>): String = buildJsonObject {
            put("schemaVersion", 1)
            put(
                "values",
                buildJsonArray { slugs.sorted().forEach { add(it) } },
            )
        }.toString()

        fun decode(raw: String): Set<String> {
            if (raw.length > MaxBytes) throw IllegalArgumentException("too large")
            val root = Json.parseToJsonElement(raw).jsonObject
            val version = (root["schemaVersion"] as? JsonPrimitive)
                ?.takeIf { !it.isString }
                ?.intOrNull
                ?: throw IllegalArgumentException("schema")
            if (version != 1) throw IllegalArgumentException("schema")
            val values = root["values"] as? JsonArray
                ?: throw IllegalArgumentException("values")
            if (values.size > MaxSlugs) throw IllegalArgumentException("count")
            return values.map { element ->
                val slug = (element as? JsonPrimitive)
                    ?.takeIf { it.isString }
                    ?.contentOrNull
                    ?: throw IllegalArgumentException("slug")
                if (!CommunityScriptsParser.validSlug(slug)) {
                    throw IllegalArgumentException("slug")
                }
                slug
            }.toSet()
        }
    }
}
