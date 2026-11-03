package com.prady.base.core.datastore

import com.prady.base.platform.AndroidContext

actual fun sessionDataStorePath(): String =
    AndroidContext.app.filesDir.resolve("session.preferences_pb").absolutePath
