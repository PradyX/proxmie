package com.prady.proxmie

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.prady.proxmie.data.notifications.AlertDeliveryStore
import com.prady.proxmie.data.notifications.BackgroundMonitoringResume
import com.prady.proxmie.domain.notifications.AlertBackgroundScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * WorkManager persists its own schedule across reboots, but the app should
 * also check once after boot or an update instead of waiting for the next
 * periodic bucket. The receiver reads only the delivery preference record;
 * a disabled or ownerless record is left untouched.
 */
class AlertBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val preferences = GlobalContext.get()
                    .get<AlertDeliveryStore>()
                    .load()
                if (!BackgroundMonitoringResume.shouldResume(preferences)) return@launch
                val scheduler = GlobalContext.get().get<AlertBackgroundScheduler>()
                scheduler.schedule(preferences.backgroundIntervalMinutes)
                scheduler.checkNow()
            } catch (_: Exception) {
                // The app has no usable graph or saved record yet. WorkManager
                // and the next app start will retry without fabricating state.
            } finally {
                pending.finish()
            }
        }
    }
}
