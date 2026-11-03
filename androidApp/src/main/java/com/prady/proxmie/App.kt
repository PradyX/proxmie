package com.prady.proxmie

import android.app.Application
import com.prady.proxmie.platform.AndroidContext
import com.prady.proxmie.platform.initKoinAndroid

/** Application entry point — starts Koin with the Android context. */
class App : Application() {

    override fun onCreate() {
        super.onCreate()
        AndroidContext.app = this
        initKoinAndroid(this)
    }
}
