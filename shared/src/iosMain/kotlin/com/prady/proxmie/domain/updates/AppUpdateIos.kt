package com.prady.proxmie.domain.updates

/**
 * iOS updates are delivered by the App Store, which has no equivalent read here
 * yet. Silent until that source is selected and accepted.
 */
actual fun platformAppUpdateGateway(): AppUpdateGateway = object : AppUpdateGateway {
    override suspend fun check(): AppUpdateCheck = AppUpdateCheck.Unsupported

    override suspend fun startUpdate(update: AppUpdateCheck.Available): Boolean = false
}
