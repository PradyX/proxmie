package com.prady.proxmie.presentation.screens.storage

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * A small, explicit post-mutation signal. The list re-reads the server instead
 * of applying a local change, so its stale/partial labels keep their meaning.
 */
class BackupJobsRefresh {
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun notifyChanged() {
        _revision.update { it + 1 }
    }
}
