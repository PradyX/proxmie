package com.prady.proxmie.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.appearance.AppearanceRepository
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.demo.DemoMode
import com.prady.proxmie.data.inventory.InventoryReadCoordinator
import com.prady.proxmie.data.notifications.AlertDeliveryController
import com.prady.proxmie.data.notifications.AlertMonitor
import com.prady.proxmie.data.support.StarPromptController
import com.prady.proxmie.data.updates.AppUpdateController
import com.prady.proxmie.domain.support.SupportLinks
import com.prady.proxmie.domain.widgets.HomeWidgetPublisher
import com.prady.proxmie.domain.widgets.encode
import com.prady.proxmie.domain.widgets.homeWidgetProjection
import com.prady.proxmie.presentation.adaptive.WindowSizeProvider
import com.prady.proxmie.presentation.navigation.AppNavHost
import com.prady.proxmie.presentation.screens.support.StarPromptDialog
import com.prady.proxmie.presentation.screens.updates.AppUpdateDialog
import com.prady.proxmie.presentation.theme.ProxmieTheme
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * Shared entry point — Android's MainActivity and iOS's
 * `MainViewController` both render this. Theme, window-size class, the adaptive
 * shell and the nav graph live here so both platforms behave identically.
 * The theme follows the appearance record, so Settings changes apply live.
 */
@Composable
fun App(modifier: Modifier = Modifier) {
    val appearance = koinInject<AppearanceRepository>()
    val alerts = koinInject<AlertMonitor>()
    val alertDelivery = koinInject<AlertDeliveryController>()
    val live = koinInject<LiveConnectionController>()
    val inventoryReads = koinInject<InventoryReadCoordinator>()
    val widgetPublisher = koinInject<HomeWidgetPublisher>()
    val updates = koinInject<AppUpdateController>()
    val updatePrompt by updates.prompt.collectAsStateWithLifecycle()
    val starPrompt = koinInject<StarPromptController>()
    val starPromptVisible by starPrompt.prompt.collectAsStateWithLifecycle()
    val updateScope = rememberCoroutineScope()
    val preferences by appearance.state.collectAsStateWithLifecycle()
    LaunchedEffect(appearance) { appearance.load() }
    // One store check per launch. Debug APKs, sideloads and desktop/iOS cannot
    // be asked, so their controller stays silent.
    LaunchedEffect(updates) { updates.check() }
    // The star nudge waits for a real saved session, so setup and splash never
    // meet it, and demo mode never asks.
    LaunchedEffect(starPrompt, live) {
        live.state.first { it.saved != null }.saved?.let { saved ->
            if (!DemoMode.isDemo(saved)) starPrompt.consider()
        }
    }
    // The widget bridge, 1:1 with Flutter's root LabWidgetBridge: publish only
    // after secure-store restoration has decided, and never replace a persisted
    // last-known record with a data-less placeholder.
    LaunchedEffect(live, inventoryReads, alerts, widgetPublisher) {
        var restorationStarted = false
        var published: String? = null
        combine(
            live.state,
            inventoryReads.latest,
            alerts.state,
        ) { connection, snapshot, alertState ->
            Triple(connection, snapshot, alertState)
        }.collect { (connection, snapshot, alertState) ->
            if (connection.busy || connection.saved != null) restorationStarted = true
            if (connection.busy || !restorationStarted) return@collect
            val projection = homeWidgetProjection(
                live = connection,
                inventory = snapshot?.inventory,
                inventoryFresh = snapshot?.stale == false,
                attention = alertState.alerts.count { it.active },
                backup = alertState.backup,
            )
            if (projection != null && projection.lab.isPlaceholder) return@collect
            val encoded = projection?.encode()
            if (encoded == published) return@collect
            published = encoded
            widgetPublisher.publish(projection)
        }
    }
    DisposableEffect(alerts, alertDelivery) {
        alerts.start()
        alertDelivery.start()
        onDispose {
            alerts.stop()
            alertDelivery.stop()
        }
    }
    ProxmieTheme(preferences = preferences) {
        Surface(
            modifier = modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ) {
            Box(Modifier.fillMaxSize()) {
                WindowSizeProvider {
                    AppNavHost(Modifier.fillMaxSize())
                }
                updatePrompt?.let { update ->
                    AppUpdateDialog(
                        update = update,
                        onLater = { updateScope.launch { updates.dismiss() } },
                        onUpdate = { updateScope.launch { updates.startUpdate() } },
                    )
                }
                if (starPromptVisible) {
                    val uriHandler = LocalUriHandler.current
                    StarPromptDialog(
                        onStar = {
                            runCatching { uriHandler.openUri(SupportLinks.Repository) }
                            updateScope.launch { starPrompt.dismiss() }
                        },
                        onDismiss = { updateScope.launch { starPrompt.dismiss() } },
                    )
                }
            }
        }
    }
}
