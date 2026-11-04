package com.prady.proxmie.presentation.screens.activity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.activity.GuestActivityParser
import com.prady.proxmie.data.activity.GuestActivityRequests
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.domain.activity.GuestActivityEntry
import com.prady.proxmie.domain.activity.GuestActivityFailure
import com.prady.proxmie.domain.activity.GuestActivityQuery
import com.prady.proxmie.domain.activity.GuestActivityWindow
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the timeline screen renders; copy lives here so tests assert it. */
data class GuestActivityUiState(
    val node: String = "",
    val guestId: Long = 0,
    val guestName: String = "",
    val entries: List<GuestActivityEntry> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val failure: GuestActivityFailure? = null,
    val checkedAt: Instant? = null,
    val skipped: Int = 0,
    val capped: Boolean = false,
    val reachedEnd: Boolean = false,
    val canLoadMore: Boolean = false,
    val readCompleted: Boolean = false,
) {
    val statusLabel: String
        get() = when {
            failure != null -> failure.title
            readCompleted -> "Read-only task history"
            else -> "Reading this guest's activity…"
        }

    val entriesTitle: String
        get() {
            val flags = buildList {
                if (skipped > 0) add("partial view")
                if (capped) add("bounded")
            }
            val suffix = if (flags.isEmpty()) "" else " · ${flags.joinToString(", ")}"
            return "Recent activity$suffix · ${entries.size}"
        }

    val emptyMessage: String?
        get() = if (
            readCompleted &&
            !loading &&
            !loadingMore &&
            failure == null &&
            entries.isEmpty()
        ) {
            "The server returned no recent tasks for this guest. Older tasks may exist " +
                "beyond this window or be hidden by permissions."
        } else {
            null
        }

    val skippedNote: String?
        get() = if (skipped > 0) {
            "$skipped task row${if (skipped == 1) "" else "s"} did not match the " +
                "bounded activity shape and stayed out of this view."
        } else {
            null
        }

    val endNote: String?
        get() = if (
            readCompleted &&
            failure == null &&
            entries.isNotEmpty() &&
            !canLoadMore
        ) {
            "No older tasks were returned in this window. The server may keep more beyond it."
        } else {
            null
        }
}

/**
 * One guest's read-only task-cache timeline. Opening reads the newest page;
 * loading older rows and refreshing are explicit. There is no poller, export
 * or mutation, and no request is retried automatically.
 */
