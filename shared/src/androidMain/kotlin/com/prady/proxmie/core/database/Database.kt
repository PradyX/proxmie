package com.prady.proxmie.core.database

import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.prady.proxmie.cache.AppDatabase
import com.prady.proxmie.platform.AndroidContext

actual fun createDatabase(): AppDatabase {        val driver = AndroidSqliteDriver(AppDatabase.Schema, AndroidContext.app, "proxmie.db")
    return AppDatabase(driver)
}
