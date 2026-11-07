package com.prady.proxmie.data.services

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.services.validServiceIconSlug
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** The persistent/network side of the service icon library. */
interface ServiceIconSource {
    /** File slug → PNG bytes for every icon already on this device. */
    suspend fun scan(): Map<String, ByteArray>

    /** Downloads one icon from the pinned dashboard-icons revision. */
    suspend fun download(fileSlug: String, ref: String): ByteArray?
}

/**
 * Stores only the icons the user picks. The reference keeps one small PNG per
 * icon in the app's support directory; this port keeps the same personal
 * library in the shared preference database, avoiding a second file API on
 * every target. The observable rules are identical: only locally stored,
 * valid PNG bytes are ever reported, and a failed download leaves nothing
 * behind.
 */
class ServiceIconStore(
    private val preferences: PreferenceStore?,
    private val client: HttpClient? = null,
) : ServiceIconSource {
    private val http: HttpClient by lazy {
        client ?: HttpClient {
            followRedirects = true
            install(HttpTimeout) {
                connectTimeoutMillis = 8_000
                requestTimeoutMillis = 20_000
            }
        }
    }

    override suspend fun scan(): Map<String, ByteArray> {
        val store = preferences ?: return emptyMap()
        return try {
            val rawIndex = store.read(IndexKey) ?: return emptyMap()
            val entries = Json.parseToJsonElement(rawIndex) as? JsonArray ?: return emptyMap()
            buildMap {
                for (element in entries) {
                    val slug = (element as? JsonPrimitive)
                        ?.takeIf { it.isString }
                        ?.content
                        ?: continue
                    if (!ValidFileSlug.matches(slug) || containsKey(slug)) continue
                    val rawBytes = store.read(iconKey(slug)) ?: continue
                    val bytes = try {
                        Base64.Default.decode(rawBytes)
                    } catch (_: Exception) {
                        continue
                    }
                    if (bytes.isNotEmpty() && bytes.size <= MaxBytes && isPng(bytes)) {
                        put(slug, bytes)
                    }
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    override suspend fun download(fileSlug: String, ref: String): ByteArray? {
        val store = preferences ?: return null
        if (!ValidFileSlug.matches(fileSlug) || !ValidRef.matches(ref)) return null
        for (url in iconUrls(fileSlug, ref)) {
            val response = try {
                http.get(url)
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                continue
            }
            if (response.status != HttpStatusCode.OK) continue
            val bytes = try {
                response.bodyAsBytes()
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                null
            } ?: continue
            if (bytes.isEmpty() || bytes.size > MaxBytes || !isPng(bytes)) continue
            if (store(fileSlug, bytes)) return bytes
        }
        return null
    }

    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun store(fileSlug: String, bytes: ByteArray): Boolean {
        val preferences = preferences ?: return false
        return try {
            preferences.write(iconKey(fileSlug), Base64.Default.encode(bytes))
            val entries = try {
                (Json.parseToJsonElement(preferences.read(IndexKey).orEmpty()) as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                    ?.filter { ValidFileSlug.matches(it) }
                    ?.toMutableSet()
                    ?: mutableSetOf()
            } catch (_: Exception) {
                mutableSetOf()
            }
            entries += fileSlug
            preferences.write(
                IndexKey,
                JsonArray(entries.sorted().map(::JsonPrimitive)).toString(),
            )
            true
        } catch (_: Exception) {
            // A torn library entry is reported as absent; the next user pick
            // can download it again.
            false
        }
    }

    companion object {
        /** A dashboard icon is tens of kilobytes; anything larger is not one. */
        const val MaxBytes: Int = 2 * 1024 * 1024
        const val IndexKey: String = "proxmie.service.icons.v1.index"
        private const val Cdn = "https://cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons"
        private val ValidFileSlug = Regex("^[a-z0-9][a-z0-9._-]{0,79}$")
        private val ValidRef = Regex("^[a-f0-9]{40}$")
        private val PngMagic = byteArrayOf(
            0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a,
        )

        fun iconKey(fileSlug: String): String = "proxmie.service.icons.v1.$fileSlug"

        /** Pinned revision first, then the project's default branch. */
        fun iconUrls(fileSlug: String, ref: String): List<String> = listOf(
            "$Cdn@$ref/png/$fileSlug.png",
            "$Cdn/png/$fileSlug.png",
        )

        fun isPng(bytes: ByteArray): Boolean {
            if (bytes.size < PngMagic.size) return false
            return PngMagic.indices.all { bytes[it] == PngMagic[it] }
        }
    }
}
