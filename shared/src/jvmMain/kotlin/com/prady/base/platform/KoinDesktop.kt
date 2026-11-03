package com.prady.base.platform

import com.prady.base.di.initKoin

/** Starts Koin with the shared graph (called from `desktopApp` main). */
fun initKoinDesktop() = initKoin()
