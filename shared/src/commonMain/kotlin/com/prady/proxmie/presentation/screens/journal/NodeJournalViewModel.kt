package com.prady.proxmie.presentation.screens.journal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.companion.JournalEvidenceStore
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.journal.JournalParser
import com.prady.proxmie.data.journal.NodeJournalRequests
import com.prady.proxmie.domain.connections.AuthenticationMethod
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.journal.JournalEntry
import com.prady.proxmie.domain.journal.JournalFinding
import com.prady.proxmie.domain.journal.JournalQuery
import com.prady.proxmie.domain.journal.JournalViewFilter
import com.prady.proxmie.domain.journal.JournalWindow
import com.prady.proxmie.domain.companion.journalEvidenceOf
import com.prady.proxmie.domain.journal.classifyJournal
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

/** Distinct user-facing journal failures. Permission is never zero errors. */
enum class JournalFailure(val title: String, val message: String) {
    permission(
        "Not monitored.",
        "This sign-in cannot read the node journal. Logs are not monitored here — " +
            "this is not a report of zero errors.",
    ),
    notAuthorized(
        "Not authorized.",
        "The server denied this journal read. Review the permissions assigned to this sign-in.",
    ),
    nodeOffline(
        "Node offline.",
        "The node did not answer. The journal read was not completed.",
    ),
    unreadable(
        "The last read failed.",
        "The node journal could not be read as a bounded list. Its content stays " +
            "unknown rather than guessed.",
    ),
    reconnect(
        "Reconnect to read the journal.",
        "Reconnect this server before reading the node journal.",
    ),
}

/**
 * Everything the journal screen renders. The computed properties are the
 * screen contract, kept here so the HTTP-path test can assert the same text
 * a user sees instead of re-deriving it.
 */
data class NodeJournalUiState(
    val node: String = "",
    val connectionId: String? = null,
    val entries: List<JournalEntry> = emptyList(),
    val findings: List<JournalFinding> = emptyList(),
    /** True only when the endpoint answered for this node and user. */
    val monitored: Boolean = false,
    /** True when the effective Sys.Syslog permission was observed. */
    val permissionChecked: Boolean = false,
    val partial: Boolean = false,
    val loading: Boolean = false,
    val failure: JournalFailure? = null,
    val checkedAt: Instant? = null,
    val skipped: Int = 0,
    val capped: Boolean = false,
    val bootId: String? = null,
    val authenticationMethod: AuthenticationMethod? = null,
    val filter: JournalViewFilter = JournalViewFilter(),
) {
    /** Client-side view of the bounded window; never changes the window. */
    val visibleEntries: List<JournalEntry> get() = filter.apply(entries)

    /** The screen caps rendered rows without dropping them from the window. */
    val displayedEntries: List<JournalEntry> get() = visibleEntries.take(MAX_VISIBLE)

    val kernelObservations: List<JournalEntry> get() = entries.filter { it.kernel }

    val statusLabel: String
        get() = when {
            failure != null -> failure.title
            monitored -> "Monitored · bounded read"
            permissionChecked -> "Not monitored · missing journal permission"
            else -> "Checking journal access…"
        }

    val entriesTitle: String
        get() {
            val flags = buildList {
                if (partial) add("partial window")
                if (capped) add("bounded")
            }
            val suffix = if (flags.isEmpty()) "" else " · ${flags.joinToString(", ")}"
            val shown = if (visibleEntries.size == entries.size) {
                entries.size.toString()
            } else {
                "${visibleEntries.size} of ${entries.size}"
            }
            return "Recent entries$suffix · $shown"
        }

    val emptyMessage: String?
        get() = when {
            loading || failure != null -> null
            entries.isEmpty() -> "The read returned no entries for this window. This is what " +
                "the endpoint answered, not a promise that nothing was logged before it."
            visibleEntries.isEmpty() -> "No entries match the current filters. The window " +
                "itself is not empty."
            else -> null
        }

    val overflowMessage: String?
        get() = if (visibleEntries.size > MAX_VISIBLE) {
            "${visibleEntries.size - MAX_VISIBLE} older matching entries kept out of this view."
        } else {
            null
        }

    val skippedNote: String?
        get() = if (skipped > 0) {
            "$skipped record${if (skipped == 1) "" else "s"} did not fit the bounded " +
                "journal shape and stayed out of this view."
        } else {
            null
        }

    companion object {
        const val MAX_VISIBLE = 120
    }
}

/**
 * One node's bounded journal read. Opening reads the effective permission and
 * then one page; every later read is explicit. There is no poller, no export
 * and no mutation. A missing Sys.Syslog grant renders as not monitored, never
 * as zero errors.
 */
