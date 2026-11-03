package com.prady.base.core.database

import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.prady.base.cache.AppDatabase
import com.prady.base.platform.AndroidContext

actual fun createDatabase(): AppDatabase {
    val driver = AndroidSqliteDriver(AppDatabase.Schema, AndroidContext.app, "app-base.db")
    return AppDatabase(driver)
}
