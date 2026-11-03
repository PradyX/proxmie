package com.prady.proxmie.data.preferences

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.prady.proxmie.cache.AppDatabase
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PreferenceStoreTest {

    private fun store(): SqlPreferenceStore {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        return SqlPreferenceStore(AppDatabase(driver))
    }

    @Test
    fun valuesRoundTripAndOverwrite() = runTest {
        val store = store()
        assertNull(store.read("appearance.v1"))
        store.write("appearance.v1", "{\"mode\":\"dark\"}")
        assertEquals("{\"mode\":\"dark\"}", store.read("appearance.v1"))
        store.write("appearance.v1", "{\"mode\":\"light\"}")
        assertEquals("{\"mode\":\"light\"}", store.read("appearance.v1"))
    }

    @Test
    fun removalClearsTheKey() = runTest {
        val store = store()
        store.write("history.v1", "[]")
        store.remove("history.v1")
        assertNull(store.read("history.v1"))
    }
}
