package com.prady.base.presentation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.prady.base.presentation.adaptive.WindowSizeProvider
import com.prady.base.presentation.navigation.AppNavHost
import com.prady.base.presentation.theme.AppBaseTheme

/**
 * Shared entry point — Android's MainActivity and iOS's
 * `MainViewController` both render this. Theme, window-size class,
 * and the nav graph live here so both platforms behave identically.
 */
@Composable
fun App(modifier: Modifier = Modifier) {
    AppBaseTheme {
        WindowSizeProvider {
            Scaffold(modifier.fillMaxSize()) { inner ->
                AppNavHost(Modifier.fillMaxSize().padding(inner))
            }
        }
    }
}
