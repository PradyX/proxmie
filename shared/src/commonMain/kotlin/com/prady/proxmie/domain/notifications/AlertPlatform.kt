package com.prady.proxmie.domain.notifications

/**
 * The platform boundary is explicit, like Flutter's `PlatformCapabilities`.
 * Android schedules periodic workers; macOS checks while the app runs; iOS
 * has neither system alerts nor background reads in the reference.
 */
data class AlertPlatformCapabilities(
    val systemAlerts: Boolean,
    val periodicWorker: Boolean,
    val whileRunningMonitor: Boolean,
) {
    val backgroundReads: Boolean get() = periodicWorker || whileRunningMonitor
}

interface AlertBackgroundScheduler {
    val supported: Boolean
    suspend fun schedule(minutes: Int)
    suspend fun checkNow()
    suspend fun cancel()
}

object NoopAlertBackgroundScheduler : AlertBackgroundScheduler {
    override val supported: Boolean = false
    override suspend fun schedule(minutes: Int) = Unit
    override suspend fun checkNow() = Unit
    override suspend fun cancel() = Unit
}

expect fun alertPlatformCapabilities(): AlertPlatformCapabilities

expect fun platformAlertBackgroundScheduler(): AlertBackgroundScheduler

/** Android's WorkManager uses 15/30/60-minute buckets exactly like Flutter. */
fun alertBackgroundInterval(minutes: Int): Int = when {
    minutes <= 15 -> 15
    minutes <= 30 -> 30
    else -> 60
}
