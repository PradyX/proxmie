package com.prady.proxmie.data.monitoring

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.prady.proxmie.cache.AppDatabase
import com.prady.proxmie.core.common.DispatcherProvider
import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.database.ApiCache
import com.prady.proxmie.core.database.CacheStore
import com.prady.proxmie.data.demo.DemoMode
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.monitoring.RrdMetric
import com.prady.proxmie.domain.monitoring.RrdTimeframe
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

private val READ_AT = Instant.parse("2026-11-19T10:00:00Z")
private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private val TOKEN = ApiToken("fixture@pve!companion", "synthetic-not-a-real-token")
private val CERT = CertificateDetails(
    fingerprint = "b".repeat(64),
    subject = "Synthetic lab endpoint",
    issuer = "Synthetic lab issuer",
    validFrom = Instant.parse("2020-01-01T00:00:00Z"),
    validUntil = Instant.parse("2100-01-01T00:00:00Z"),
)
private val OFFLINE = ConnectionFailure(ConnectionProblem.unreachable, "Synthetic offline")
private const val GB = 1_073_741_824L

private object TestDispatchers : DispatcherProvider {
    override val main = Dispatchers.Unconfined
    override val io = Dispatchers.Unconfined
    override val default = Dispatchers.Unconfined
    override val unconfined = Dispatchers.Unconfined
}

private fun payload(): JsonElement = buildJsonArray {
    add(
        buildJsonObject {
            put("time", 1_700_000_000)
            put("cpu", 0.4)
            put("memused", 4 * GB)
            put("memtotal", 8 * GB)
            put("netin", 1_024.0)
        },
    )
    add(
        buildJsonObject {
            put("time", 1_700_000_060)
            put("cpu", 0.6)
            put("memused", 5 * GB)
            put("memtotal", 8 * GB)
            put("netin", 2_048.0)
        },
    )
}

private fun cache(clock: () -> Long = { READ_AT.toEpochMilliseconds() }): ApiCache {
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    AppDatabase.Schema.create(driver)
    return ApiCache(CacheStore(AppDatabase(driver)), Json, TestDispatchers, clock)
}

class HistoryRepositoryTest {

    @Test
    fun aFreshRangeIsServedFromTheCache() = runTest {
        val transport = FakeProxmoxTransport().apply { rrdDataPayload = payload() }
        val repository = HistoryRepository(transport, RrdParser(), cache()) { READ_AT }

        val first = assertIs<Result.Success<HistorySnapshot>>(
            repository.node("conn-1", ADDRESS, TOKEN, CERT, "pve1", RrdTimeframe.hour, force = false),
        ).data
        assertFalse(first.stale)
        assertEquals(0.6, first.history.series(RrdMetric.cpu)?.latest)
        assertEquals(2, first.history.reportedPoints)
        assertEquals(1, transport.rrdDataCalls)

        val second = assertIs<Result.Success<HistorySnapshot>>(
            repository.node("conn-1", ADDRESS, TOKEN, CERT, "pve1", RrdTimeframe.hour, force = false),
        ).data
        assertFalse(second.stale)
        assertEquals(1, transport.rrdDataCalls, "the cached range is still younger than the TTL")
    }

    @Test
    fun aFailedRefreshFallsBackToTheLastRangeMarkedStale() = runTest {
        var now = 1_000_000L
        val transport = FakeProxmoxTransport().apply { rrdDataPayload = payload() }
        val repository = HistoryRepository(transport, RrdParser(), cache { now }) { READ_AT }
        repository.node("conn-1", ADDRESS, TOKEN, CERT, "pve1", RrdTimeframe.hour, force = false)

        now += HistoryRepository.CacheTtl.inWholeMilliseconds + 1
        transport.failRrdData = OFFLINE
        val stale = assertIs<Result.Success<HistorySnapshot>>(
            repository.node("conn-1", ADDRESS, TOKEN, CERT, "pve1", RrdTimeframe.hour, force = false),
        ).data

        assertTrue(stale.stale)
        assertEquals(0.6, stale.history.series(RrdMetric.cpu)?.latest)
        assertEquals(2, transport.rrdDataCalls)
    }

    @Test
    fun noCacheAndNoNetworkIsAnErrorNotAnEmptyChart() = runTest {
        val transport = FakeProxmoxTransport().apply { failRrdData = OFFLINE }
        val repository = HistoryRepository(transport, RrdParser(), cache()) { READ_AT }

        assertIs<Result.Error>(
            repository.node("conn-1", ADDRESS, TOKEN, CERT, "pve1", RrdTimeframe.hour, force = false),
        )
    }

    @Test
    fun anUnreadablePayloadIsReportedInsteadOfCharted() = runTest {
        val transport = FakeProxmoxTransport().apply { rrdDataPayload = JsonPrimitive("not a list") }
        val repository = HistoryRepository(transport, RrdParser(), cache()) { READ_AT }

        assertIs<Result.Error>(
            repository.node("conn-1", ADDRESS, TOKEN, CERT, "pve1", RrdTimeframe.hour, force = false),
        )
    }

