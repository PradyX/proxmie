package com.prady.proxmie.core.database

import app.cash.sqldelight.driver.native.NativeSqliteDriver
import com.prady.proxmie.cache.AppDatabase
import com.prady.proxmie.platform.documentDirectory

actual fun createDatabase(): AppDatabase {
    val driver = NativeSqliteDriver(AppDatabase.Schema, documentDirectory() + "/app-base.db")
    return AppDatabase(driver)
}
