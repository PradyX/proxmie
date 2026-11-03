package com.prady.proxmie.platform

import com.prady.proxmie.di.initKoin

/** Starts Koin with the shared graph (called from `desktopApp` main). */
fun initKoinDesktop() = initKoin()
