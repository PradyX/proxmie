package com.prady.proxmie.data.inventory

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.prady.proxmie.cache.AppDatabase
import com.prady.proxmie.core.common.DispatcherProvider
import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.database.ApiCache
import com.prady.proxmie.core.database.CacheStore
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.connections.SecondFactor
import com.prady.proxmie.domain.connections.SecondFactorChallenge
import com.prady.proxmie.domain.connections.TicketAuthentication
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

private class FakeTransport(var payload: JsonElement) : ProxmoxTransport {
    var calls = 0
    var fail = false

    override suspend fun inspect(address: ServerAddress, expectedFingerprint: String?) = CERT
    override suspend fun login(
        address: ServerAddress,
        credential: PasswordCredential,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()
    override suspend fun completeSecondFactor(
        address: ServerAddress,
        challenge: SecondFactorChallenge,
        factor: SecondFactor,
        code: String,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()
    override suspend fun renew(
        address: ServerAddress,
        session: TicketAuthentication,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()
    override suspend fun read(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Map<String, Any?> = throw UnsupportedOperationException()
    override suspend fun resources(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any? = throw UnsupportedOperationException()

    override suspend fun resourcesJson(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): JsonElement {
        calls++
        if (fail) throw IllegalStateException("synthetic offline")
        return payload
    }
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
        val transport = FakeTransport(fixturePayload())
        val repository = InventoryRepository(transport, ResourceParser(), freshCache())
        val first = assertIs<Result.Success<InventorySnapshot>>(load(repository)).data
        assertFalse(first.stale)
        assertEquals(1, transport.calls)
        assertEquals("pve1", first.inventory.nodes.single().name)

        val second = assertIs<Result.Success<InventorySnapshot>>(load(repository)).data
        assertFalse(second.stale)
        // Still one call: the cached copy is younger than the TTL.
        assertEquals(1, transport.calls)
    }

    @Test
    fun failedRefreshFallsBackToLastKnownAndMarksItStale() = runTest {
        val transport = FakeTransport(fixturePayload())
        val repository = InventoryRepository(transport, ResourceParser(), freshCache())
        load(repository)
        transport.fail = true
        // Zero TTL forces a refresh attempt on the second load.
        val offline = assertIs<Result.Success<InventorySnapshot>>(load(repository, Duration.ZERO)).data
        assertTrue(offline.stale)
        assertEquals(2, transport.calls)
        assertEquals("pve1", offline.inventory.nodes.single().name)
    }

    @Test
    fun noCacheAndNoNetworkIsAnErrorNotAnEmptyCluster() = runTest {
        val transport = FakeTransport(fixturePayload()).apply { fail = true }
        val repository = InventoryRepository(transport, ResourceParser(), freshCache())
        assertIs<Result.Error>(load(repository, Duration.ZERO))
    }

    @Test
    fun emptyPayloadIsAnErrorRatherThanZeroGuests() = runTest {
        val transport = FakeTransport(JsonNull)
        val repository = InventoryRepository(transport, ResourceParser(), freshCache())
        assertIs<Result.Error>(load(repository))
    }

    @Test
    fun invalidationForcesTheNextLoadToReachTheServer() = runTest {
        val transport = FakeTransport(fixturePayload())
        val repository = InventoryRepository(transport, ResourceParser(), freshCache())
        load(repository)
        repository.invalidate("conn-1")
        load(repository)
        assertEquals(2, transport.calls)
    }
}