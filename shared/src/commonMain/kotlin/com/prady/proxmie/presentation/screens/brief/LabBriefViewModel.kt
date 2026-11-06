package com.prady.proxmie.presentation.screens.brief

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.companion.GuestPinStore
import com.prady.proxmie.data.companion.VisitMarkerStore
import com.prady.proxmie.domain.companion.GuestPinKey
import com.prady.proxmie.domain.companion.LabBrief
import com.prady.proxmie.domain.companion.VisitSnapshot
import com.prady.proxmie.domain.companion.buildLabBrief
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.NodeStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class LabBriefUiState(
    val connectionId: String? = null,
    val connectionName: String = "",
    val pins: Set<String> = emptySet(),
    val previousVisit: VisitSnapshot? = null,
    val brief: LabBrief? = null,
    val loading: Boolean = false,
    val ready: Boolean = false,
    val problem: String? = null,
)

/**
 * Pins and the visit marker for the active saved connection. The read happens
 * once per connection, a change made while that read is in flight wins, and
 * every write is serialised. A failed write keeps the change visible and says
 * it is only in memory; a failed clear puts the previous marker back rather
 * than showing a marker that was not actually removed.
 */
class LabBriefViewModel(
    private val pinStore: GuestPinStore,
    private val visitStore: VisitMarkerStore,
) : ViewModel() {
    private val _state = MutableStateFlow(LabBriefUiState())
    val state: StateFlow<LabBriefUiState> = _state.asStateFlow()

    private val writes = Mutex()
    private var connectionId: String? = null
    private var generation = 0
    private var recordedVisit = false
    private var inventory: LiveInventory? = null
    private var fresh = false

    init {
        viewModelScope.launch {
            pinStore.updates.collect { change ->
                if (change.connectionId == connectionId) {
                    _state.update { it.copy(pins = change.pins) }
                }
            }
        }
    }

    fun bind(saved: SavedConnection?) {
        val nextId = saved?.id
        val name = saved?.name.orEmpty()
        if (nextId == connectionId) {
            _state.update { it.copy(connectionName = name) }
            return
        }
        connectionId = nextId
        recordedVisit = false
        inventory = null
        val load = ++generation
        if (nextId == null) {
            _state.value = LabBriefUiState()
            return
        }
        _state.value = LabBriefUiState(
            connectionId = nextId,
            connectionName = name,
            loading = true,
        )
        viewModelScope.launch {
            val pins = try {
                pinStore.load(nextId)
            } catch (_: Exception) {
                null
            }
            var visitFailed = false
            val visit = try {
                visitStore.load(nextId)
            } catch (_: Exception) {
                visitFailed = true
                null
            }
            if (load != generation || connectionId != nextId) return@launch
            _state.value = LabBriefUiState(
                connectionId = nextId,
                connectionName = name,
                pins = pins.orEmpty(),
                previousVisit = visit,
                loading = false,
                ready = pins != null && !visitFailed,
                problem = when {
                    pins == null -> "I couldn't read this connection's pins."
                    visitFailed -> "I couldn't read this connection's visit marker."
                    else -> null
                },
            )
            recompute()
        }
    }

    fun updateInventory(snapshot: LiveInventory?, fresh: Boolean) {
        inventory = snapshot
        this.fresh = fresh
        recompute()
        if (snapshot != null && snapshot.connectionId == connectionId) {
            recordVisit(snapshot)
        }
    }

    /** Toggles `connectionId/routeId`; the key is the guest's own [key]. */
    fun togglePin(key: String) {
        val parsed = GuestPinKey.parse(key) ?: return
        val id = connectionId ?: return
        if (parsed.connectionId != id) return
        generation++
        val next = if (parsed.key in _state.value.pins) {
            _state.value.pins - parsed.key
        } else {
            _state.value.pins + parsed.key
        }
        _state.update { it.copy(pins = next, problem = null) }
        viewModelScope.launch {
            writes.withLock {
                try {
                    pinStore.save(id, next)
                } catch (_: Exception) {
                    _state.update { state ->
                        if (state.connectionId == id) {
                            state.copy(
                                problem = "This pin is only in memory; I couldn't " +
                                    "save it to this device.",
                            )
                        } else {
                            state
                        }
                    }
                }
            }
        }
    }

    fun clearVisitMarker() {
        val id = connectionId ?: return
        val cleared = _state.value.previousVisit
        generation++
        recordedVisit = false
        _state.update { it.copy(previousVisit = null, problem = null) }
        recompute()
        viewModelScope.launch {
            writes.withLock {
                try {
                    visitStore.clear(id)
                } catch (_: Exception) {
                    _state.update { state ->
                        if (state.connectionId == id) {
                            state.copy(
                                previousVisit = cleared,
                                problem = "I couldn't clear the visit marker on this device.",
                            )
                        } else {
                            state
                        }
                    }
                    recompute()
                }
            }
        }
    }

    fun dismissProblem() {
        _state.update { it.copy(problem = null) }
    }

    private fun recordVisit(snapshot: LiveInventory) {
        if (recordedVisit) return
        val id = connectionId ?: return
        recordedVisit = true
        val visit = snapshot.toVisit()
        val token = generation
        viewModelScope.launch {
            writes.withLock {
                if (token != generation || connectionId != id) return@withLock
                try {
                    visitStore.save(id, visit)
                } catch (_: Exception) {
                    _state.update { state ->
                        if (state.connectionId == id) {
                            state.copy(
                                problem = "This visit's marker is only in memory; " +
                                    "I couldn't save it to this device.",
                            )
                        } else {
                            state
                        }
                    }
                }
            }
        }
    }

    private fun recompute() {
        val state = _state.value
        val snapshot = inventory
        val now = nowInstant()
        val current = snapshot?.toVisit()
        _state.update {
            it.copy(
                brief = buildLabBrief(
                    inventory = snapshot,
                    inventoryFresh = fresh,
                    previousVisit = state.previousVisit,
                    currentVisit = current,
                    now = now,
                ),
            )
        }
    }
}

private fun LiveInventory.toVisit(): VisitSnapshot = VisitSnapshot(
    checkedAt = checkedAt,
    running = running,
    stopped = stopped,
    offlineNodes = nodes.count { it.status != NodeStatus.online },
)
