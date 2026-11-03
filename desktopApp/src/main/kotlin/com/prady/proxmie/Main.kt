package com.prady.proxmie

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.prady.proxmie.platform.initKoinDesktop
import com.prady.proxmie.presentation.App

/**
 * Desktop entry point — same shared [App] as Android and iOS, hosted in a
 * native window. `WindowSizeProvider` adapts the layout to the window size.
 */
fun main() {
    initKoinDesktop()
    application {
        val state = rememberWindowState(size = DpSize(1280.dp, 800.dp))
        Window(
            onCloseRequest = ::exitApplication,
            title = "App Base",
            state = state,
        ) {
            App()
        }
    }
}