class NodeJournalViewModel(
    private val live: LiveConnectionController,
    private val transport: ProxmoxTransport,
    private val journalEvidence: JournalEvidenceStore,
) : ViewModel() {
    private val _state = MutableStateFlow(NodeJournalUiState())
    val state: StateFlow<NodeJournalUiState> = _state.asStateFlow()

    private var generation = 0
    private var identity: String? = null
    private var window = JournalWindow()

    fun load(node: String, force: Boolean = false) {
        val currentState = _state.value
        if (!force && currentState.loading && currentState.node == node) return

        val saved = live.state.value.saved
        val token = live.activeSession
        val certificate = live.activeCertificate
        if (saved == null || token == null || certificate == null) {
            ++generation
            commit(
                NodeJournalUiState(
                    node = node,
                    failure = JournalFailure.reconnect,
                    checkedAt = nowInstant(),
                    filter = currentState.filter,
                ),
            )
            return
        }

        if (identity != saved.id) {
            identity = saved.id
            journalEvidence.record(null)
            window = JournalWindow()
        }
        val current = ++generation
        val previous = currentState.takeIf { it.node == node && it.connectionId == saved.id }
        commit(
            NodeJournalUiState(
                node = node,
                connectionId = saved.id,
                loading = true,
                monitored = previous?.monitored == true,
                permissionChecked = false,
                filter = currentState.filter,
                authenticationMethod = saved.authenticationMethod,
            ),
        )
        viewModelScope.launch { read(current, node, saved.authenticationMethod) }
    }

    /** Publish each settled state so Home's brief sees the same journal read. */
    private fun commit(next: NodeJournalUiState) {
        // A loading state carries neither new findings nor a read timestamp.
        if (next.loading) {
            _state.value = next
            return
        }
        val prior = journalEvidence.state.value
        val failedWithPrior = next.failure != null &&
            next.failure != JournalFailure.permission &&
            next.findings.isEmpty() &&
            prior != null &&
            prior.connectionId == next.connectionId &&
            prior.node == next.node
        // A failed refresh is not proof that the last good read disappeared;
        // keep that observation for Home instead of publishing "not monitored".
        if (!failedWithPrior) {
            // Record before settling so an observer that sees a completed read
            // can always read the evidence for that same read.
            journalEvidence.record(
                journalEvidenceOf(
                    connectionId = next.connectionId,
                    node = next.node,
                    monitored = next.monitored,
                    permissionChecked = next.permissionChecked,
                    findings = next.findings.size,
                    checkedAt = next.checkedAt,
                ),
            )
        }
        _state.value = next
    }

    fun refresh() {
        val node = _state.value.node
        if (node.isNotEmpty()) load(node, force = true)
    }

    fun updateFilter(filter: JournalViewFilter) {
        if (filter == _state.value.filter) return
        commit(_state.value.copy(filter = filter))
    }

    private suspend fun read(current: Int, node: String, method: AuthenticationMethod?) {
        val saved = live.state.value.saved
        val token = live.activeSession
        val certificate = live.activeCertificate
        if (saved == null || token == null || certificate == null) {
            finish(current, JournalFailure.reconnect, node, method, monitored = false)
            return
        }
        try {
            val granted = try {
                syslogGranted(
                    transport.nodePermissions(saved.primary, token, certificate, node),
                    node,
                )
            } catch (failure: ConnectionFailure) {
                // An observed denial is an honest absence of evidence, not a
                // claim about the journal. A server error is not a denial: it
                // stays an unreadable probe rather than "not monitored".
                when (failure.problem) {
                    ConnectionProblem.permission,
                    ConnectionProblem.unsupported,
                    -> false
                    else -> throw failure
                }
            }
            if (current != generation) return
            if (!granted) {
                commit(
                    NodeJournalUiState(
                        node = node,
                        connectionId = saved.id,
                        monitored = false,
                        permissionChecked = true,
                        checkedAt = nowInstant(),
                        failure = JournalFailure.permission,
                        authenticationMethod = method,
                        filter = _state.value.filter,
                    ),
                )
                return
            }

            val query = JournalQuery(lastLines = READ_LINES, startCursor = window.lastCursor)
            val raw = transport.nodeJournal(
                address = saved.primary,
                token = token,
                certificate = certificate,
                node = node,
                query = NodeJournalRequests.query(query),
            )
            if (current != generation) return
            val page = JournalParser.parse(raw, monitored = true)
            window = window.merge(page)
            commit(
                NodeJournalUiState(
                    node = node,
                    connectionId = saved.id,
                    entries = window.entries,
                    findings = classifyJournal(window.entries),
                    monitored = true,
                    permissionChecked = true,
                    partial = window.partial,
                    capped = window.capped,
                    bootId = window.bootId,
                    checkedAt = nowInstant(),
                    skipped = page.skipped,
                    authenticationMethod = method,
                    filter = _state.value.filter,
                ),
            )
        } catch (failure: ConnectionFailure) {
            if (current != generation) return
            finish(current, map(failure), node, method, monitored = false)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (current != generation) return
            finish(current, JournalFailure.unreadable, node, method, monitored = false)
        }
    }

    private fun finish(
        current: Int,
        failure: JournalFailure,
        node: String,
        method: AuthenticationMethod?,
        monitored: Boolean,
    ) {
        if (current != generation) return
        commit(
            NodeJournalUiState(
                node = node,
                connectionId = _state.value.connectionId,
                failure = failure,
                checkedAt = nowInstant(),
                authenticationMethod = method,
                filter = _state.value.filter,
                monitored = monitored,
            ),
        )
    }

    private fun map(failure: ConnectionFailure): JournalFailure = when (failure.problem) {
        // A 403 from the journal itself, after the permission check, is a
        // denied read. "Not monitored" is reserved for an observed missing grant.
        ConnectionProblem.permission -> JournalFailure.notAuthorized
        ConnectionProblem.authentication -> JournalFailure.notAuthorized
        ConnectionProblem.unreachable -> JournalFailure.nodeOffline
        ConnectionProblem.cancelled -> JournalFailure.reconnect
        else -> JournalFailure.unreadable
    }

    /** Mirrors Flutter: only an observed 0/1/boolean grant counts as monitored. */
    private fun syslogGranted(permissions: Any?, node: String): Boolean {
        val exact = (permissions as? Map<*, *>)?.get("/nodes/$node") as? Map<*, *>
            ?: return false
        if (!exact.containsKey("Sys.Syslog")) return false
        return when (val value = exact["Sys.Syslog"]) {
            is Boolean -> true
            is Number -> value.toDouble() == 0.0 || value.toDouble() == 1.0
            else -> false
        }
    }

    private companion object {
        /** Each read takes the newest 400 lines; the window caps at 600. */
        const val READ_LINES = 400
    }
}
