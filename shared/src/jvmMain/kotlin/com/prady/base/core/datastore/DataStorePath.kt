package com.prady.base.core.datastore

import java.io.File

actual fun sessionDataStorePath(): String {
    val dir = File(System.getProperty("user.home"), ".app_base").apply { mkdirs() }
    return dir.resolve("session.preferences_pb").absolutePath
}