    @Test
    fun theDemoProfileNeverContactsTheServer() = runTest {
        val transport = FakeProxmoxTransport()
        val repository = HistoryRepository(transport, RrdParser(), cache()) { READ_AT }

        val snapshot = assertIs<Result.Success<HistorySnapshot>>(
            repository.node(
                connectionId = DemoMode.CONNECTION_ID,
                address = DemoMode.primary,
                token = DemoMode.session(),
                certificate = DemoMode.certificate(READ_AT),
                node = "pve-demo",
                timeframe = RrdTimeframe.fifteenMinutes,
                force = false,
            ),
        ).data

        assertEquals(0, transport.rrdDataCalls)
        assertTrue(snapshot.history.hasData)
        assertTrue(
            snapshot.history.series(RrdMetric.cpu)?.points?.any { it.value == null } == true,
            "the demo range keeps one gap so the chart path is exercised",
        )
    }

    @Test
    fun aGuestRangeUsesItsOwnCacheEntryAndGuestPath() = runTest {
        val transport = FakeProxmoxTransport().apply { rrdDataPayload = payload() }
        val repository = HistoryRepository(transport, RrdParser(), cache()) { READ_AT }
        val target = GuestTarget("conn-1", "pve1", GuestKind.container, 200)

        repository.node("conn-1", ADDRESS, TOKEN, CERT, "pve1", RrdTimeframe.hour, force = false)
        repository.guest("conn-1", ADDRESS, TOKEN, CERT, target, RrdTimeframe.hour, force = false)

        assertEquals(2, transport.rrdDataCalls)
        assertEquals(Triple("pve1", 200L, "hour"), transport.rrdDataRequests.last())
    }

    @Test
    fun aForcedReadGoesPastAFreshCache() = runTest {
        val transport = FakeProxmoxTransport().apply { rrdDataPayload = payload() }
        val repository = HistoryRepository(transport, RrdParser(), cache()) { READ_AT }

        repository.node("conn-1", ADDRESS, TOKEN, CERT, "pve1", RrdTimeframe.hour, force = false)
        repository.node("conn-1", ADDRESS, TOKEN, CERT, "pve1", RrdTimeframe.hour, force = true)

        assertEquals(2, transport.rrdDataCalls, "a chart on screen must be able to ask the server again")
    }

    @Test
    fun aForcedReadStillFallsBackToTheCacheWhenItFails() = runTest {
        val transport = FakeProxmoxTransport().apply { rrdDataPayload = payload() }
        val repository = HistoryRepository(transport, RrdParser(), cache()) { READ_AT }
        repository.node("conn-1", ADDRESS, TOKEN, CERT, "pve1", RrdTimeframe.hour, force = false)

        transport.failRrdData = OFFLINE
        val stale = assertIs<Result.Success<HistorySnapshot>>(
            repository.node("conn-1", ADDRESS, TOKEN, CERT, "pve1", RrdTimeframe.hour, force = true),
        ).data

        assertTrue(stale.stale)
        assertEquals(0.6, stale.history.series(RrdMetric.cpu)?.latest)
    }

    @Test
    fun aFallbackRangeIsDatedFromWhenTheServerAnswered() = runTest {
        var now = 1_000_000L
        val transport = FakeProxmoxTransport().apply { rrdDataPayload = payload() }
        val repository = HistoryRepository(transport, RrdParser(), cache { now }) { READ_AT }
        repository.node("conn-1", ADDRESS, TOKEN, CERT, "pve1", RrdTimeframe.hour, force = false)
        val answeredAt = now

        now += 60_000
        transport.failRrdData = OFFLINE
        val stale = assertIs<Result.Success<HistorySnapshot>>(
            repository.node("conn-1", ADDRESS, TOKEN, CERT, "pve1", RrdTimeframe.hour, force = true),
        ).data

        assertEquals(
            answeredAt,
            stale.history.readAt.toEpochMilliseconds(),
            "a cached range must not be stamped with the time its refresh failed",
        )
    }

    @Test
    fun cacheKeysSeparateTargetsAndShareOneServerRange() {
        val nodeHour = HistoryRepository.cacheKey("c", "pve1", null, RrdTimeframe.hour)
        val nodeFive = HistoryRepository.cacheKey("c", "pve1", null, RrdTimeframe.fiveMinutes)
        val guestHour = HistoryRepository.cacheKey("c", "pve1", 200, RrdTimeframe.hour)

        assertEquals(
            nodeHour,
            nodeFive,
            "every window reads the same hour range, so one read serves all of them",
        )
        assertEquals(
            setOf(nodeHour, guestHour).size,
            2,
            "a guest range is never served for a node",
        )
    }
}
