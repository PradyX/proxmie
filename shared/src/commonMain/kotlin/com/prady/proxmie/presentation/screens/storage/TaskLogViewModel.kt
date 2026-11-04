package com.prady.proxmie.presentation.screens.storage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.storage.TaskLogParser
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.storage.TaskLogFailure
import com.prady.proxmie.domain.storage.TaskLogLine
import com.prady.proxmie.domain.storage.TaskLogPage
import com.prady.proxmie.domain.storage.TaskLogRun
import com.prady.proxmie.domain.storage.TaskLogTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlin.time.Instant

data class TaskLogUiState(
    val target: TaskLogTarget? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val lines: List<TaskLogLine> = emptyList(),
    val total: Long = 0,
    val nextStart: Int = 0,
    val run: TaskLogRun = TaskLogRun.unknown,
    val failure: TaskLogFailure? = null,
    val message: String? = null,
    val hasMore: Boolean = false,
    val checkedAt: Instant? = null,
) {
    val visible: Boolean get() = target != null
    val truncated: Boolean get() = total > lines.size
    val empty: Boolean get() = !loading && failure == null && lines.isEmpty()
}

/**
 * One read-only task log. Opening reads the task status and the first page
 * once; "load more" reads the next page only when asked. There is no poller,
 * no resend, no cancel and no mutation of the backup or restore record.
 */
