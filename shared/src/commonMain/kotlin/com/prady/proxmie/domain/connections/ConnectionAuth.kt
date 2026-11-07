package com.prady.proxmie.domain.connections

import com.prady.proxmie.core.network.encodeComponent
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

enum class ConnectionProblem {
    address,
    unreachable,
    certificate,
    certificateChanged,
    authentication,
    permission,
    response,
    storage,
    unsupported,
    cancelled,
}

data class CertificateDetails(
    val fingerprint: String,
    val subject: String,
    val issuer: String,
    val validFrom: Instant,
    val validUntil: Instant,
) {
    fun isCurrentAt(now: Instant): Boolean = now >= validFrom && now < validUntil
}

/** Contains only safe, fixed messages. Raw transport errors never reach UI/logs. */
class ConnectionFailure(
    val problem: ConnectionProblem,
    message: String,
    val certificate: CertificateDetails? = null,
    val httpStatus: Int? = null,
    val retryAfterSeconds: Long? = null,
) : Exception(message) {
    override fun toString(): String = "ConnectionFailure(${problem.name})"
}

enum class AuthenticationMethod {
    apiToken,
    password,
}

interface ConnectionCredential {
    val method: AuthenticationMethod
    val id: String
    val secretForStorage: String
}

interface RequestAuthentication {
    val id: String
    fun usableAt(now: Instant): Boolean
    fun headersFor(method: String): Map<String, String>
}

class PasswordCredential(username: String, private val password: String) : ConnectionCredential {
    override val id: String = username.trim()

    init {
        if (!validUsername(id) || password.isEmpty() || password.length > 4096 || '\u0000' in password) {
            throw ConnectionFailure(
                ConnectionProblem.authentication,
                "Enter your Proxmox username with its realm (user@pve or user@pam) and password.",
            )
        }
    }

    override val method: AuthenticationMethod get() = AuthenticationMethod.password
    override val secretForStorage: String get() = password
    override fun toString(): String = "PasswordCredential(redacted)"

    companion object {
        private val USERNAME_REGEX = Regex("""^[^\s@:!=]+@[A-Za-z0-9_.-]+$""")
        fun validUsername(username: String): Boolean =
            username.length <= 64 && USERNAME_REGEX.matches(username)
    }
}

class ApiToken(id: String, secret: String) : ConnectionCredential, RequestAuthentication {
    override val id: String = id.trim()
    private val secret: String = secret.trim()

    init {
        if (!ID_REGEX.matches(this.id) || this.id.length > 128 ||
            this.secret.isEmpty() || this.secret.length > 4096 ||
            this.secret.any { it.code in 0x00..0x20 || it.code == 0x7F }
        ) {
            throw ConnectionFailure(
                ConnectionProblem.authentication,
                "Enter a full token ID (user@realm!token) and its secret.",
            )
        }
    }

    override val method: AuthenticationMethod get() = AuthenticationMethod.apiToken
    override val secretForStorage: String get() = secret
    override fun usableAt(now: Instant): Boolean = true
    override fun headersFor(method: String): Map<String, String> =
        mapOf("Authorization" to authorization)
    val authorization: String get() = "PVEAPIToken=$id=$secret"
    override fun toString(): String = "ApiToken(redacted)"

    companion object {
        private val ID_REGEX = Regex("""^[^\s@!=]+@[^\s@!=]+![A-Za-z0-9_.-]+$""")
    }
}

/** Only full, matching tickets are accepted. Challenges never become sessions. */
class TicketAuthentication private constructor(
    override val id: String,
    private val ticket: String,
    private val csrf: String,
    val renewAfter: Instant,
) : RequestAuthentication {
    /** A full ticket can renew itself without repeating the second factor. */
    fun canRenewAt(now: Instant): Boolean = now < renewAfter + 5.minutes

    fun renewalForm(now: Instant): Map<String, String> {
        if (!canRenewAt(now)) {
            throw ConnectionFailure(
                ConnectionProblem.authentication,
                "Your sign-in session has expired. Sign in again.",
            )
        }
        return mapOf("username" to id, "password" to ticket)
    }

    override fun usableAt(now: Instant): Boolean = now < renewAfter

    override fun headersFor(method: String): Map<String, String> = buildMap {
        put("Cookie", "PVEAuthCookie=${encodeComponent(ticket)}")
        if (method != "GET") put("CSRFPreventionToken", csrf)
    }

    override fun toString(): String = "TicketAuthentication(redacted)"

    companion object {
        private val CSRF_REGEX = Regex("^[A-Fa-f0-9]{8}:[A-Za-z0-9+/=_-]+\$")

        fun parse(payload: Any?, username: String, now: Instant): TicketAuthentication {
            val invalid = ConnectionFailure(
                ConnectionProblem.response,
                "The server did not return a complete Proxmox sign-in session.",
            )
            if (payload !is Map<*, *>) throw invalid
            val ticket = payload["ticket"]
            val needTfa = payload["NeedTFA"]
            if (needTfa == true || (needTfa as? Number)?.toLong() == 1L ||
                (ticket is String &&
                    (ticket.startsWith("PVE:!tfa!") ||
                        ticket.startsWith("PVE:tfa!") ||
                        ticket.startsWith("PVE:u2f!")))
            ) {
                throw ConnectionFailure(
                    ConnectionProblem.authentication,
                    "The server requires a second factor before this sign-in can finish.",
                )
            }
            val csrf = payload["CSRFPreventionToken"]
            if (payload["username"] != username || ticket !is String || ticket.length > 8192 ||
                csrf !is String || csrf.length > 4096 || !CSRF_REGEX.matches(csrf)
            ) {
                throw invalid
            }
            // Trailing `\$` is the end anchor (Kotlin `$` before `"` is literal).
            val match = Regex("^PVE:${Regex.escape(username)}:([A-Fa-f0-9]{8})::[A-Za-z0-9+/=_-]+\$")
                .matchEntire(ticket) ?: throw invalid
            val issued = Instant.fromEpochMilliseconds(match.groupValues[1].toLong(16) * 1000)
            // Proxmox tickets last two hours. Renew early, using the shorter of the
            // server timestamp and receipt time so an old/future ticket cannot extend it.
            val start = if (issued < now) issued else now
            val renewAfter = start + 115.minutes
            if (!(now < renewAfter)) throw invalid
            return TicketAuthentication(username, ticket, csrf, renewAfter)
        }
    }
}
