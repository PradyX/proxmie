package com.prady.proxmie.presentation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.appearance.AppearanceRepository
import com.prady.proxmie.data.notifications.AlertMonitor
import com.prady.proxmie.presentation.adaptive.WindowSizeProvider
import com.prady.proxmie.presentation.navigation.AppNavHost
import com.prady.proxmie.presentation.theme.ProxmieTheme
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
    val preferences by appearance.state.collectAsStateWithLifecycle()
    LaunchedEffect(appearance) { appearance.load() }
    DisposableEffect(alerts) {
        alerts.start()
        onDispose { alerts.stop() }
    }
    ProxmieTheme(preferences = preferences) {
        Surface(
            modifier = modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ) {
            WindowSizeProvider {
                AppNavHost(Modifier.fillMaxSize())
            }
        }
    }
}
