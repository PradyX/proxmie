package com.prady.proxmie.data.changes

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.changes.CloudInitPreset
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val PEER = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

private fun memory(backing: MutableMap<String, String> = mutableMapOf()) =
    object : PreferenceStore {
        override suspend fun read(key: String): String? = backing[key]
        override suspend fun write(key: String, value: String) { backing[key] = value }
        override suspend fun remove(key: String) { backing.remove(key) }
    }

private fun encodeBase64(data: ByteArray): String {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    val out = StringBuilder()
    var i = 0
    while (i < data.size) {
        val b0 = data[i].toInt() and 0xFF
        val b1 = if (i + 1 < data.size) data[i + 1].toInt() and 0xFF else 0
        val b2 = if (i + 2 < data.size) data[i + 2].toInt() and 0xFF else 0
        out.append(alphabet[b0 shr 2])
        out.append(alphabet[((b0 and 0x3) shl 4) or (b1 shr 4)])
        out.append(if (i + 1 < data.size) alphabet[((b1 and 0xF) shl 2) or (b2 shr 6)] else '=')
        out.append(if (i + 2 < data.size) alphabet[b2 and 0x3F] else '=')
        i += 3
    }
    return out.toString()
}

/** A syntactically valid public key: the wire blob names its own algorithm. */
private fun validKey(): String {
    val algoBytes = "ssh-ed25519".encodeToByteArray()
    val body = byteArrayOf(0, 0, 0, algoBytes.size.toByte()) + algoBytes +
        byteArrayOf(0, 0, 0, 32) + ByteArray(32) { (it + 1).toByte() }
    return "ssh-ed25519 ${encodeBase64(body)} fixture"
}

private fun preset(id: String, connectionId: String, name: String = "Preset $id") =
    CloudInitPreset(
        id = id,
        connectionId = connectionId,
        name = name,
        user = "operator",
        sshKeys = validKey(),
    )

class CloudInitPresetStoreTest {

    @Test
    fun presetsSurviveARestart() = runTest {
        val backing = mutableMapOf<String, String>()
        val first = CloudInitPresetStore(store = memory(backing))
        first.save(preset("preset-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", PEER))
        val second = CloudInitPresetStore(store = memory(backing))
        second.load()
        assertEquals(listOf("Preset preset-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"), second.presets.value.map { it.name })
    }

    @Test
    fun presetsNeverLeaveTheirConnection() = runTest {
        val backing = mutableMapOf<String, String>()
        val store = CloudInitPresetStore(store = memory(backing))
        store.save(preset("preset-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", PEER))
        store.save(preset("preset-ffffffffffffffffffffffffffffffff", "server-cccccccccccccccccccccccccccccccc"))
        store.load()
        assertEquals(1, store.forConnection(PEER).size)
        assertTrue(store.forConnection("server-dddddddddddddddddddddddddddddddd").isEmpty())
    }

    @Test
    fun invalidRowsAreDroppedAndACorruptDocumentStartsEmpty() = runTest {
        val backing = mutableMapOf(
            CloudInitPresetStore.Key to
                """{"presets":[{"id":"preset-nope","connectionId":"$PEER"},{"id":"nope"}]}""",
        )
        val store = CloudInitPresetStore(store = memory(backing))
        store.load()
        assertTrue(store.presets.value.isEmpty())

        val corrupt = CloudInitPresetStore(store = memory(mutableMapOf(CloudInitPresetStore.Key to "{broken")))
        corrupt.load()
        assertTrue(corrupt.presets.value.isEmpty())
    }

    @Test
    fun savingBeyondTheCapIsRefused() = runTest {
        val store = CloudInitPresetStore(maxPresets = 1)
        store.save(preset("preset-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", PEER))
        val failure = assertFailsWith<ConnectionFailure> {
            store.save(preset("preset-ffffffffffffffffffffffffffffffff", PEER))
        }
        assertEquals(ConnectionProblem.storage, failure.problem)
        // Re-saving the same id replaces it instead of counting twice.
        store.save(preset("preset-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", PEER, name = "Renamed"))
        assertEquals(listOf("Renamed"), store.presets.value.map { it.name })
    }

    @Test
    fun removingAConnectionForgetsOnlyItsPresets() = runTest {
        val store = CloudInitPresetStore()
        store.save(preset("preset-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", PEER))
        store.save(preset("preset-ffffffffffffffffffffffffffffffff", "server-cccccccccccccccccccccccccccccccc"))

        store.removeConnection(PEER)

        assertTrue(store.forConnection(PEER).isEmpty())
        assertEquals(1, store.forConnection("server-cccccccccccccccccccccccccccccccc").size)
    }

    @Test
    fun removingForgetsOnePresetAndKeepsTheRest() = runTest {
        val store = CloudInitPresetStore()
        store.save(preset("preset-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", PEER))
        store.save(preset("preset-ffffffffffffffffffffffffffffffff", PEER))
        store.remove("preset-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee")
        assertEquals(
            listOf("preset-ffffffffffffffffffffffffffffffff"),
            store.forConnection(PEER).map { it.id },
        )
        store.remove("preset-00000000000000000000000000000000")
        assertEquals(1, store.forConnection(PEER).size)
    }
}
