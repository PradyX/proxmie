package com.prady.proxmie.data.scripts

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.core.crypto.sha256Hex
import com.prady.proxmie.data.preferences.PreferenceStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * Disposable public artwork for the Community Scripts catalog. The reference
 * keeps one small file per icon; this KMP port keeps the same rules in the
 * shared preference store so Android, desktop and iOS use one implementation.
 */
interface CatalogIconCache {
    suspend fun read(uri: String): ByteArray?
    suspend fun write(uri: String, bytes: ByteArray)

    companion object {
        const val MaxBytes = 256 * 1024
        const val MaxFiles = 128
        val Lifetime: Duration = 7.days

        /** The reference keys files by SHA-256 of the exact icon URL. */
        fun key(uri: String): String = sha256Hex(uri.encodeToByteArray())
    }
}

/**
 * Writes are best-effort and never make browsing fail. A corrupt index or a
 * stale/missing value is reported as absent, so the repository can fetch and
 * replace it. The seven-day lifetime matches Flutter's `FileCatalogIconCache`.
 */
@OptIn(ExperimentalEncodingApi::class)
class PreferenceCatalogIconCache(
    private val preferences: PreferenceStore,
    private val now: () -> Instant = ::nowInstant,
) : CatalogIconCache {
    override suspend fun read(uri: String): ByteArray? {
        val key = CatalogIconCache.key(uri)
        val writtenAt = readIndex(preferences.read(IndexKey))[key] ?: return null
        if (now() - writtenAt >= CatalogIconCache.Lifetime) return null
        val raw = preferences.read(iconKey(key)) ?: return null
        val bytes = try {
            Base64.Default.decode(raw)
        } catch (_: Exception) {
            return null
        }
        if (bytes.isEmpty() || bytes.size > CatalogIconCache.MaxBytes) return null
        return bytes
    }

    override suspend fun write(uri: String, bytes: ByteArray) {
        if (bytes.isEmpty() || bytes.size > CatalogIconCache.MaxBytes) return
        val key = CatalogIconCache.key(uri)
        val writtenAt = now()
        preferences.write(iconKey(key), Base64.Default.encode(bytes))

        val entries = readIndex(preferences.read(IndexKey)).toMutableMap()
        entries[key] = writtenAt
        val keep = entries.entries
            .sortedByDescending { it.value }
            .take(CatalogIconCache.MaxFiles)
        val kept = keep.mapTo(mutableSetOf()) { it.key }
        for (old in entries.keys) {
            if (old !in kept) preferences.remove(iconKey(old))
        }
        preferences.write(
            IndexKey,
            buildJsonObject {
                put("schemaVersion", 1)
                put(
                    "entries",
                    buildJsonArray {
                        keep.forEach { entry ->
                            add(
                                buildJsonObject {
                                    put("key", entry.key)
                                    put("writtenAt", entry.value.toEpochMilliseconds())
                                },
                            )
                        }
                    },
                )
            }.toString(),
        )
    }

    private fun readIndex(raw: String?): Map<String, Instant> {
        if (raw.isNullOrBlank()) return emptyMap()
        val root = try {
            Json.parseToJsonElement(raw).jsonObject
        } catch (_: Exception) {
            return emptyMap()
        }
        val version = (root["schemaVersion"] as? JsonPrimitive)
            ?.takeIf { !it.isString }
            ?.intOrNull
            ?: return emptyMap()
        if (version != 1) return emptyMap()
        val rows = root["entries"] as? JsonArray ?: return emptyMap()
        return buildMap {
            for (element in rows) {
                val row = element as? JsonObject ?: continue
                val key = (row["key"] as? JsonPrimitive)
                    ?.takeIf { it.isString }
                    ?.content
                    ?: continue
                if (!KeyShape.matches(key)) continue
                val writtenAt = (row["writtenAt"] as? JsonPrimitive)
                    ?.takeIf { !it.isString }
                    ?.longOrNull
                    ?: continue
                put(key, Instant.fromEpochMilliseconds(writtenAt))
            }
        }
    }

    companion object {
        const val IndexKey = "proxmie.scripts.icons.v1.index"
        private val KeyShape = Regex("^[a-f0-9]{64}$")

        fun iconKey(key: String): String = "proxmie.scripts.icons.v1.$key"
    }
}