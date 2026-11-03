package com.prady.proxmie.data.connections

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.AuthenticationMethod
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.SavedConnection
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val PIN = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

private fun fixtureConnection() = SavedConnection(
    id = "server-${"a".repeat(32)}",
    name = "Test server",
    primary = ServerAddress.parse("https://primary.example:8006"),
    kind = com.prady.proxmie.domain.companion.AddressKind.other,
    tokenId = "fixture@pve!companion",
    primaryFingerprint = PIN,
    localBackup = ServerAddress.parse("https://backup.example:8006"),
    backupFingerprint = PIN,
)

private fun fixtureToken() = ApiToken("fixture@pve!companion", "synthetic-not-a-real-token")

private fun fixturePasswordConnection() = fixtureConnection().copy(
    authenticationMethod = AuthenticationMethod.password,
    tokenId = "",
    username = "fixture@pve",
)

private class FakeSecureStorage : SecureStorage {
    val values = mutableMapOf<String, String>()
    var failWriteKeys = mutableSetOf<String>()
    var failDeleteKeys = mutableSetOf<String>()
    var failOnce = false
    var rejectAbsentDelete = false

    override suspend fun read(key: String): String? = values[key]

    override suspend fun write(key: String, value: String) {
        if (key in failWriteKeys && failOnce) {
            failOnce = false
            throw IllegalStateException("synthetic-error")
        }
        values[key] = value
    }

    override suspend fun delete(key: String) {
        if (rejectAbsentDelete && key !in values) throw IllegalStateException("synthetic-absent")
        if (key in failDeleteKeys && failOnce) {
            failOnce = false
            throw IllegalStateException("synthetic-error")
        }
        values.remove(key)
    }
}

class ConnectionStoreTest {
    private suspend fun roundTrip(): Pair<FakeSecureStorage, SecureConnectionStore> {
        val storage = FakeSecureStorage()
        val store = SecureConnectionStore(storage)
        store.save(fixtureConnection(), fixtureToken())
        return storage to store
    }

    @Test
    fun saveLoadRoundTripsMetadataAndCredentials() {
        kotlinx.coroutines.test.runTest {
            val (storage, store) = roundTrip()
            assertEquals(fixtureConnection(), store.load())
            assertEquals(
                fixtureToken().secretForStorage,
                store.credentialFor(fixtureConnection()).secretForStorage,
            )
            assertTrue(SecureConnectionStore.CATALOG_KEY in storage.values)
            assertTrue(SecureConnectionStore.tokenKey(fixtureConnection().id) in storage.values)
        }
    }

    @Test
    fun saveRejectsMismatchedCredentialWithoutWriting() {
        kotlinx.coroutines.test.runTest {
            val storage = FakeSecureStorage()
            val store = SecureConnectionStore(storage)
            assertFailsWith<ConnectionFailure> {
                store.save(fixtureConnection(), PasswordCredential("fixture@pve", "secret"))
            }.also { assertEquals(ConnectionProblem.storage, it.problem) }
            assertTrue(storage.values.isEmpty())
        }
    }

    @Test
    fun catalogWriteFailureRollsBackSecrets() {
        kotlinx.coroutines.test.runTest {
            val storage = FakeSecureStorage()
            val store = SecureConnectionStore(storage)
            storage.failWriteKeys.add(SecureConnectionStore.CATALOG_KEY)
            storage.failOnce = true
            assertFailsWith<ConnectionFailure> {
                store.save(fixtureConnection(), fixtureToken())
            }
            assertTrue(storage.values.isEmpty())
        }
    }

    @Test
    fun absentKeychainItemsAreNotDeletedDuringSave() {
        kotlinx.coroutines.test.runTest {
            val storage = FakeSecureStorage()
            storage.rejectAbsentDelete = true
            val store = SecureConnectionStore(storage)
            store.save(fixturePasswordConnection(), PasswordCredential("fixture@pve", "secret"))
            assertEquals(fixturePasswordConnection(), store.load())
        }
    }

    @Test
    fun legacyV1RecordsRestoreAsTokenOnly() {
        kotlinx.coroutines.test.runTest {
            val storage = FakeSecureStorage()
            val legacyProfile = fixtureConnection().toMap().toMutableMap().also {
                it.remove("authenticationMethod")
            }
            val raw = buildJsonObject {
                put("schemaVersion", 1)
                put("profile", legacyProfile.toJsonElement())
            }.toString()
            storage.values[SecureConnectionStore.CATALOG_KEY] = raw
            storage.values[SecureConnectionStore.tokenKey(fixtureConnection().id)] =
                fixtureToken().secretForStorage
            val store = SecureConnectionStore(storage)
            val saved = store.load()!!
            assertEquals(AuthenticationMethod.apiToken, saved.authenticationMethod)
            assertEquals(
                fixtureToken().secretForStorage,
                store.credentialFor(saved).secretForStorage,
            )
        }
    }

    @Test
    fun unsupportedSchemaAndGarbageAreStorageFailures() {
        kotlinx.coroutines.test.runTest {
            val storage = FakeSecureStorage()
            val store = SecureConnectionStore(storage)
            for (raw in listOf(
                """{"schemaVersion":3,"profile":{}}""",
                "not-json",
                """{"schemaVersion":2,"profile":{"id":"bogus"}}""",
            )) {
                storage.values[SecureConnectionStore.CATALOG_KEY] = raw
                assertFailsWith<ConnectionFailure> { store.load() }.also {
                    assertEquals(ConnectionProblem.storage, it.problem)
                }
            }
        }
    }

    @Test
    fun saveMetadataRejectsForeignProfiles() {
        kotlinx.coroutines.test.runTest {
            val (_, store) = roundTrip()
            assertFailsWith<ConnectionFailure> {
                store.saveMetadata(fixtureConnection().copy(id = "server-${"b".repeat(32)}"))
            }
        }
    }

    @Test
    fun missingCredentialIsAnAuthenticationFailure() {
        kotlinx.coroutines.test.runTest {
            val (storage, store) = roundTrip()
            storage.values.remove(SecureConnectionStore.tokenKey(fixtureConnection().id))
            assertFailsWith<ConnectionFailure> {
                store.credentialFor(fixtureConnection())
            }.also { assertEquals(ConnectionProblem.authentication, it.problem) }
        }
    }

    @Test
    fun removalDisablesAutoConnectFirstAndClearsEverything() {
        kotlinx.coroutines.test.runTest {
            val (storage, store) = roundTrip()
            storage.failDeleteKeys.add(SecureConnectionStore.CATALOG_KEY)
            storage.failOnce = true
            assertFailsWith<ConnectionFailure> { store.remove(fixtureConnection().id) }
            assertEquals(false, store.load()!!.autoConnect)
            storage.failDeleteKeys.clear()
            store.remove(fixtureConnection().id)
            assertNull(store.load())
            assertTrue(storage.values.isEmpty())
        }
    }
}
