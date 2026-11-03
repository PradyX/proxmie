package com.prady.base.core.common

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

actual fun platformIODispatcher(): CoroutineDispatcher = Dispatchers.Default
