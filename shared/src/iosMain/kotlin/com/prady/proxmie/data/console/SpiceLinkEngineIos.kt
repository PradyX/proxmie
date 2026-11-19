package com.prady.proxmie.data.console

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem

/**
 * iOS has no raw-socket TLS engine for the SPICE tunnel yet. The refusal is
 * explicit so the screen reports a platform gap instead of a server error.
 */
actual fun spiceLinkEngine(): SpiceLinkEngine = SpiceLinkEngine { _, _, _ ->
    throw ConnectionFailure(
        ConnectionProblem.unsupported,
        "SPICE links need a raw TLS socket, which this iOS build does not open yet. The " +
            "endpoint check above still works.",
    )
}
