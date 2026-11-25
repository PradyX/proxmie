package com.prady.proxmie.domain.updates

/**
 * The desktop build has no self-updating store: its installer is fetched by the
 * user. Silently unsupported rather than pointing at a release feed this app
 * does not publish yet.
 */
actual fun platformAppUpdateGateway(): AppUpdateGateway = object : AppUpdateGateway {
    override suspend fun check(): AppUpdateCheck = AppUpdateCheck.Unsupported

    override suspend fun startUpdate(update: AppUpdateCheck.Available): Boolean = false
}
