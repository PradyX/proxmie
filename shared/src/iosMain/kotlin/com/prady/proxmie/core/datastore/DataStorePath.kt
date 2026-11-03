package com.prady.proxmie.core.datastore

import com.prady.proxmie.platform.documentDirectory

actual fun sessionDataStorePath(): String =
    documentDirectory() + "/session.preferences_pb"
