package com.prady.proxmie.domain.connections

import com.prady.proxmie.core.network.decodeComponent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Only factors advertised by the server can be submitted. */
enum class SecondFactor {
    totp,
    recovery,
    yubico,
}

fun validSecondFactorCode(factor: SecondFactor, input: String): Boolean {
    val code = input.trim()
    return when (factor) {
        SecondFactor.totp -> TOTP_REGEX.matches(code)
        SecondFactor.recovery -> RECOVERY_REGEX.matches(code)
        SecondFactor.yubico -> YUBICO_REGEX.matches(code)
    }
}

private val TOTP_REGEX = Regex("""^\d{6,8}$""")
private val RECOVERY_REGEX = Regex("""^[0-9a-fA-F]{4}(-[0-9a-fA-F]{4}){3}$""")
private val YUBICO_REGEX = Regex("""^[cbdefghijklnrtuv]{32,64}$""")

data class SecondFactorPrompt(
    val username: String,
    val url: String,
    val factors: List<SecondFactor>,
    val expiresAt: Instant,
    val hardwareKeyAvailable: Boolean,
)

/** Signed half-ticket, held only in memory and never used as request auth. */
class SecondFactorChallenge private constructor(
    val username: String,
    private val ticket: String,
    val factors: List<SecondFactor>,
    val expiresAt: Instant,
    val hardwareKeyAvailable: Boolean,
) {
    fun usableAt(now: Instant): Boolean = now < expiresAt

    fun responseForm(factor: SecondFactor, input: String, now: Instant): Map<String, String> {
        if (!usableAt(now)) {
            throw ConnectionFailure(
                ConnectionProblem.authentication,
                "This two-factor prompt has expired. Start sign-in again.",
            )
        }
        if (!factors.contains(factor)) {
            throw ConnectionFailure(
                ConnectionProblem.authentication,
                "This factor is not available for this sign-in.",
            )
        }
        val code = input.trim()
        if (!validSecondFactorCode(factor, code)) {
            throw ConnectionFailure(
                ConnectionProblem.authentication,
                "Enter a valid code for the selected factor.",
            )
        }
        return mapOf(
            "username" to username,
            "tfa-challenge" to ticket,
            "password" to "${factor.name}:${if (factor == SecondFactor.recovery) code.lowercase() else code}",
        )
    }

    override fun toString(): String = "SecondFactorChallenge(redacted)"

    companion object {
        private val CHALLENGE_REGEX =
            Regex("""^PVE:!tfa!([^:\r\n]+):([A-Fa-f0-9]{8})::[A-Za-z0-9+/=_-]+$""")

        fun fromLogin(payload: Any?, username: String, now: Instant): SecondFactorChallenge? {
            if (payload !is Map<*, *>) return null // Full-ticket parser rejects bad payloads.
            val ticket = payload["ticket"]
            val required = payload["NeedTFA"] == true ||
                (payload["NeedTFA"] as? Number)?.toLong() == 1L
            val partial = ticket is String &&
                (ticket.startsWith("PVE:!tfa!") ||
                    ticket.startsWith("PVE:tfa!") ||
                    ticket.startsWith("PVE:u2f!"))
            if (!required && !partial) return null
            val invalid = ConnectionFailure(
                ConnectionProblem.response,
                "The server returned an invalid two-factor challenge. Start sign-in again.",
            )
            if (!required || payload["username"] != username || ticket !is String || ticket.length > 65536) {
                throw invalid
            }
            // Modern Proxmox signs JSON as ticket data; colons are URI escaped.
            val match = CHALLENGE_REGEX.matchEntire(ticket)
            if (match == null) {
                if (!ticket.startsWith("PVE:tfa!") && !ticket.startsWith("PVE:u2f!")) throw invalid
                throw ConnectionFailure(
                    ConnectionProblem.unsupported,
                    "This server uses an older two-factor challenge. Use an API token, or sign in " +
                        "through Proxmox’s web interface. Keep two-factor authentication enabled.",
                )
            }
            val data = try {
                kotlinx.serialization.json.Json.parseToJsonElement(decodeComponent(match.groupValues[1]))
            } catch (_: Exception) {
                throw invalid
            }
            if (data !is JsonObject) throw invalid
            // JSON type check, not value coercion: "true" is not true (Dart `is! bool`).
            for (key in listOf("totp", "yubico")) {
                val flag = data[key]
                if (flag != null &&
                    (flag !is JsonPrimitive || flag.isString || flag.booleanOrNull == null)
                ) {
                    throw invalid
                }
            }
            val recovery = data["recovery"]
            if (recovery != null &&
                (recovery !is JsonArray || recovery.size > 64 ||
                    recovery.any { element ->
                        val id = (element as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
                        id == null || id < 0
                    })
            ) {
                throw invalid
            }
            val issued = Instant.fromEpochMilliseconds(match.groupValues[2].toLong(16) * 1000)
            // A local five-minute prompt limit, not a claim about server TTL.
            val start = if (issued < now) issued else now
            val expires = start + 5.minutes
            if (!(now < expires)) throw invalid
            return SecondFactorChallenge(
                username = username,
                ticket = ticket,
                factors = buildList {
                    if ((data["totp"] as? JsonPrimitive)?.booleanOrNull == true) add(SecondFactor.totp)
                    if (recovery is JsonArray && recovery.isNotEmpty()) add(SecondFactor.recovery)
                    if ((data["yubico"] as? JsonPrimitive)?.booleanOrNull == true) add(SecondFactor.yubico)
                },
                expiresAt = expires,
                hardwareKeyAvailable = data["webauthn"] is JsonObject || data["u2f"] is JsonObject,
            )
        }
    }
}

class SecondFactorRequired(val challenge: SecondFactorChallenge) : Exception() {
    override fun toString(): String = "SecondFactorRequired(redacted)"
}
