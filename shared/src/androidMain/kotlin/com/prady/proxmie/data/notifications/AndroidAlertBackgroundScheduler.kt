package com.prady.proxmie.data.notifications

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.prady.proxmie.domain.notifications.AlertBackgroundScheduler
import com.prady.proxmie.domain.notifications.alertBackgroundInterval
import com.prady.proxmie.platform.AndroidContext
import org.koin.core.context.GlobalContext
import java.util.concurrent.TimeUnit

/**
 * Android's real periodic path. WorkManager is the platform scheduler; the
 * monitor is never started as a foreground service. A one-off check uses
 * `KEEP` so repeated taps do not stack work, and both tasks require a network.
 */
class AndroidAlertBackgroundScheduler(
    private val context: Context = AndroidContext.app,
) : AlertBackgroundScheduler {

    override val supported: Boolean = true

    override suspend fun schedule(minutes: Int) {
        val request = PeriodicWorkRequestBuilder<AlertBackgroundWorker>(
            alertBackgroundInterval(minutes).toLong(),
            TimeUnit.MINUTES,
        )
            .setConstraints(networkConstraints())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PeriodicName,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    override suspend fun checkNow() {
        val request = OneTimeWorkRequestBuilder<AlertBackgroundWorker>()
            .setConstraints(networkConstraints())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            ImmediateName,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    override suspend fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(PeriodicName)
        WorkManager.getInstance(context).cancelUniqueWork(ImmediateName)
    }

    private fun networkConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    companion object {
        const val PeriodicName = "proxmie_background_monitoring"
        const val ImmediateName = "proxmie_background_check_now"
    }
}

/**
 * Runs the same bounded, read-only `BackgroundAlertCheck` the reference runs
 * in its WorkManager isolate. A missing Koin graph (for example after a process
 * restart race) is a failed attempt, not a fabricated delivery.
 */
class AlertBackgroundWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val check = runCatching {
            GlobalContext.get().get<BackgroundAlertCheck>()
        }.getOrNull() ?: return Result.retry()
        return runCatching { check.run() }
            .fold(
                onSuccess = {
                    when (it) {
                        AlertBackgroundOutcome.Failed,
                        AlertBackgroundOutcome.Unreachable,
                        -> Result.retry()
                        else -> Result.success()
                    }
                },
                onFailure = { Result.retry() },
            )
    }
}
