package com.prady.proxmie.data.notifications

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.notifications.Alert
import com.prady.proxmie.domain.notifications.AlertCode
import com.prady.proxmie.domain.notifications.AlertState
import com.prady.proxmie.domain.notifications.AlertWatch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val CONNECTION = "server-ffffffffffffffffffffffffffffffff"
private const val OTHER = "server-eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
private val AT = Instant.parse("2026-11-05T12:00:00Z")

private class AlertMemoryPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

class AlertStoreTest {

    @Test
    fun theAlertLedgerAndWatchStateRoundTripPerConnection() = runTest {
        val memory = AlertMemoryPreferences()
        val store = AlertStore(memory)
        val state = AlertState(
            watches = mapOf(
                "storage:a" to AlertWatch(
                    key = "storage:a",
                    code = AlertCode.StoragePressure,
                    active = true,
                    streak = 0,
                    lastObservedAt = AT,
                    activeSince = AT,
                    announced = true,
                    alertId = "storage:a@1",
                    lastAlertAt = AT,
                ),
            ),
            alerts = listOf(
                Alert(
                    id = "storage:a@1",
                    key = "storage:a",
                    code = AlertCode.StoragePressure,
                    subject = "local on pve1",
                    detail = "92% full",
                    at = AT,
                ),
            ),
        )

        store.save(CONNECTION, state)

        assertEquals(state, store.load(CONNECTION))
        assertEquals(AlertState(), store.load(OTHER))
        assertTrue(AlertStore.key(CONNECTION) in memory.values)
    }

    @Test
    fun removingOneConnectionKeepsTheOthersLedger() = runTest {
        val memory = AlertMemoryPreferences()
        val store = AlertStore(memory)
        store.save(CONNECTION, AlertState())
        store.save(OTHER, AlertState())

        store.remove(CONNECTION)

        assertTrue(AlertStore.key(CONNECTION) !in memory.values)
        assertTrue(AlertStore.key(OTHER) in memory.values)
    }

    @Test
    fun aCorruptLedgerStartsEmpty() = runTest {
        val memory = AlertMemoryPreferences()
        memory.values[AlertStore.key(CONNECTION)] = "{not json"
        assertEquals(AlertState(), AlertStore(memory).load(CONNECTION))
    }
}
