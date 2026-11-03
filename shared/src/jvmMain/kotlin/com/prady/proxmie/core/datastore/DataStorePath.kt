package com.prady.proxmie.core.datastore

import java.io.File

actual fun sessionDataStorePath(): String {
    val dir = File(System.getProperty("user.home"), ".proxmie").apply { mkdirs() }
    return dir.resolve("session.preferences_pb").absolutePath
}
