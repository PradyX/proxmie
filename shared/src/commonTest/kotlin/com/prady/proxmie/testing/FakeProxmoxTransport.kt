package com.prady.proxmie.testing

import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.connections.SecondFactor
import com.prady.proxmie.domain.connections.SecondFactorChallenge
import com.prady.proxmie.domain.connections.TicketAuthentication
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestOperation
import com.prady.proxmie.domain.operations.GuestTarget
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlin.time.Instant

val FAKE_CERT = CertificateDetails(
    fingerprint = "d".repeat(64),
    subject = "Synthetic test endpoint",
    issuer = "Synthetic test issuer",
    validFrom = Instant.parse("2020-01-01T00:00:00Z"),
    validUntil = Instant.parse("2100-01-01T00:00:00Z"),
)

/** The version and permission payload a real server returns for `read`. */
fun fixtureReadData(): Map<String, Any?> = mapOf(
    "version" to mapOf("version" to "9.1.2", "release" to "9.1"),
    "permissions" to mapOf("/" to mapOf("Sys.Audit" to 1)),
)

/**
 * One configurable transport for every test, so a new endpoint only has to be
 * implemented once and never silently diverges between fakes.
 */
class FakeProxmoxTransport(
    var resourcesPayload: JsonElement = JsonNull,
) : ProxmoxTransport {
    var failEverything: ConnectionFailure? = null
    var failAction: ConnectionFailure? = null
    var failTrack: ConnectionFailure? = null
    var nodeStatusPayload: Any? = null
    var storageContentPayload: Any? = null
    var preflightPayload: Any? = null
    var actionPayload: Any? = null
    var taskStatusPayload: Any? = null

    var resourcesCalls = 0
    var actionCalls = 0
    var trackCalls = 0
    var actionBodies = mutableListOf<GuestAction>()

    private fun guard() {
        failEverything?.let { throw it }
    }

    override suspend fun inspect(address: ServerAddress, expectedFingerprint: String?) = FAKE_CERT

    override suspend fun login(
        address: ServerAddress,
        credential: PasswordCredential,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()

    override suspend fun completeSecondFactor(
        address: ServerAddress,
        challenge: SecondFactorChallenge,
        factor: SecondFactor,
        code: String,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()

    override suspend fun renew(
        address: ServerAddress,
        session: TicketAuthentication,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()

    override suspend fun read(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Map<String, Any?> {
        guard()
        return fixtureReadData()
    }

    override suspend fun resources(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any? = resourcesJson(address, token, certificate)

    override suspend fun resourcesJson(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): JsonElement {
        resourcesCalls++
        guard()
        return resourcesPayload
    }

    override suspend fun nodeStatus(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
    ): Any? {
        guard()
        return nodeStatusPayload
    }

    override suspend fun storageContent(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        node: String,
        storage: String,
    ): Any? {
        guard()
        return storageContentPayload
    }

    override suspend fun guestPreflight(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
    ): Any? {
        guard()
        return preflightPayload
    }

    override suspend fun guestAction(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        target: GuestTarget,
        action: GuestAction,
    ): Any? {
        actionCalls++
        actionBodies.add(action)
        failAction?.let { throw it }
        guard()
        return actionPayload
    }

    override suspend fun taskStatus(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        operation: GuestOperation,
    ): Any? {
        trackCalls++
        failTrack?.let { throw it }
        guard()
        return taskStatusPayload
    }
}

/** A syntactically valid Proxmox task id for the given target and action. */
fun fixtureTaskId(target: GuestTarget, action: GuestAction): String =
    "UPID:${target.node}:0000ABCD:00000001:00000002:${target.taskType(action)}:" +
        "${target.id}:root@pam:"