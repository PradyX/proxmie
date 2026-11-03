package com.prady.proxmie.presentation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.prady.proxmie.presentation.adaptive.WindowSizeProvider
import com.prady.proxmie.presentation.navigation.AppNavHost
import com.prady.proxmie.presentation.theme.ProxmieTheme

/**
 * Shared entry point — Android's MainActivity and iOS's
 * `MainViewController` both render this. Theme, window-size class, the adaptive
 * shell and the nav graph live here so both platforms behave identically.
 */
@Composable
fun App(modifier: Modifier = Modifier) {
    ProxmieTheme {
        WindowSizeProvider {
            AppNavHost(modifier.fillMaxSize())
        }
    }
}
