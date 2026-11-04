package com.prady.proxmie.data.journal

import com.prady.proxmie.core.network.encodeComponent
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.journal.JournalQuery

/**
 * The exact request shapes for the node journal and its permission check.
 * Node names are interpolated into the path, so they are validated here;
 * the journal query is bounded before it reaches the transport.
 */
object NodeJournalRequests {
    const val MAX_QUERY_LENGTH = 512

    private val NODE = Regex("""^[A-Za-z0-9][A-Za-z0-9-]{0,63}$""")

    /** `access/permissions?path=/nodes/{node}` — the effective Sys.Syslog check. */
    fun permissions(node: String): String {
        val safe = requireNode(node)
        return "access/permissions?path=${encodeComponent("/nodes/$safe")}"
    }

    /** `nodes/{node}/journal?…` — one bounded read, never a mutation. */
    fun journal(node: String, query: String): String {
        val safe = requireNode(node)
        if (query.isEmpty() || query.length > MAX_QUERY_LENGTH ||
            '\n' in query || '\r' in query
        ) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "The journal request was not a valid bounded read.",
            )
        }
        return "nodes/${encodeComponent(safe)}/journal?$query"
    }

    /** Encodes [query], dropping the catch-up cursor if it would exceed the cap. */
    fun query(query: JournalQuery): String {
        val encoded = encode(query.parameters())
        if (encoded.length <= MAX_QUERY_LENGTH) return encoded
        val withoutCursor = encode(query.parameters().filterNot { it.first == "startcursor" })
        if (withoutCursor.length <= MAX_QUERY_LENGTH) return withoutCursor
        throw ConnectionFailure(
            ConnectionProblem.response,
            "The journal request was not a valid bounded read.",
        )
    }

    private fun encode(parameters: List<Pair<String, String>>): String = parameters.joinToString("&") {
        (key, value) -> "${encodeComponent(key)}=${encodeComponent(value)}"
    }

    private fun requireNode(node: String): String {
        if (!NODE.matches(node)) {
            throw ConnectionFailure(ConnectionProblem.address, "Select a valid node.")
        }
        return node
    }
}
