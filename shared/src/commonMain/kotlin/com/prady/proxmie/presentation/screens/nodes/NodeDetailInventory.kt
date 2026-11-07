package com.prady.proxmie.presentation.screens.nodes

import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.storage.StorageMount

/**
 * The inventory slice Flutter's node page shows: this node's identity, every
 * guest that lives on it and its mounts. Guest counts exclude templates, while
 * the guest list itself keeps them so a template is never silently hidden.
 */
data class NodeDetailInventory(
    val node: LiveNode?,
    val guests: List<LiveGuest>,
    val mounts: List<StorageMount>,
    val allVisibleGuests: Int,
    val running: Int,
    val stopped: Int,
    val fresh: Boolean,
) {
    val nodeVisible: Boolean get() = node != null

    /**
     * A fresh cluster read is not enough for a power action: an offline node's
     * rows are last known even when the surrounding inventory read succeeded.
     */
    val actionsFresh: Boolean get() = fresh && node?.status == NodeStatus.online

    companion object {
        /**
         * Null means the cluster inventory itself is unknown. An inventory
         * without this node is a real answer, not an empty one.
         */
        fun from(
            node: String,
            snapshot: LiveInventory?,
            fresh: Boolean,
        ): NodeDetailInventory? {
            if (snapshot == null) return null
            val guests = snapshot.guests.filter { it.node == node }
            return NodeDetailInventory(
                node = snapshot.nodes.firstOrNull { it.name == node },
                guests = guests,
                mounts = snapshot.storages.filter { it.target.node == node },
                allVisibleGuests = snapshot.guests.count { !it.template },
                running = guests.count {
                    !it.template && it.status == GuestStatus.running
                },
                stopped = guests.count {
                    !it.template && it.status == GuestStatus.stopped
                },
                fresh = fresh,
            )
        }
    }
}
