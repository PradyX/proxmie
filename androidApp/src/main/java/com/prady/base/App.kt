package com.prady.base

import android.app.Application
import com.prady.base.platform.AndroidContext
import com.prady.base.platform.initKoinAndroid

/** Application entry point — starts Koin with the Android context. */
class App : Application() {

    override fun onCreate() {
        super.onCreate()
        AndroidContext.app = this
        initKoinAndroid(this)
    }
}
