package com.prady.proxmie.platform

import android.content.Context
import com.prady.proxmie.di.appModules
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

/** Set once by `androidApp`'s Application — platform actuals read from here. */
object AndroidContext {
    lateinit var app: Context
}

/** Starts Koin with the Android context (called from `androidApp` Application). */
fun initKoinAndroid(context: Context) = startKoin {
    androidContext(context)
    modules(appModules())
}
