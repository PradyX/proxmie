package com.prady.proxmie.presentation.screens.maintenance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.companion.MaintenanceStore
import com.prady.proxmie.domain.companion.MaintenanceWindow
import com.prady.proxmie.domain.connections.SavedConnection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Instant

data class MaintenanceUiState(
    val connectionId: String? = null,
    val windows: List<MaintenanceWindow> = emptyList(),
    val loading: Boolean = false,
    val ready: Boolean = false,
    val problem: String? = null,
)

/**
 * Windows belong to the active saved connection. The list is loaded once per
 * connection, a change made while that read is in flight wins, and every
 * change is written through one serialised save. A failed write keeps the
 * change visible and says it is only in memory rather than silently claiming
 * it was stored.
 */
class MaintenanceViewModel(
    private val store: MaintenanceStore,
) : ViewModel() {
    private val _state = MutableStateFlow(MaintenanceUiState())
    val state: StateFlow<MaintenanceUiState> = _state.asStateFlow()

    private val saves = Mutex()
    private var connectionId: String? = null
    private var generation = 0

    fun bind(saved: SavedConnection?) {
        val nextId = saved?.id
        if (nextId == connectionId) return
        connectionId = nextId
        val load = ++generation
        if (nextId == null) {
            _state.value = MaintenanceUiState()
            return
        }
        _state.value = MaintenanceUiState(connectionId = nextId, loading = true)
        viewModelScope.launch {
            val windows = try {
                store.load(nextId)
            } catch (_: Exception) {
                null
            }
            if (load != generation || connectionId != nextId) return@launch
            _state.value = MaintenanceUiState(
                connectionId = nextId,
                windows = windows.orEmpty(),
                ready = windows != null,
                problem = if (windows == null) {
                    "I couldn't read this connection's maintenance windows."
                } else {
                    null
                },
            )
        }
    }

    /** Returns false, with [state] carrying the reason, when nothing was added. */
    fun plan(
        title: String,
        note: String?,
        expiresAt: Instant,
        steps: List<String>,
    ): Boolean {
        val state = _state.value
        val connectionId = state.connectionId ?: return fail("Connect to a server first.")
        if (state.windows.size >= MaintenanceWindow.MaxWindows) {
            return fail("One connection can carry at most five windows.")
        }
        val now = nowInstant()
        val window = MaintenanceWindow.parse(
            id = MaintenanceWindow.newId(now),
            title = title,
            note = note,
            startsAt = null,
            expiresAt = expiresAt,
            now = now,
            steps = steps,
        ) ?: return fail(
            "A window needs a name (80 characters or less), a future expiry, " +
                "a note under 400 characters and at most 10 steps of 120 " +
                "characters each.",
        )
        commit(connectionId, state.windows + window)
        return true
    }

    fun remove(id: String) {
        val state = _state.value
        val connectionId = state.connectionId ?: return
        if (state.windows.none { it.id == id }) return
        commit(connectionId, state.windows.filterNot { it.id == id })
    }

    /** Works on expired windows too: the checklist is how a window closes out. */
    fun toggleStep(windowId: String, stepId: String) {
        val state = _state.value
        val connectionId = state.connectionId ?: return
        var changed = false
        val next = state.windows.map { window ->
            if (window.id != windowId) return@map window
            val steps = window.steps.map { step ->
                if (step.id == stepId) {
                    changed = true
                    step.toggled()
                } else {
                    step
                }
            }
            window.withSteps(steps)
        }
        if (!changed) return
        commit(connectionId, next)
    }

    fun dismissProblem() {
        _state.update { it.copy(problem = null) }
    }

    private fun fail(message: String): Boolean {
        _state.update { it.copy(problem = message) }
        return false
    }

    private fun commit(connectionId: String, windows: List<MaintenanceWindow>) {
        generation++
        _state.update { it.copy(windows = windows) }
        viewModelScope.launch {
            saves.withLock {
                try {
                    store.save(connectionId, windows)
                } catch (_: Exception) {
                    _state.update { state ->
                        if (state.connectionId == connectionId) {
                            state.copy(
                                problem = "This change is only in memory; " +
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
}
