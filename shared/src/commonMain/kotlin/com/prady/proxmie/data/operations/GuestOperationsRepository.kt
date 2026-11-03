package com.prady.proxmie.data.operations

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestOperation
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.operations.PreparedGuestAction
import kotlin.random.Random
import kotlin.time.Instant

/**
 * Guest power actions: check, submit once, then follow the task receipt.
 *
 * The single safety rule that shapes this class: a POST that fails after it
 * may have reached the server is reported as [OperationPhase.uncertain], not
 * as a failure and never as a success. Retrying blindly could start or stop
 * a guest twice.
 */
class GuestOperationsRepository(
    private val transport: ProxmoxTransport,
    private val now: () -> Instant = ::nowInstant,
) {
    /** Checks permission and current state without sending any action. */
    suspend fun prepare(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        verification: ConnectionVerification,
        guest: LiveGuest,
        action: GuestAction,
        serverName: String,
    ): PreparedGuestAction {
        val target = GuestTarget.fromGuest(guest)
        val data = transport.guestPreflight(address, token, certificate, target)
        OperationParser.preflight(data, target, action, guest.name)
        return PreparedGuestAction(
            target = target,
            guestName = guest.name,
            serverName = serverName,
            action = action,
            verification = verification,
            createdAt = now(),
        )
    }

    /** Submits exactly once and returns the receipt to follow. */
    suspend fun submit(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        prepared: PreparedGuestAction,
    ): GuestOperation {
        val base = GuestOperation(
            id = newId(),
            target = prepared.target,
            guestName = prepared.guestName,
            serverName = prepared.serverName,
            action = prepared.action,
            phase = OperationPhase.submitting,
            submittedAt = now(),
            fingerprint = prepared.verification.certificate.fingerprint,
            routes = listOf(prepared.verification.activeUrl),
        )
        val raw = try {
            transport.guestAction(address, token, certificate, prepared.target, prepared.action)
        } catch (failure: ConnectionFailure) {
            throw SubmissionFailure(
                operation = base.copy(
                    phase = if (failure.mayHaveLanded) {
                        OperationPhase.uncertain
                    } else {
                        OperationPhase.rejected
                    },
                    message = failure.message,
                ),
                failure = failure,
            )
        }
        val taskId = OperationParser.taskId(raw, prepared.target, prepared.action)
        return base.copy(phase = OperationPhase.accepted, taskId = taskId)
    }

    /** Reads the receipt. An unrecognised status is an error, not a guess. */
    suspend fun track(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
        operation: GuestOperation,
    ): OperationPhase {
        val data = transport.taskStatus(address, token, certificate, operation)
        return OperationParser.taskStatus(data, operation)
    }

    private fun newId(): String = buildString {
        repeat(4) { append(Random.nextInt().toUInt().toString(16).padStart(8, '0')) }
    }

    /** Carries the receipt the UI must keep so the user is not left guessing. */
    class SubmissionFailure(
        val operation: GuestOperation,
        val failure: ConnectionFailure,
    ) : Exception(failure.message)
}

/**
 * Failures where the request certainly never reached Proxmox: the address was
 * rejected locally, the certificate was not trusted, or the server refused the
 * sign-in or the permission before any work could start.
 */
private val ConnectionFailure.mayHaveLanded: Boolean
    get() = problem == ConnectionProblem.unreachable ||
        problem == ConnectionProblem.response