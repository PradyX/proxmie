package com.prady.proxmie.data.scripts

import com.prady.proxmie.core.common.nowInstant
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Public artwork loading, kept separate from every Proxmox client and credential. */
interface CatalogIconRepository {
    suspend fun load(uri: String): ByteArray?
    fun close()
}

/**
 * Port of Flutter's `PublicCatalogIconRepository`.
 *
 * Only URLs accepted by `CommunityScriptsParser.iconUrl` ever reach the
 * network. The cache is checked first; a fetched image is bounded, validated
 * as PNG/WebP with at most 1024×1024 dimensions, then stored. Cache failures
 * never hide a fetched image, and a failure suppresses retries for five
 * minutes. At most four downloads run at once; duplicate cards share one
 * pending read. No credentials, cookies or redirects are sent.
 */
class KtorCatalogIconRepository(
    private val cache: CatalogIconCache,
    client: HttpClient? = null,
    private val now: () -> Instant = ::nowInstant,
) : CatalogIconRepository {
    private val http: HttpClient = client ?: HttpClient {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 8_000
            socketTimeoutMillis = 10_000
            requestTimeoutMillis = 15_000
        }
    }
    private val lock = Mutex()
    private val slots = Semaphore(4)
    private val memory = LinkedHashMap<String, ByteArray>()
    private val pending = mutableMapOf<String, CompletableDeferred<ByteArray?>>()
    private val failed = mutableMapOf<String, Instant>()
    private var closed = false

    override suspend fun load(uri: String): ByteArray? {
        if (closed || CommunityScriptsParser.iconUrl(uri) != uri) return null

        val cached = lock.withLock {
            if (!memory.containsKey(uri)) {
                null
            } else {
                val value = memory.remove(uri)!!
                memory[uri] = value
                value
            }
        }
        if (cached != null) return cached

        val blocked = lock.withLock {
            val until = failed[uri] ?: return@withLock false
            if (until > now()) {
                true
            } else {
                failed.remove(uri)
                false
            }
        }
        if (blocked) return null

        val (deferred, owner) = lock.withLock {
            val existing = pending[uri]
            if (existing != null) {
                existing to false
            } else {
                CompletableDeferred<ByteArray?>().also { pending[uri] = it } to true
            }
        }
        if (!owner) return deferred.await()

        return try {
            val bytes = loadNow(uri)
            deferred.complete(bytes)
            bytes
        } catch (cancelled: CancellationException) {
            deferred.complete(null)
            throw cancelled
        } catch (_: Exception) {
            deferred.complete(null)
            null
        } finally {
            lock.withLock { pending.remove(uri) }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        pending.values.forEach { it.complete(null) }
        http.close()
    }

    private suspend fun loadNow(uri: String): ByteArray? = slots.withPermit {
        if (closed) return@withPermit null
        var bytes = try {
            cache.read(uri)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (bytes == null || !validRaster(bytes)) {
            bytes = try {
                withTimeoutOrNull(15_000) { fetch(uri) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (bytes != null && !closed) {
                try {
                    cache.write(uri, bytes)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The fetched artwork remains available for this session.
                }
            }
        }
        lock.withLock {
            if (closed) {
                null
            } else if (bytes == null) {
                if (failed.size >= 128) {
                    failed.keys.firstOrNull()?.let(failed::remove)
                }
                failed[uri] = now() + 5.minutes
                null
            } else {
                memory.remove(uri)
                memory[uri] = bytes
                while (memory.size > 64) memory.remove(memory.keys.first())
                failed.remove(uri)
                bytes
            }
        }
    }

    private suspend fun fetch(uri: String): ByteArray? {
        val response = http.get(uri) {
            header(HttpHeaders.Accept, "image/png, image/webp")
        }
        if (response.status != HttpStatusCode.OK) return null
        val type = response.headers[HttpHeaders.ContentType]
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
        if (type != "image/png" && type != "image/webp") return null
        val length = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (length != null && length > CatalogIconCache.MaxBytes) return null
        // Read one byte past the limit so oversized bodies are detected without
        // buffering an unbounded stream; `readByteArray(n)` would instead demand
        // exactly n bytes and fail on every smaller image.
        val buffer = ByteArray(CatalogIconCache.MaxBytes + 1)
        val channel = response.bodyAsChannel()
        var total = 0
        while (total < buffer.size) {
            val read = channel.readAvailable(buffer, total, buffer.size - total)
            if (read == -1) break
            total += read
        }
        if (total > CatalogIconCache.MaxBytes) return null
        return buffer.copyOf(total).takeIf(::validRaster)
    }

    companion object {
        /**
         * Bounds both compressed data and decoded dimensions before Compose
         * decodes the artwork. Mirrors Flutter's PNG/WebP checks, including
         * rejecting animated WebP.
         */
        internal fun validRaster(bytes: ByteArray): Boolean {
            if (bytes.size < 30 || bytes.size > CatalogIconCache.MaxBytes) return false
            fun u32(at: Int): Long = ((bytes[at].toLong() and 0xFF) shl 24) or
                ((bytes[at + 1].toLong() and 0xFF) shl 16) or
                ((bytes[at + 2].toLong() and 0xFF) shl 8) or
                (bytes[at + 3].toLong() and 0xFF)
            fun u32le(at: Int): Long = (bytes[at].toLong() and 0xFF) or
                ((bytes[at + 1].toLong() and 0xFF) shl 8) or
                ((bytes[at + 2].toLong() and 0xFF) shl 16) or
                ((bytes[at + 3].toLong() and 0xFF) shl 24)
            fun u16le(at: Int): Int = (bytes[at].toInt() and 0xFF) or
                ((bytes[at + 1].toInt() and 0xFF) shl 8)
            fun u24le(at: Int): Int = (bytes[at].toInt() and 0xFF) or
                ((bytes[at + 1].toInt() and 0xFF) shl 8) or
                ((bytes[at + 2].toInt() and 0xFF) shl 16)
            fun dimensions(w: Long, h: Long): Boolean = w in 1..1024 && h in 1..1024

            if (u32(0) == 0x89504E47L && u32(4) == 0x0D0A1A0AL && u32(12) == 0x49484452L) {
                return dimensions(u32(16), u32(20))
            }
            if (u32(0) != 0x52494646L ||
                u32(8) != 0x57454250L ||
                (u32le(4) + 8L != bytes.size.toLong())
            ) {
                return false
            }
            var offset = 12
            while (offset + 8 <= bytes.size) {
                val length = u32le(offset + 4)
                val start = offset + 8
                if (length > Int.MAX_VALUE || start + length > bytes.size) return false
                val chunk = u32(offset)
                if (chunk == 0x56503858L) { // VP8X extended header; reject animation.
                    if (length < 10 || (bytes[start].toInt() and 2) != 0) return false
                    return dimensions(
                        u24le(start + 4) + 1L,
                        u24le(start + 7) + 1L,
                    )
                }
                if (chunk == 0x5650384CL) { // VP8L lossless header.
                    if (length < 5 || bytes[start] != 0x2F.toByte()) return false
                    val bits = (bytes[start + 1].toLong() and 0xFF) or
                        ((bytes[start + 2].toLong() and 0xFF) shl 8) or
                        ((bytes[start + 3].toLong() and 0xFF) shl 16) or
                        ((bytes[start + 4].toLong() and 0xFF) shl 24)
                    return dimensions((bits and 0x3FFF) + 1, ((bits shr 14) and 0x3FFF) + 1)
                }
                if (chunk == 0x56503820L) { // VP8 lossy key-frame header.
                    if (length < 10 ||
                        bytes[start + 3] != 0x9D.toByte() ||
                        bytes[start + 4] != 1.toByte() ||
                        bytes[start + 5] != 0x2A.toByte()
                    ) {
                        return false
                    }
                    return dimensions(
                        (u16le(start + 6) and 0x3FFF).toLong(),
                        (u16le(start + 8) and 0x3FFF).toLong(),
                    )
                }
                offset = start + length.toInt() + (length.toInt() and 1)
            }
            return false
        }
    }
}