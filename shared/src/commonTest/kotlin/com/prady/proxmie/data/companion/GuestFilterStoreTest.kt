package com.prady.proxmie.data.companion

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.inventory.GuestStateFilter
import com.prady.proxmie.domain.inventory.SavedGuestFilter
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val OTHER = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

private class FilterPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

private fun saved(
    name: String,
    kind: GuestKind? = null,
    state: GuestStateFilter = GuestStateFilter.all,
): SavedGuestFilter = assertNotNull(SavedGuestFilter.parse(name, kind, state))

private fun document(vararg values: String): String = buildString {
    append("""{"schemaVersion":1,"values":[""")
    values.forEachIndexed { index, value ->
        if (index > 0) append(',')
        append(JsonPrimitive(value).toString())
    }
    append("]}")
}

class GuestFilterStoreTest {
    @Test
    fun presetsRoundTripInFluttersSchemaOneDocument() = runTest {
        val memory = FilterPreferences()
        val store = GuestFilterStore(memory)
        store.save(
            CONNECTION,
            listOf(
                saved("Running databases", GuestKind.container, GuestStateFilter.running),
                saved("VMs"),
            ),
        )

        val raw = assertNotNull(memory.values[GuestFilterStore.key(CONNECTION)])
        val root = Json.parseToJsonElement(raw).jsonObject
        assertEquals(1, (root["schemaVersion"] as JsonPrimitive).int)
        val values = root["values"] as JsonArray
        assertEquals(2, values.size)
        val first = assertNotNull((values[0] as JsonPrimitive).content)
        assertTrue(first.contains("\"name\":\"Running databases\""))
        assertTrue(first.contains("\"kind\":\"container\""))
        assertTrue(first.contains("\"state\":\"running\""))

        assertEquals(
            listOf("Running databases", "VMs"),
            store.load(CONNECTION).map { it.name },
        )
        assertTrue(store.load(OTHER).isEmpty())
    }

    @Test
    fun aCorruptOrNewerDocumentLoadsEmptyAndIsLeftUntouched() = runTest {
        val memory = FilterPreferences()
        val store = GuestFilterStore(memory)
        memory.values[GuestFilterStore.key(CONNECTION)] = "{not json"
        assertTrue(store.load(CONNECTION).isEmpty())
        assertEquals("{not json", memory.values[GuestFilterStore.key(CONNECTION)])

        memory.values[GuestFilterStore.key(CONNECTION)] = """{"schemaVersion":2,"values":[]}"""
        assertTrue(store.load(CONNECTION).isEmpty())
        assertEquals(
            """{"schemaVersion":2,"values":[]}""",
            memory.values[GuestFilterStore.key(CONNECTION)],
        )

        memory.values[GuestFilterStore.key(CONNECTION)] = """{"schemaVersion":1,"values":"nope"}"""
        assertTrue(store.load(CONNECTION).isEmpty())
    }

    @Test
    fun invalidEntriesAreSkippedInsteadOfFailingTheList() = runTest {
        val memory = FilterPreferences()
        val store = GuestFilterStore(memory)
        val good = saved("Good", GuestKind.vm, GuestStateFilter.stopped).toJson()
        memory.values[GuestFilterStore.key(CONNECTION)] = document(
            good,
            "garbage",
            """{"id":"x","name":"Unknown state","state":"paused"}""",
            """{"id":"x","name":"Unknown kind","kind":"lxc","state":"all"}""",
            "v".repeat(513),
        )

        assertEquals(listOf("Good"), store.load(CONNECTION).map { it.name })
    }

    @Test
    fun saveKeepsTheReferencesTwoHundredValueCap() = runTest {
        val memory = FilterPreferences()
        val store = GuestFilterStore(memory)
        store.save(CONNECTION, (0 until 250).map { saved("filter-$it") })

        val root = Json.parseToJsonElement(
            assertNotNull(memory.values[GuestFilterStore.key(CONNECTION)]),
        ).jsonObject
        assertEquals(200, (root["values"] as JsonArray).size)
    }

    @Test
    fun emptyConnectionsAndNullStoresAreInert() = runTest {
        val memory = FilterPreferences()
        val store = GuestFilterStore(memory)
        assertTrue(store.load("").isEmpty())
        store.save("", listOf(saved("x")))
        assertTrue(memory.values.isEmpty())

        val nullStore = GuestFilterStore(null)
        assertTrue(nullStore.load(CONNECTION).isEmpty())
        nullStore.save(CONNECTION, listOf(saved("x")))
        assertTrue(nullStore.load(CONNECTION).isEmpty())
    }
}
