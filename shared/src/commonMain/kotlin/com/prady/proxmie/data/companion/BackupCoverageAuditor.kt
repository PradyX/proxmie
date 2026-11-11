package com.prady.proxmie.data.companion

import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.storage.BackupActivityParser
import com.prady.proxmie.domain.companion.BriefBackupCoverage
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.storage.BackupActivity
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** Coverage plus the page tasks retained for Home's task ledger. */
data class BackupAudit(
    val coverage: List<BriefBackupCoverage>,
    val tasks: List<BackupActivity>,
)

/**
 * The per-node half of Flutter's backup observer. It reads bounded task pages
 * from the server, requires an exact `Sys.Audit` grant for the node, and only
 * calls a window complete when every page drained without an unreadable row.
 *
 * At most two online nodes are audited per read, matching Flutter's foreground
 * budget; the rest stay explicitly incomplete so a later read can fill them in
 * without ever claiming full coverage early. A missing inventory or an empty
 * node list is unknown, not proof that there are no backups.
 *
 * Page tasks are retained across reads, as Flutter's observer does, so Home's
 * recent-task ledger can show the same evidence as the brief.
 */
class BackupCoverageAuditor(
    private val transport: ProxmoxTransport,
    private val parser: BackupActivityParser,
    private val maxNodes: Int = 2,
) {
    private data class Catchup(
        val from: Instant,
        val until: Instant,
        var offset: Int = 0,
        var partial: Boolean = false,
        var oldest: Instant? = null,
    )

    private var nodeOffset = 0
    private var connectionId: String? = null
    private val catchup = mutableMapOf<String, Catchup>()
    private val tasks = mutableMapOf<String, BackupActivity>()

    suspend fun audit(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        inventory: LiveInventory?,
        checkedAt: Instant,
    ): BackupAudit {
        if (this.connectionId != connectionId) {
            this.connectionId = connectionId
            nodeOffset = 0
            catchup.clear()
            tasks.clear()
        }
        val nodes = inventory?.nodes
            ?.asSequence()
            ?.filter { it.status == NodeStatus.online }
            ?.map { it.name }
            ?.distinct()
            ?.sorted()
            ?.toList()
            .orEmpty()
        if (nodes.isEmpty()) {
            return BackupAudit(
                coverage = listOf(BriefBackupCoverage(complete = false, through = checkedAt)),
                tasks = tasksSnapshot(),
            )
        }

        val selectedCount = minOf(maxNodes.coerceAtLeast(0), nodes.size)
        if (selectedCount == 0) {
            return BackupAudit(
                coverage = nodes.map { BriefBackupCoverage(false, it, checkedAt, checkedAt) },
                tasks = tasksSnapshot(),
            )
        }
        val selected = List(selectedCount) {
            nodes[(nodeOffset + it) % nodes.size]
        }.toSet()
        nodeOffset = (nodeOffset + selectedCount) % nodes.size

        val from = checkedAt - WINDOW
        val coverage = nodes.map { node ->
            if (node in selected) {
                auditNode(
                    address = address,
                    token = token,
                    certificate = certificate,
                    node = node,
                    from = from,
                    until = checkedAt,
                    inventoryPartial = inventory?.partial == true,
                )
            } else {
                // This node has not been read yet, so its history is unknown.
                BriefBackupCoverage(false, node, checkedAt, checkedAt)
            }
        }
        return BackupAudit(coverage = coverage, tasks = tasksSnapshot())
    }

    private suspend fun auditNode(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        from: Instant,
        until: Instant,
        inventoryPartial: Boolean,
    ): BriefBackupCoverage {
        val incomplete = BriefBackupCoverage(false, node, from, until)
        val window = catchup.getOrPut(node) { Catchup(from = from, until = until) }
        try {
            // An active page is fresh evidence, while archive pages resume the
            // same bounded window across foreground ticks.
            val active = page(
                address,
                token,
                certificate,
                node,
                "active",
                0,
                until - ACTIVE_WINDOW,
                until,
            )
            retain(active.tasks)
            window.partial = window.partial || active.partial || active.rowCount >= PAGE_LIMIT
            var pages = 0
            var drained = false
            while (pages < MAX_PAGES) {
                val page = page(
                    address,
                    token,
                    certificate,
                    node,
                    "archive",
                    window.offset,
                    window.from,
                    window.until,
                )
                retain(page.tasks)
                for (task in page.tasks) {
                    val started = task.startedAt ?: continue
                    val oldest = window.oldest
                    if (oldest == null || started < oldest) window.oldest = started
                }
                window.partial = window.partial || page.partial
                window.offset += page.rowCount
                pages++
                if (page.rowCount < PAGE_LIMIT) {
                    drained = true
                    break
                }
                if (window.offset >= MAX_OFFSET) break
            }
            val complete = drained &&
                !window.partial &&
                !inventoryPartial &&
                hasAuditPermission(address, token, certificate, node)
            val coverage = BriefBackupCoverage(
                complete = complete,
                node = node,
                from = window.oldest ?: window.from,
                through = window.until,
            )
            if (drained || window.offset >= MAX_OFFSET) catchup.remove(node)
            return coverage
        } catch (failure: ConnectionFailure) {
            // A missing permission is evidence of an unknown window, not a
            // reason to discard the other node's answer. Transport failures
            // still abort so stale evidence is never presented as fresh.
            if (failure.problem == ConnectionProblem.permission ||
                failure.problem == ConnectionProblem.response
            ) {
                return incomplete
            }
            throw failure
        }
    }

    private suspend fun page(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        source: String,
        start: Int,
        from: Instant,
        until: Instant,
    ) = parser.parsePage(
        transport.nodeBackupTasks(
            address = address,
            token = token,
            certificate = certificate,
            node = node,
            source = source,
            start = start,
            limit = PAGE_LIMIT,
            since = from,
            until = until,
        ),
        node,
    )

    private fun retain(pageTasks: List<BackupActivity>) {
        for (task in pageTasks) {
            tasks[task.taskId] = task
        }
    }

    private fun tasksSnapshot(): List<BackupActivity> {
        val kept = tasks.values
            .sortedWith(
                compareByDescending<BackupActivity> {
                    it.startedAt?.toEpochMilliseconds() ?: -1L
                }.thenBy { it.taskId },
            )
            .take(MAX_TASKS)
        tasks.clear()
        for (task in kept) tasks[task.taskId] = task
        return kept
    }

    private suspend fun hasAuditPermission(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Boolean {
        val payload = transport.nodePermissions(address, token, certificate, node) as? Map<*, *>
            ?: return false
        val exact = payload.entry("/nodes/$node") as? Map<*, *> ?: return false
        return when (val value = exact.entry("Sys.Audit")) {
            null -> false
            is Boolean -> true
            is Number -> value.toDouble() == 0.0 || value.toDouble() == 1.0
            else -> false
        }
    }

    private fun Map<*, *>.entry(key: String): Any? =
        entries.firstOrNull { it.key == key }?.value

    private companion object {
        const val PAGE_LIMIT = 50
        const val MAX_PAGES = 3
        const val MAX_OFFSET = 10_000
        const val MAX_TASKS = 128
        val WINDOW = 8.days
        val ACTIVE_WINDOW = 30.days
    }
}
