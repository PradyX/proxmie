package com.prady.proxmie.domain.widgets

import android.content.Context
import android.content.Intent
import com.prady.proxmie.platform.AndroidContext

/**
 * Contract shared between the shared publisher and `androidApp`'s widget
 * providers. The shared layer only broadcasts one display projection; the app
 * module owns the AppWidget views, per-instance binding and configuration.
 */
object AndroidHomeWidgetContract {
    const val ActionSnapshot = "com.prady.proxmie.action.LAB_WIDGET_SNAPSHOT"
    const val ExtraSnapshot = "com.prady.proxmie.extra.LAB_WIDGET_SNAPSHOT"
    const val ExtraClear = "com.prady.proxmie.extra.LAB_WIDGET_CLEAR"
    const val Preferences = "proxmie.lab_widget.v1"
    const val SnapshotKey = "snapshot"
}

/**
 * Android's publisher writes nothing itself: it hands the validated schema-3
 * projection to the manifest widget receiver, which is the single owner of the
 * persisted record and of redrawing every instance of all three widgets.
 */
class AndroidHomeWidgetPublisher(
    private val context: Context = AndroidContext.app,
) : HomeWidgetPublisher {

    override fun publish(projection: HomeWidgetProjection?) {
        val intent = Intent(AndroidHomeWidgetContract.ActionSnapshot)
            .setPackage(context.packageName)
        if (projection == null) {
            intent.putExtra(AndroidHomeWidgetContract.ExtraClear, true)
        } else {
            intent.putExtra(AndroidHomeWidgetContract.ExtraSnapshot, projection.encode())
        }
        context.sendBroadcast(intent)
    }
}

actual fun platformHomeWidgetPublisher(): HomeWidgetPublisher = AndroidHomeWidgetPublisher()
