package com.prady.proxmie.data.inventory

import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.common.UiText
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.toPlain
import com.prady.proxmie.data.demo.DemoMode
import com.prady.proxmie.data.monitoring.GuestStatusParser
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.inventory.GuestLiveStatus
import com.prady.proxmie.domain.operations.GuestTarget
import kotlinx.serialization.json.JsonElement
import kotlin.time.Instant

/** The one-guest read the detail page polls, kept small so it can be faked. */
interface GuestLiveSource {
    suspend fun read(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Result<GuestLiveStatus>
}

/**
 * `nodes/{node}/{qemu|lxc}/{vmid}/status/current` for the detail page.
 *
 * Deliberately uncached: this read is polled every two seconds while the page
 * is open, and a cache would only replay the previous answer. It is one small
 * payload about one guest, not the cluster inventory, so it does not replace
 * the cached read the rest of the app shares.
 */
class GuestLiveRepository(
    private val transport: ProxmoxTransport,
    private val parser: GuestStatusParser,
    private val clock: () -> Instant = ::nowInstant,
) : GuestLiveSource {

    override suspend fun read(
        connectionId: String,
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Result<GuestLiveStatus> {
        if (!target.valid) {
            return Result.Error(UiText.Dynamic("Select a valid guest."))
        }
        if (DemoMode.isDemoConnection(connectionId)) {
            return Result.Success(DemoMode.guestStatus(target, clock()))
        }
        return try {
            val raw = transport.guestStatus(address, token, certificate, target)
            val plain = if (raw is JsonElement) raw.toPlain() else raw
            Result.Success(parser.status(plain, target, clock()))
        } catch (failure: ConnectionFailure) {
            Result.Error(
                UiText.Dynamic(failure.message ?: "The guest did not answer."),
                failure,
            )
        } catch (_: Exception) {
            Result.Error(UiText.Dynamic(UNREADABLE))
        }
    }

    private companion object {
        private const val UNREADABLE =
            "The server did not return this guest's current status. Check the server and reverse proxy."
    }
}
