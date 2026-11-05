package com.prady.proxmie.data.inventory

import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.common.UiText
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.testing.FAKE_CERT
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

private const val READ_AT = 1_700_000_000_000L
private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private val TOKEN = ApiToken("fixture@pve!companion", "synthetic-not-a-real-token")

private fun snapshot(stale: Boolean = false) = InventorySnapshot(
    inventory = LiveInventory(
        connectionId = "server-" + "a".repeat(32),
        sourceUrl = ADDRESS.url,
        checkedAt = kotlin.time.Instant.fromEpochMilliseconds(READ_AT),
        nodes = emptyList(),
        guests = emptyList(),
    ),
    stale = stale,
    cachedAtMillis = READ_AT,
)

private class RecordingSource : InventorySource {
    var result: Result<InventorySnapshot> = Result.Success(snapshot())
    var calls = 0
    var lastTtl: Duration? = null

    override suspend fun load(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        ttl: Duration,
    ): Result<InventorySnapshot> {
        calls++
        lastTtl = ttl
        return result
    }
}

private class BlockingSource : InventorySource {
    var calls = 0
    val started = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()

    override suspend fun load(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        ttl: Duration,
    ): Result<InventorySnapshot> {
        calls++
        started.complete(Unit)
        release.await()
        return Result.Success(snapshot())
    }
}

class InventoryReadCoordinatorTest {
    private suspend fun read(
        reads: InventoryReadCoordinator,
        ttl: Duration = 1.minutes,
    ) = reads.load("server-a", ADDRESS, TOKEN, FAKE_CERT, ttl)

    @Test
    fun aPollPublishesLastReadToTheSharedShellState() = runTest {
        val source = RecordingSource()
        val reads = InventoryReadCoordinator(source) { READ_AT + 1_000 }

        assertIs<Result.Success<InventorySnapshot>>(read(reads))

        assertEquals(
            kotlin.time.Instant.fromEpochMilliseconds(READ_AT),
            reads.state.value.lastReadAt,
        )
        assertFalse(reads.state.value.stale)
        assertNull(reads.state.value.failure)
        // Every coalesced repository read is forced; the coordinator owns the
        // in-memory freshness window instead of letting cache hits hide a poll.
        assertEquals(Duration.ZERO, source.lastTtl)
    }

    @Test
    fun aStaleFallbackPublishesStaleToTheSharedShellState() = runTest {
        val source = RecordingSource().apply {
            result = Result.Success(snapshot(stale = true))
        }
        val reads = InventoryReadCoordinator(source) { READ_AT + 1_000 }

        assertIs<Result.Success<InventorySnapshot>>(read(reads))

        assertEquals(
            kotlin.time.Instant.fromEpochMilliseconds(READ_AT),
            reads.state.value.lastReadAt,
        )
        assertTrue(reads.state.value.stale)
        assertNull(reads.state.value.failure)
    }

    @Test
    fun aFailedPollPublishesFailureToTheSharedShellState() = runTest {
        val source = RecordingSource().apply {
            result = Result.Error(UiText.Dynamic("Synthetic inventory failure"))
        }
        val reads = InventoryReadCoordinator(source)

        assertIs<Result.Error>(read(reads))

        assertNull(reads.state.value.lastReadAt)
        assertFalse(reads.state.value.stale)
        assertEquals("Synthetic inventory failure", reads.state.value.failure)
    }

    @Test
    fun aFreshResultAnswersTheScreenFollowUpWithoutAnotherRead() = runTest {
        val source = RecordingSource()
        val reads = InventoryReadCoordinator(source) { READ_AT + 500 }

        read(reads)
        read(reads)

        assertEquals(1, source.calls)
    }

    @Test
    fun overlappingPollAndShellRefreshShareOneActualRead() = runTest {
        val source = BlockingSource()
        val reads = InventoryReadCoordinator(source)

        val poll = async { read(reads) }
        source.started.await()
        val shellRefresh = async(start = CoroutineStart.UNDISPATCHED) {
            read(reads, ttl = Duration.ZERO)
        }

        assertEquals(1, source.calls)
        source.release.complete(Unit)
        assertIs<Result.Success<InventorySnapshot>>(poll.await())
        assertIs<Result.Success<InventorySnapshot>>(shellRefresh.await())
        assertEquals(1, source.calls)
        assertNotNull(reads.state.value.lastReadAt)
    }
}
