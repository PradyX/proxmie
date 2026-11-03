package com.prady.proxmie.core.datastore

import com.prady.proxmie.platform.AndroidContext

actual fun sessionDataStorePath(): String =
    AndroidContext.app.filesDir.resolve("session.preferences_pb").absolutePath
