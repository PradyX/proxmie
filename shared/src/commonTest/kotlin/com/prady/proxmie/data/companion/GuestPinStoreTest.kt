package com.prady.proxmie.data.companion

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.companion.GuestPinKey
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val OTHER = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

private class PinPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

private fun pin(route: String, connectionId: String = CONNECTION) =
    GuestPinKey(connectionId, route).key

class GuestPinStoreTest {

    @Test
    fun pinsAreStoredInFluttersSchemaOneValuesDocument() = runTest {
        val memory = PinPreferences()
        val store = GuestPinStore(memory)
        store.save(CONNECTION, setOf(pin("vm-100"), pin("container-101")))

        val raw = assertNotNull(memory.values[GuestPinStore.key(CONNECTION)])
        assertEquals(
            """{"schemaVersion":1,"values":["$CONNECTION/vm-100","$CONNECTION/container-101"]}""",
            raw,
        )
        assertEquals(
            setOf(pin("vm-100"), pin("container-101")),
            store.load(CONNECTION),
        )
        assertTrue(store.load(OTHER).isEmpty())
    }

    @Test
    fun aCorruptOrNewerDocumentLoadsEmptyAndIsLeftUntouched() = runTest {
        val memory = PinPreferences()
        val store = GuestPinStore(memory)
        memory.values[GuestPinStore.key(CONNECTION)] = "{not json"
        assertTrue(store.load(CONNECTION).isEmpty())
        assertEquals("{not json", memory.values[GuestPinStore.key(CONNECTION)])

        memory.values[GuestPinStore.key(CONNECTION)] = """{"schemaVersion":2,"values":[]}"""
        assertTrue(store.load(CONNECTION).isEmpty())
        assertEquals(
            """{"schemaVersion":2,"values":[]}""",
            memory.values[GuestPinStore.key(CONNECTION)],
        )

        memory.values[GuestPinStore.key(CONNECTION)] = """{"schemaVersion":1,"values":"nope"}"""
        assertTrue(store.load(CONNECTION).isEmpty())
    }

    @Test
    fun foreignAndMalformedPinsAreNeverReadBack() = runTest {
        val memory = PinPreferences()
        val store = GuestPinStore(memory)
        memory.values[GuestPinStore.key(CONNECTION)] =
            """{"schemaVersion":1,"values":["${pin("vm-100")}","${pin("vm-200", OTHER)}","garbage"]}"""
        assertEquals(setOf(pin("vm-100")), store.load(CONNECTION))

        store.save(CONNECTION, setOf(pin("vm-100"), pin("vm-200", OTHER), "garbage"))
        assertEquals(setOf(pin("vm-100")), store.load(CONNECTION))
    }

    @Test
    fun aValueLongerThanFluttersCapIsIgnored() = runTest {
        val memory = PinPreferences()
        val store = GuestPinStore(memory)
        val longRoute = "r".repeat(GuestPinKey.MaxRouteLength)
        store.save(CONNECTION, setOf(pin("vm-100"), pin(longRoute)))
        assertEquals(setOf(pin("vm-100"), pin(longRoute)), store.load(CONNECTION))

        val oversized = pin("vm-100") + "x".repeat(512)
        memory.values[GuestPinStore.key(CONNECTION)] =
            """{"schemaVersion":1,"values":["$oversized"]}"""
        assertTrue(store.load(CONNECTION).isEmpty())
    }

    @Test
    fun aConnectionWithoutAKeyNeverTouchesTheStore() = runTest {
        val memory = PinPreferences()
        val store = GuestPinStore(memory)
        assertTrue(store.load("").isEmpty())
        store.save("", setOf(pin("vm-100")))
        assertTrue(memory.values.isEmpty())
    }

    @Test
    fun aNullStoreLoadsEmptyAndAcceptsWritesWithoutPretending() = runTest {
        val store = GuestPinStore(null)
        assertTrue(store.load(CONNECTION).isEmpty())
        store.save(CONNECTION, setOf(pin("vm-100")))
        assertTrue(store.load(CONNECTION).isEmpty())
    }
}
