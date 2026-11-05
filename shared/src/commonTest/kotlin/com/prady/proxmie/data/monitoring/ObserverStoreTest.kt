package com.prady.proxmie.data.monitoring

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.domain.monitoring.ObserverConfig
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val OBSERVER_TOKEN = "status-token-0123456789"
private const val OBSERVER_URL = "http://192.168.1.7:8791"
private val SERVER_A = "server-${"a".repeat(32)}"
private val SERVER_B = "server-${"b".repeat(32)}"

private class MemorySecureStorage : SecureStorage {
    val values = mutableMapOf<String, String>()
    var discardWrites = false

    override suspend fun read(key: String): String? = values[key]

    override suspend fun write(key: String, value: String) {
        if (!discardWrites) values[key] = value
    }

    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

class ObserverStoreTest {

    @Test
    fun saveLoadRoundTripsTheAddressAndToken() = runTest {
        val storage = MemorySecureStorage()
        val store = ObserverStore(storage)
        val config = ObserverConfig.parse(OBSERVER_URL, OBSERVER_TOKEN)!!

        store.save(SERVER_A, config)

        assertEquals(config, store.load(SERVER_A))
        assertTrue(ObserverStore.key(SERVER_A) in storage.values)
    }

    @Test
    fun configsNeverCrossConnections() = runTest {
        val storage = MemorySecureStorage()
        val store = ObserverStore(storage)
        store.save(SERVER_A, ObserverConfig.parse(OBSERVER_URL, OBSERVER_TOKEN)!!)

        assertNull(store.load(SERVER_B))
        assertEquals(OBSERVER_URL, store.load(SERVER_A)?.url)
    }

    @Test
    fun corruptOrNewerDocumentsLoadAsNoneAndStayUntouched() = runTest {
        val storage = MemorySecureStorage()
        val store = ObserverStore(storage)
        for (raw in listOf(
            "not-json",
            """{"schemaVersion":2,"values":[]}""",
            """{"schemaVersion":1,"values":["not-json"]}""",
            """{"schemaVersion":1,"values":[{"url":"$OBSERVER_URL","token":"$OBSERVER_TOKEN"}]}""",
        )) {
            storage.values[ObserverStore.key(SERVER_A)] = raw
            assertNull(store.load(SERVER_A))
            assertEquals(raw, storage.values[ObserverStore.key(SERVER_A)])
        }
    }

    @Test
    fun clearRemovesOnlyTheNamedConnectionAndToleratesAbsence() = runTest {
        val storage = MemorySecureStorage()
        val store = ObserverStore(storage)
        val config = ObserverConfig.parse(OBSERVER_URL, OBSERVER_TOKEN)!!
        store.save(SERVER_A, config)
        store.save(SERVER_B, config)

        store.clear(SERVER_A)
        assertNull(store.load(SERVER_A))
        assertEquals(config, store.load(SERVER_B))
        store.clear(SERVER_A)
    }

    @Test
    fun aWriteThatDoesNotSurviveIsReportedRatherThanAssumedSaved() = runTest {
        val storage = MemorySecureStorage().apply { discardWrites = true }
        val store = ObserverStore(storage)

        assertFailsWith<IllegalStateException> {
            store.save(SERVER_A, ObserverConfig.parse(OBSERVER_URL, OBSERVER_TOKEN)!!)
        }
        assertNull(store.load(SERVER_A))
    }
}
