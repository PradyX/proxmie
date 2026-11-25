package com.prady.proxmie

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.prady.proxmie.domain.notifications.AndroidNotificationPermission
import com.prady.proxmie.domain.notifications.AndroidNotificationRoute
import com.prady.proxmie.domain.updates.AndroidUpdateFlow
import com.prady.proxmie.presentation.App as ProxmieApp

/** Single-activity host — all UI lives in shared commonMain. */
class MainActivity : ComponentActivity() {

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> AndroidNotificationPermission.complete(granted) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AndroidNotificationRoute.handle(intent)
        AndroidWidgetRoute.handle(this, intent)
        enableEdgeToEdge()
        AndroidUpdateFlow.bind(this)
        setContent { ProxmieApp() }
        AndroidNotificationPermission.bind {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        AndroidNotificationRoute.handle(intent)
        AndroidWidgetRoute.handle(this, intent)
    }

    override fun onDestroy() {
        AndroidNotificationPermission.unbind()
        AndroidUpdateFlow.unbind(this)
        super.onDestroy()
    }
}
