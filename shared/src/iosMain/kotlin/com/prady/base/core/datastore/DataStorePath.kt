package com.prady.base.core.datastore

import com.prady.base.platform.documentDirectory

actual fun sessionDataStorePath(): String =
    documentDirectory() + "/session.preferences_pb"
