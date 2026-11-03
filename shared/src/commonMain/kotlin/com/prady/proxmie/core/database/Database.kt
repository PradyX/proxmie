package com.prady.proxmie.core.database

import com.prady.proxmie.cache.AppDatabase

/**
 * Template database (SQLDelight). Schema and queries live in
 * `commonMain/sqldelight/Cache.sq`. Add per-feature tables there as the app
 * grows and handle upgrades with `.sqm` migration files.
 */
expect fun createDatabase(): AppDatabase
