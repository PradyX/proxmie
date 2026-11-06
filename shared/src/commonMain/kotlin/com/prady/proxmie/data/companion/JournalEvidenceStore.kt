package com.prady.proxmie.data.companion

import com.prady.proxmie.domain.companion.JournalEvidence
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The app-wide journal observation, like Flutter's `nodeJournalProvider`.
 * The journal screen publishes every settled read; Home filters it by the
 * selected connection before the brief sees it.
 */
class JournalEvidenceStore {
    private val _state = MutableStateFlow<JournalEvidence?>(null)
    val state: StateFlow<JournalEvidence?> = _state.asStateFlow()

    fun record(evidence: JournalEvidence?) {
        _state.value = evidence
    }
}
