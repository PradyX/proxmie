package com.prady.proxmie.domain.updates

import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability
import com.google.android.play.core.ktx.requestAppUpdateInfo
import com.prady.proxmie.platform.AndroidContext

/**
 * The foreground Activity, bound by `MainActivity` the same way the notification
 * permission request is. Play's flexible update flow needs one to show its
 * dialog; without it the check still happens and only the action is withheld.
 */
object AndroidUpdateFlow {
    @Volatile
    private var current: Activity? = null

    fun bind(activity: Activity) {
        current = activity
    }

    fun unbind(activity: Activity) {
        if (current === activity) current = null
    }

    internal val activity: Activity? get() = current
}

/**
 * Google Play's own in-app update service.
 *
 * It is asked only by a release build (`android:debuggable` off). A sideloaded
 * or unlisted build is answered `UPDATE_NOT_AVAILABLE` by Play itself, so the
 * prompt cannot appear for an APK the store does not serve. Every failure —
 * no Play Store, no Play services, an unreachable service — is silently
 * `Unsupported`: an update hint is never worth interrupting startup for.
 */
class PlayAppUpdateGateway(
    private val context: Context = AndroidContext.app,
) : AppUpdateGateway {

    private var manager: AppUpdateManager? = null
    private var info: AppUpdateInfo? = null

    override suspend fun check(): AppUpdateCheck {
        if (!releaseBuild()) return AppUpdateCheck.Unsupported
        val updateManager = runCatching { AppUpdateManagerFactory.create(context) }.getOrNull()
            ?: return AppUpdateCheck.Unsupported
        val updateInfo = runCatching { updateManager.requestAppUpdateInfo() }.getOrNull()
            ?: return AppUpdateCheck.Unsupported
        if (updateInfo.updateAvailability() != UpdateAvailability.UPDATE_AVAILABLE) {
            return AppUpdateCheck.UpToDate
        }
        if (!updateInfo.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)) {
            return AppUpdateCheck.UpToDate
        }
        manager = updateManager
        info = updateInfo
        return AppUpdateCheck.Available(
            storeLabel = StoreLabel,
            availableVersionCode = updateInfo.availableVersionCode(),
            notes = emptyList(),
            daysAvailable = updateInfo.clientVersionStalenessDays(),
        )
    }

    override suspend fun startUpdate(update: AppUpdateCheck.Available): Boolean {
        val updateManager = manager ?: return false
        val updateInfo = info
            ?: runCatching { updateManager.requestAppUpdateInfo() }.getOrNull()
            ?: return false
        val activity = AndroidUpdateFlow.activity ?: return false
        // Flexible: Play downloads in the background and installs the release
        // without the app losing its saved screen.
        val options = AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build()
        return runCatching {
            updateManager.startUpdateFlowForResult(updateInfo, activity, options, RequestCode)
        }.getOrDefault(false)
    }

    private fun releaseBuild(): Boolean =
        context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0

    private companion object {
        const val StoreLabel = "Google Play"
        const val RequestCode = 4201
    }
}

actual fun platformAppUpdateGateway(): AppUpdateGateway = PlayAppUpdateGateway()
