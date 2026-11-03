package com.prady.proxmie.data.inventory

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.prady.proxmie.cache.AppDatabase
import com.prady.proxmie.core.common.DispatcherProvider
import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.database.ApiCache
import com.prady.proxmie.core.database.CacheStore
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.testing.FakeProxmoxTransport
import com.prady.proxmie.domain.connections.CertificateDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val SYNTHETIC_OFFLINE = ConnectionFailure(
    ConnectionProblem.unreachable,
    "Synthetic offline",
)

private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private val CERT = CertificateDetails(
    fingerprint = "b".repeat(64),
    subject = "Synthetic lab endpoint",
    issuer = "Synthetic lab issuer",
    validFrom = Instant.parse("2020-01-01T00:00:00Z"),
    validUntil = Instant.parse("2100-01-01T00:00:00Z"),
)
private val TOKEN = ApiToken("fixture@pve!companion", "synthetic-not-a-real-token")

private fun fixturePayload(): JsonElement = buildJsonArray {
    add(
        buildJsonObject {
            put("id", "node/pve1")
            put("type", "node")
            put("node", "pve1")
            put("status", "online")
            put("maxcpu", 4)
        },
    )
}

private object TestDispatchers : DispatcherProvider {
    override val main = Dispatchers.Unconfined
    override val io = Dispatchers.Unconfined
    override val default = Dispatchers.Unconfined
    override val unconfined = Dispatchers.Unconfined
}

private fun freshCache(): ApiCache {
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    AppDatabase.Schema.create(driver)
    return ApiCache(CacheStore(AppDatabase(driver)), Json, TestDispatchers)
}

private suspend fun load(repository: InventoryRepository, ttl: Duration = 1.minutes) =
    repository.load("conn-1", ADDRESS, TOKEN, CERT, ttl)

class InventoryRepositoryTest {
    @Test
    fun freshCacheAnswersWithoutTouchingTheServer() = runTest {
        val transport = FakeProxmoxTransport(fixturePayload())
        val repository = InventoryRepository(transport, ResourceParser(), freshCache())
        val first = assertIs<Result.Success<InventorySnapshot>>(load(repository)).data
        assertFalse(first.stale)
        assertEquals(1, transport.resourcesCalls)
        assertEquals("pve1", first.inventory.nodes.single().name)

        val second = assertIs<Result.Success<InventorySnapshot>>(load(repository)).data
        assertFalse(second.stale)
        // Still one call: the cached copy is younger than the TTL.
        assertEquals(1, transport.resourcesCalls)
    }

    @Test
    fun failedRefreshFallsBackToLastKnownAndMarksItStale() = runTest {
        val transport = FakeProxmoxTransport(fixturePayload())
        val repository = InventoryRepository(transport, ResourceParser(), freshCache())
        load(repository)
        transport.failEverything = SYNTHETIC_OFFLINE
        // Zero TTL forces a refresh attempt on the second load.
        val offline = assertIs<Result.Success<InventorySnapshot>>(load(repository, Duration.ZERO)).data
        assertTrue(offline.stale)
        assertEquals(2, transport.resourcesCalls)
        assertEquals("pve1", offline.inventory.nodes.single().name)
    }

    @Test
    fun noCacheAndNoNetworkIsAnErrorNotAnEmptyCluster() = runTest {
        val transport = FakeProxmoxTransport(fixturePayload()).apply { failEverything = SYNTHETIC_OFFLINE }
        val repository = InventoryRepository(transport, ResourceParser(), freshCache())
        assertIs<Result.Error>(load(repository, Duration.ZERO))
    }

    @Test
    fun emptyPayloadIsAnErrorRatherThanZeroGuests() = runTest {
        val transport = FakeProxmoxTransport(JsonNull)
        val repository = InventoryRepository(transport, ResourceParser(), freshCache())
        assertIs<Result.Error>(load(repository))
    }

    @Test
    fun invalidationForcesTheNextLoadToReachTheServer() = runTest {
        val transport = FakeProxmoxTransport(fixturePayload())
        val repository = InventoryRepository(transport, ResourceParser(), freshCache())
        load(repository)
        repository.invalidate("conn-1")
        load(repository)
        assertEquals(2, transport.resourcesCalls)
    }
}