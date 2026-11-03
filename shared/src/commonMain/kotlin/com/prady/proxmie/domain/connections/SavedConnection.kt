package com.prady.proxmie.domain.connections

import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.companion.ServerProfile

data class SavedConnection(
    val id: String,
    val name: String,
    val primary: ServerAddress,
    val kind: AddressKind,
    val tokenId: String = "",
    val authenticationMethod: AuthenticationMethod = AuthenticationMethod.apiToken,
    val username: String = "",
    val primaryFingerprint: String,
    val localBackup: ServerAddress? = null,
    val backupFingerprint: String? = null,
    val autoConnect: Boolean = true,
) {
    val credentialId: String
        get() = if (authenticationMethod == AuthenticationMethod.apiToken) tokenId else username

    val backupVerified: Boolean
        get() = localBackup != null && backupFingerprint == primaryFingerprint

    val profile: ServerProfile
        get() = ServerProfile(
            id = id,
            name = name,
            primary = primary,
            kind = kind,
            localBackup = localBackup,
        )

    fun toMap(): Map<String, Any?> = buildMap {
        put("id", id)
        put("name", name)
        put("primary", primary.url)
        put("kind", kind.name)
        put("authenticationMethod", authenticationMethod.name)
        if (authenticationMethod == AuthenticationMethod.apiToken) put("tokenId", tokenId)
        if (authenticationMethod == AuthenticationMethod.password) put("username", username)
        put("primaryFingerprint", primaryFingerprint)
        put("localBackup", localBackup?.url)
        put("backupFingerprint", backupFingerprint)
        put("autoConnect", autoConnect)
    }

    companion object {
        private val ID_REGEX = Regex("""^server-[a-f0-9]{32}$""")
        private val FINGERPRINT_REGEX = Regex("""^[a-f0-9]{64}$""")

        fun fromMap(json: Map<String, Any?>): SavedConnection {
            try {
                val result = SavedConnection(
                    id = json["id"] as String,
                    name = json["name"] as String,
                    primary = ServerAddress.parse(json["primary"] as String),
                    kind = AddressKind.valueOf(json["kind"] as String),
                    authenticationMethod = AuthenticationMethod.valueOf(
                        json["authenticationMethod"] as? String ?: "apiToken",
                    ),
                    tokenId = json["tokenId"] as? String ?: "",
                    username = json["username"] as? String ?: "",
                    primaryFingerprint = json["primaryFingerprint"] as String,
                    localBackup = (json["localBackup"] as? String)?.let(ServerAddress::parse),
                    backupFingerprint = json["backupFingerprint"] as? String,
                    autoConnect = json["autoConnect"] as Boolean,
                )
                if (!ID_REGEX.matches(result.id) ||
                    result.name.trim().isEmpty() ||
                    result.primary.scheme != "https" ||
                    result.localBackup?.scheme == "http" ||
                    !FINGERPRINT_REGEX.matches(result.primaryFingerprint) ||
                    (result.backupFingerprint != null && !result.backupVerified) ||
                    result.localBackup?.url == result.primary.url
                ) {
                    throw IllegalArgumentException("invalid saved connection")
                }
                if (result.authenticationMethod == AuthenticationMethod.apiToken) {
                    ApiToken(result.tokenId, "validation-only")
                    if (result.username.isNotEmpty()) throw IllegalArgumentException("invalid saved connection")
                } else {
                    PasswordCredential(result.username, "validation-only")
                    if (result.tokenId.isNotEmpty()) throw IllegalArgumentException("invalid saved connection")
                }
                return result
            } catch (e: ConnectionFailure) {
                throw e
            } catch (_: Exception) {
                throw ConnectionFailure(
                    ConnectionProblem.storage,
                    "The saved connection is incomplete. Its records were preserved; review or remove it.",
                )
            }
        }
    }
}

data class ConnectionVerification(
    val version: String,
    val release: String,
    val permissions: Map<String, Set<String>>,
    val checkedAt: kotlin.time.Instant,
    val activeUrl: String,
    val certificate: CertificateDetails,
) {
    val privilegeCount: Int get() = permissions.values.flatten().toSet().size
}
