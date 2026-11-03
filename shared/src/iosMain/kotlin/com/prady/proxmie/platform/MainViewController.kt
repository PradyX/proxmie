package com.prady.proxmie.platform

import androidx.compose.ui.window.ComposeUIViewController
import com.prady.proxmie.di.initKoin
import com.prady.proxmie.presentation.App
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

fun documentDirectory(): String {
    val url = NSFileManager.defaultManager.URLsForDirectory(
        NSDocumentDirectory,
        NSUserDomainMask,
    ).first() ?: error("No documents directory")
    return requireNotNull((url as NSURL).path) { "No documents path" }
}

/** Starts Koin with the shared graph. */
fun initKoinIOS() = initKoin()

/** iOS entry point — hosted by `iosApp`'s ContentView. */
fun MainViewController() = ComposeUIViewController(configure = { initKoinIOS() }) { App() }
