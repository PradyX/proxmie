package com.prady.proxmie.data.activity

import com.prady.proxmie.core.network.encodeComponent
import com.prady.proxmie.domain.activity.GuestActivityQuery
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem

/**
 * The exact guest task-cache request. The node and guest bounds are enforced
 * here so no caller can build an unbounded or cross-guest read.
 *
 * Proxmox documents `GET nodes/{node}/tasks` with `vmid`, `start` and `limit`;
 * the response is the node's recent task cache, not a complete audit log.
 */
object GuestActivityRequests {
    const val pageSize: Int = 50
    const val maxLimit: Int = 50
    const val maxStart: Int = 10_000
    const val minGuestId: Long = 100
    const val maxGuestId: Long = 999_999_999

    private val NODE = Regex("""^[A-Za-z0-9][A-Za-z0-9-]{0,63}$""")

    fun list(node: String, query: GuestActivityQuery): String {
        if (!NODE.matches(node) ||
            query.guestId !in minGuestId..maxGuestId ||
            query.start < 0 ||
            query.start > maxStart ||
            query.limit !in 1..maxLimit
        ) {
            throw ConnectionFailure(
                ConnectionProblem.address,
                "Select a valid guest and a bounded activity window.",
            )
        }
        return "nodes/${encodeComponent(node)}/tasks" +
            "?vmid=${query.guestId}&start=${query.start}&limit=${query.limit}"
    }
}
