package com.prady.base.core.database

import app.cash.sqldelight.driver.native.NativeSqliteDriver
import com.prady.base.cache.AppDatabase
import com.prady.base.platform.documentDirectory

actual fun createDatabase(): AppDatabase {
    val driver = NativeSqliteDriver(AppDatabase.Schema, documentDirectory() + "/app-base.db")
    return AppDatabase(driver)
}
