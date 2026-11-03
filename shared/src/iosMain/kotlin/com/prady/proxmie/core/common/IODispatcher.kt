package com.prady.proxmie.core.common

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

actual fun platformIODispatcher(): CoroutineDispatcher = Dispatchers.Default