class GuestActivityViewModel(
    private val live: LiveConnectionController,
    private val transport: ProxmoxTransport,
) : ViewModel() {
    private val _state = MutableStateFlow(GuestActivityUiState())
    val state: StateFlow<GuestActivityUiState> = _state.asStateFlow()

    private var generation = 0
    private var identity: String? = null
    private var window = GuestActivityWindow()
    private var nextStart = 0
    private var skippedTotal = 0
    private var loadedOnce = false
    private var reachedEnd = false

    fun load(node: String, guestId: Long, guestName: String, force: Boolean = false) {
        val currentState = _state.value
        if (!force && currentState.loading && currentState.node == node && currentState.guestId == guestId) {
            return
        }
        val saved = live.state.value.saved
        val token = live.activeSession
        val certificate = live.activeCertificate
        val targetChanged = currentState.node != node || currentState.guestId != guestId
        if (saved == null || token == null || certificate == null) {
            ++generation
            _state.value = if (targetChanged) {
                GuestActivityUiState(
                    node = node,
                    guestId = guestId,
                    guestName = guestName,
                    failure = GuestActivityFailure.reconnect,
                    readCompleted = true,
                )
            } else {
                currentState.copy(
                    node = node,
                    guestId = guestId,
                    guestName = guestName,
                    loading = false,
                    loadingMore = false,
                    failure = GuestActivityFailure.reconnect,
                    readCompleted = true,
                    canLoadMore = false,
                )
            }
            return
        }

        val key = "${saved.id}|$node|$guestId"
        if (identity != key) {
            identity = key
            window = GuestActivityWindow()
            nextStart = 0
            skippedTotal = 0
            loadedOnce = false
            reachedEnd = false
        }
        val current = ++generation
        val base = if (targetChanged) {
            GuestActivityUiState(node = node, guestId = guestId, guestName = guestName)
        } else {
            currentState
        }
        _state.value = base.copy(
            node = node,
            guestId = guestId,
            guestName = guestName,
            loading = true,
            loadingMore = false,
            failure = null,
            canLoadMore = false,
        )
        viewModelScope.launch {
            read(current, node, guestId, saved.primary, token, certificate, start = 0, more = false)
        }
    }

    fun refresh() {
        val current = _state.value
        if (current.node.isEmpty()) return
        load(current.node, current.guestId, current.guestName, force = true)
    }

    fun loadMore() {
        val currentState = _state.value
        if (currentState.loading ||
            currentState.loadingMore ||
            currentState.failure != null ||
            !currentState.canLoadMore
        ) {
            return
        }
        val saved = live.state.value.saved ?: return
        val token = live.activeSession ?: return
        val certificate = live.activeCertificate ?: return
        val current = ++generation
        _state.value = currentState.copy(loadingMore = true, failure = null)
        viewModelScope.launch {
            read(
                current,
                currentState.node,
                currentState.guestId,
                saved.primary,
                token,
                certificate,
                start = nextStart,
                more = true,
            )
        }
    }

    private suspend fun read(
        current: Int,
        node: String,
        guestId: Long,
        address: com.prady.proxmie.domain.companion.ServerAddress,
        token: com.prady.proxmie.domain.connections.RequestAuthentication,
        certificate: com.prady.proxmie.domain.connections.CertificateDetails,
        start: Int,
        more: Boolean,
    ) {
        try {
            val query = GuestActivityQuery(
                guestId = guestId,
                start = start,
                limit = GuestActivityRequests.pageSize,
            )
            val raw = transport.guestActivity(
                address = address,
                token = token,
                certificate = certificate,
                node = node,
                guestId = guestId,
                start = query.start,
                limit = query.limit,
            )
            if (current != generation) return
            val page = GuestActivityParser.parse(raw, node, guestId, query)
            window = window.merge(page.entries)
            if (more) {
                nextStart = page.nextStart
                skippedTotal += page.skipped
                reachedEnd = page.reachedEnd
            } else {
                if (loadedOnce) {
                    nextStart = maxOf(nextStart, page.nextStart)
                    reachedEnd = reachedEnd || page.reachedEnd
                } else {
                    nextStart = page.nextStart
                    reachedEnd = page.reachedEnd
                }
                skippedTotal = page.skipped
            }
            if (page.rawCount == 0) reachedEnd = true
            loadedOnce = true
            _state.value = GuestActivityUiState(
                node = node,
                guestId = guestId,
                guestName = _state.value.guestName,
                entries = window.entries,
                loading = false,
                loadingMore = false,
                failure = null,
                checkedAt = nowInstant(),
                skipped = skippedTotal,
                capped = window.capped,
                reachedEnd = reachedEnd,
                canLoadMore = !reachedEnd && !window.capped,
                readCompleted = true,
            )
        } catch (failure: ConnectionFailure) {
            if (current != generation) return
            finish(map(failure))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (current != generation) return
            finish(GuestActivityFailure.unreadable)
        }
    }

    private fun finish(failure: GuestActivityFailure) {
        val state = _state.value
        _state.value = state.copy(
            loading = false,
            loadingMore = false,
            failure = failure,
            // A failed refresh keeps the last successful rows visible; the
            // failure banner says they are the last known read.
            readCompleted = true,
            canLoadMore = false,
        )
    }

    private fun map(failure: ConnectionFailure): GuestActivityFailure = when (failure.problem) {
        ConnectionProblem.permission,
        ConnectionProblem.authentication,
        -> GuestActivityFailure.notAuthorized
        ConnectionProblem.unreachable -> GuestActivityFailure.guestOffline
        ConnectionProblem.cancelled -> GuestActivityFailure.reconnect
        else -> GuestActivityFailure.unreadable
    }
}
