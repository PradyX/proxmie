package com.prady.proxmie.domain.widgets

import android.content.Context
import android.content.Intent
import com.prady.proxmie.platform.AndroidContext

/**
 * Contract shared between the shared publisher and `androidApp`'s widget
 * provider. The shared layer only broadcasts a display projection; the app
 * module owns the AppWidget views, per-instance binding and configuration.
 */
object AndroidLabWidgetContract {
    const val ActionSnapshot = "com.prady.proxmie.action.LAB_WIDGET_SNAPSHOT"
    const val ExtraSnapshot = "com.prady.proxmie.extra.LAB_WIDGET_SNAPSHOT"
    const val ExtraClear = "com.prady.proxmie.extra.LAB_WIDGET_CLEAR"
    const val Preferences = "proxmie.lab_widget.v1"
    const val SnapshotKey = "snapshot"
}

/**
 * Android's publisher writes nothing itself: it hands the validated display
 * projection to the manifest widget receiver, which is the single owner of the
 * persisted record and of redrawing every instance.
 */
class AndroidLabWidgetPublisher(
    private val context: Context = AndroidContext.app,
) : LabWidgetPublisher {

    override fun publish(snapshot: LabWidgetSnapshot?) {
        val intent = Intent(AndroidLabWidgetContract.ActionSnapshot)
            .setPackage(context.packageName)
        if (snapshot == null) {
            intent.putExtra(AndroidLabWidgetContract.ExtraClear, true)
        } else {
            intent.putExtra(AndroidLabWidgetContract.ExtraSnapshot, snapshot.encode())
        }
        context.sendBroadcast(intent)
    }
}

actual fun platformLabWidgetPublisher(): LabWidgetPublisher = AndroidLabWidgetPublisher()
