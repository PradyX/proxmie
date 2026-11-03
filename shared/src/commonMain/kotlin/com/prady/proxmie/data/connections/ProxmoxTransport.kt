package com.prady.proxmie.data.connections

import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.connections.SecondFactor
import com.prady.proxmie.domain.connections.SecondFactorChallenge
import com.prady.proxmie.domain.connections.TicketAuthentication

/**
 * 1:1 with Flutter's `ProxmoxTransport` core (auth + reads). Feature
 * endpoints (backups, guests, tasks, consoles, scripts) join per slice.
 * Kotlin coroutine cancellation replaces Dio's `CancelToken`.
 */
interface ProxmoxTransport {
    suspend fun inspect(
        address: ServerAddress,
        expectedFingerprint: String? = null,
    ): CertificateDetails

    suspend fun login(
        address: ServerAddress,
        credential: PasswordCredential,
        certificate: CertificateDetails,
    ): TicketAuthentication

    suspend fun completeSecondFactor(
        address: ServerAddress,
        challenge: SecondFactorChallenge,
        factor: SecondFactor,
        code: String,
        certificate: CertificateDetails,
    ): TicketAuthentication

    suspend fun renew(
        address: ServerAddress,
        session: TicketAuthentication,
        certificate: CertificateDetails,
    ): TicketAuthentication

    suspend fun read(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Map<String, Any?>

    /** Authenticated, read-only inventory. The origin and leaf are already verified. */
    suspend fun resources(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any?

    /**
     * The same inventory before decoding, so the offline cache can store the
     * server's own payload instead of a lossy model round-trip.
     */
    suspend fun resourcesJson(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): kotlinx.serialization.json.JsonElement
}
