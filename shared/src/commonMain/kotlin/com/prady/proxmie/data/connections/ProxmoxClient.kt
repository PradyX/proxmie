package com.prady.proxmie.data.connections

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.connections.SecondFactorChallenge
import com.prady.proxmie.domain.connections.SecondFactorRequired
import com.prady.proxmie.domain.connections.TicketAuthentication
import kotlin.time.Instant

class ProxmoxClient(private val transport: ProxmoxTransport) {
    data class VerifiedConnection(
        val verification: ConnectionVerification,
        val authentication: RequestAuthentication,
    )

    suspend fun inspect(
        address: ServerAddress,
        expectedFingerprint: String? = null,
    ): CertificateDetails = transport.inspect(address, expectedFingerprint)

    suspend fun connect(
        address: ServerAddress,
        credential: ConnectionCredential,
        session: RequestAuthentication? = null,
        expectedFingerprint: String? = null,
        onSecondFactor: (suspend (SecondFactorChallenge, CertificateDetails) -> TicketAuthentication)? = null,
    ): VerifiedConnection {
        if (address.scheme != "https") {
            throw ConnectionFailure(
                ConnectionProblem.address,
                "Real connections require HTTPS.",
            )
        }
        val certificate = inspect(address, expectedFingerprint)
        var challenged = false
        try {
            val now = nowInstant()
            val auth =
                if (session != null && session.id == credential.id && session.usableAt(now)) {
                    session
                } else if (credential is ApiToken) {
                    credential
                } else if (session is TicketAuthentication &&
                    session.id == credential.id &&
                    session.canRenewAt(now)
                ) {
                    transport.renew(address, session, certificate)
                } else {
                    login(address, credential as PasswordCredential, certificate) { challenge, _ ->
                        challenged = true
                        if (onSecondFactor == null) throw SecondFactorRequired(challenge)
                        onSecondFactor(challenge, certificate)
                    }
                }
            val data = transport.read(address, auth, certificate)
            return VerifiedConnection(buildVerification(address, certificate, data, nowInstant()), auth)
        } catch (failure: ConnectionFailure) {
            if (challenged && failure.problem == ConnectionProblem.unreachable) {
                // A one-time response may have been consumed. Never restart login on
                // the fallback route after a challenge begins, including later reads.
                throw ConnectionFailure(
                    ConnectionProblem.response,
                    "Two-factor sign-in could not finish. Start sign-in again; a submitted recovery key may already have been used.",
                )
            }
            throw failure
        }
    }

    private suspend fun login(
        address: ServerAddress,
        credential: PasswordCredential,
        certificate: CertificateDetails,
        onSecondFactor: (suspend (SecondFactorChallenge, CertificateDetails) -> TicketAuthentication)?,
    ): TicketAuthentication {
        try {
            return transport.login(address, credential, certificate)
        } catch (required: SecondFactorRequired) {
            if (onSecondFactor == null) throw required
            return onSecondFactor(required.challenge, certificate)
        }
    }

    /**
     * Finishes a two-factor sign-in. The ticket is verified like any other
     * sign-in, so a challenge can never become a usable session unreviewed.
     */
    suspend fun completeSecondFactor(
        address: ServerAddress,
        challenge: SecondFactorChallenge,
        factor: com.prady.proxmie.domain.connections.SecondFactor,
        code: String,
    ): VerifiedConnection {
        val certificate = inspect(address, null)
        val auth = transport.completeSecondFactor(address, challenge, factor, code, certificate)
        val data = transport.read(address, auth, certificate)
        return VerifiedConnection(buildVerification(address, certificate, data, nowInstant()), auth)
    }

    suspend fun verify(
        address: ServerAddress,
        token: RequestAuthentication,
        expectedFingerprint: String? = null,
    ): ConnectionVerification {
        if (address.scheme != "https") {
            throw ConnectionFailure(
                ConnectionProblem.address,
                "Use HTTPS before entering real credentials. Include :8006 if your server uses that port.",
            )
        }
        val certificate = inspect(address, expectedFingerprint)
        val data = transport.read(address, token, certificate)
        return buildVerification(address, certificate, data, nowInstant())
    }

    internal fun buildVerification(
        address: ServerAddress,
        certificate: CertificateDetails,
        data: Map<String, Any?>,
        now: Instant,
    ): ConnectionVerification {
        try {
            val version = data["version"] as? Map<*, *>
                ?: throw IllegalArgumentException("missing version")
            val fullVersion = version["version"] as? String
                ?: throw IllegalArgumentException("missing version")
            val release = version["release"] as? String
                ?: throw IllegalArgumentException("missing release")
            if (!VERSION_REGEX.matches(fullVersion) || !RELEASE_REGEX.matches(release)) {
                throw IllegalArgumentException("bad version")
            }
            val raw = data["permissions"] as? Map<*, *>
                ?: throw IllegalArgumentException("missing permissions")
            val permissions = LinkedHashMap<String, Set<String>>()
            for ((path, values) in raw.entries) {
                if (path !is String || !path.startsWith('/')) throw IllegalArgumentException("bad path")
                if (values !is Map<*, *>) throw IllegalArgumentException("bad privileges")
                for (value in values.values) {
                    // A zero value means a granted privilege without propagation, not denial.
                    val ok = value is Boolean ||
                        (value as? Number)?.toDouble()?.let { it == 0.0 || it == 1.0 } == true
                    if (!ok) throw IllegalArgumentException("bad privilege value")
                }
                @Suppress("UNCHECKED_CAST")
                permissions[path] = (values.keys as Set<String>).toSet()
            }
            return ConnectionVerification(
                version = fullVersion,
                release = release,
                permissions = permissions,
                checkedAt = now,
                activeUrl = address.url,
                certificate = certificate,
            )
        } catch (_: Exception) {
            throw ConnectionFailure(
                ConnectionProblem.response,
                "This address did not return the expected Proxmox VE information. Check the server and any reverse proxy.",
            )
        }
    }

    companion object {
        private val VERSION_REGEX = Regex("""^\d+\.\d+(?:\.\d+)?(?:[-+][A-Za-z0-9.]+)?$""")
        private val RELEASE_REGEX = Regex("""^\d+\.\d+(?:\.\d+)?$""")
    }
}