class TaskLogViewModel(
    private val live: LiveConnectionController,
    private val transport: ProxmoxTransport,
) : ViewModel() {
    private val _state = MutableStateFlow(TaskLogUiState())
    val state: StateFlow<TaskLogUiState> = _state.asStateFlow()

    private var generation = 0

    fun open(node: String, taskId: String, title: String) {
        val target = TaskLogTarget(node, taskId, title)
        try {
            TaskLogParser.taskId(node, taskId)
        } catch (_: ConnectionFailure) {
            ++generation
            _state.value = TaskLogUiState(target = target, failure = TaskLogFailure.invalid)
            return
        }
        val current = ++generation
        _state.value = TaskLogUiState(target = target, loading = true)
        viewModelScope.launch { loadFirst(current, target) }
    }

    fun refresh() {
        val target = _state.value.target ?: return
        open(target.node, target.taskId, target.title)
    }

    fun loadMore() {
        val state = _state.value
        if (state.loading || state.loadingMore || !state.hasMore) return
        val target = state.target ?: return
        val current = generation
        val start = state.nextStart
        _state.update { it.copy(loadingMore = true, message = null) }
        viewModelScope.launch {
            try {
                val page = readPage(target, start)
                if (current != generation) return@launch
                val combined = (state.lines + page.lines)
                    .distinctBy { it.number }
                    .sortedBy { it.number }
                val progressed = combined.size > state.lines.size
                _state.update {
                    it.copy(
                        loadingMore = false,
                        lines = combined,
                        total = page.total,
                        nextStart = page.nextStart,
                        hasMore = page.hasMore && progressed,
                        failure = if (page.unavailable) {
                            TaskLogFailure.expiredOrUnavailable
                        } else {
                            it.failure
                        },
                        message = when {
                            page.unavailable -> null
                            !page.hasMore -> null
                            !progressed -> "The server returned no more lines. Refresh to try again."
                            else -> "More lines loaded. Proxmie reads only when you ask."
                        },
                    )
                }
            } catch (failure: ConnectionFailure) {
                if (current != generation) return@launch
                _state.update {
                    it.copy(
                        loadingMore = false,
                        message = "The next page could not be read. ${failure.message ?: "Refresh to try again."}",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (current != generation) return@launch
                _state.update {
                    it.copy(
                        loadingMore = false,
                        message = "The next page could not be read. Refresh to try again.",
                    )
                }
            }
        }
    }

    fun close() {
        ++generation
        _state.value = TaskLogUiState()
    }

    private suspend fun loadFirst(current: Int, target: TaskLogTarget) {
        val saved = live.state.value.saved
        val token = live.activeSession
        val certificate = live.activeCertificate
        if (saved == null || token == null || certificate == null) {
            finish(current, TaskLogFailure.reconnect)
            return
        }

        var run = TaskLogRun.unknown
        var statusFailure: ConnectionFailure? = null
        try {
            val raw = transport.changeTaskStatus(
                address = saved.primary,
                token = token,
                certificate = certificate,
                node = target.node,
                taskId = target.taskId,
            )
            val plain = if (raw is JsonElement) raw.toPlain() else raw
            run = TaskLogParser.status(plain, target.node, target.taskId)
        } catch (failure: ConnectionFailure) {
            statusFailure = failure
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            statusFailure = TaskLogParser.invalid
        }

        val page = try {
            readPage(target, 0)
        } catch (failure: ConnectionFailure) {
            if (current != generation) return
            val mapped = mapFailure(failure, statusFailure)
            _state.update {
                it.copy(
                    loading = false,
                    run = run,
                    failure = mapped,
                    message = null,
                    checkedAt = nowInstant(),
                )
            }
            return
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            finish(current, TaskLogFailure.invalid)
            return
        }

        if (current != generation) return
        val failure = if (page.unavailable) TaskLogFailure.expiredOrUnavailable else null
        _state.update {
            it.copy(
                loading = false,
                lines = page.lines,
                total = page.total,
                nextStart = page.nextStart,
                run = run,
                failure = failure,
                message = when {
                    failure != null -> null
                    page.lines.isEmpty() && run == TaskLogRun.running ->
                        "The task is still running. Proxmox has not written any log lines yet."
                    page.lines.isEmpty() && run == TaskLogRun.succeeded ->
                        "The task finished with OK. Proxmox returned no log lines."
                    page.lines.isEmpty() && run == TaskLogRun.warning ->
                        "The task finished with warnings. Proxmox returned no log lines."
                    page.lines.isEmpty() && run == TaskLogRun.failed ->
                        "The task finished with an error. Proxmox returned no log lines."
                    page.lines.isEmpty() ->
                        "The server returned an empty task log."
                    statusFailure != null ->
                        "Task status could not be read. Only the server's log lines are shown."
                    run == TaskLogRun.running ->
                        "The task is still running. These lines may be partial; refresh to read newer lines."
                    run == TaskLogRun.succeeded ->
                        "The task finished with OK. These are the server's log lines."
                    run == TaskLogRun.warning ->
                        "The task finished with warnings. These are the server's log lines."
                    run == TaskLogRun.failed ->
                        "The task finished with an error. These are the server's log lines."
                    else -> null
                },
                hasMore = page.hasMore,
                checkedAt = nowInstant(),
            )
        }
    }

    private suspend fun readPage(target: TaskLogTarget, start: Int): TaskLogPage {
        val saved = live.state.value.saved ?: throw reconnectFailure()
        val token = live.activeSession ?: throw reconnectFailure()
        val certificate = live.activeCertificate ?: throw reconnectFailure()
        TaskLogParser.pageParameters(start, TaskLogParser.defaultLimit)
        val raw = transport.taskLog(
            address = saved.primary,
            token = token,
            certificate = certificate,
            node = target.node,
            taskId = target.taskId,
            start = start,
            limit = TaskLogParser.defaultLimit,
        )
        val plain = if (raw is JsonElement) raw.toPlain() else raw
        return TaskLogParser.page(plain, start, TaskLogParser.defaultLimit)
    }

    private fun finish(current: Int, failure: TaskLogFailure) {
        if (current != generation) return
        _state.update {
            it.copy(
                loading = false,
                loadingMore = false,
                failure = failure,
                message = null,
                checkedAt = nowInstant(),
            )
        }
    }

    private fun mapFailure(
        failure: ConnectionFailure,
        statusFailure: ConnectionFailure?,
    ): TaskLogFailure = when {
        failure.problem == ConnectionProblem.authentication ||
            failure.problem == ConnectionProblem.permission -> TaskLogFailure.notAuthorized
        failure.problem == ConnectionProblem.unreachable || failure.httpStatus == 595 ->
            TaskLogFailure.nodeOffline
        failure.problem == ConnectionProblem.cancelled -> TaskLogFailure.reconnect
        failure.httpStatus == 404 || failure.httpStatus == 410 || failure.httpStatus == 500 ->
            TaskLogFailure.expiredOrUnavailable
        statusFailure?.problem == ConnectionProblem.authentication ||
            statusFailure?.problem == ConnectionProblem.permission -> TaskLogFailure.notAuthorized
        else -> TaskLogFailure.invalid
    }

    private fun reconnectFailure() = ConnectionFailure(
        ConnectionProblem.cancelled,
        "Reconnect this server to read the task log.",
    )
}
