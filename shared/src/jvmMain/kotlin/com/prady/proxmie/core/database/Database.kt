package com.prady.proxmie.core.database

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.prady.proxmie.cache.AppDatabase
import java.io.File

actual fun createDatabase(): AppDatabase {
    val dir = File(System.getProperty("user.home"), ".proxmie").apply { mkdirs() }
    val file = dir.resolve("app-base.db")
    val fresh = !file.exists() || file.length() == 0L
    val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}")
    // JDBC has no helper-driven onCreate like Android — create once for a fresh file.
    if (fresh) AppDatabase.Schema.create(driver)
    return AppDatabase(driver)
}
