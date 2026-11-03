package com.prady.proxmie.data.connections

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.core.secure.secureStorageRecoveryHelp
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.AuthenticationMethod
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.SavedConnection
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

interface ConnectionStore {
    suspend fun load(): SavedConnection?
    suspend fun credentialFor(profile: SavedConnection): ConnectionCredential
    suspend fun save(profile: SavedConnection, credential: ConnectionCredential)
    suspend fun saveMetadata(profile: SavedConnection)
    suspend fun remove(id: String)
}

/**
 * 1:1 with Flutter's `SecureConnectionStore`: metadata JSON plus one secret
 * per credential kind in platform secure storage, validated writes, and
 * rollback on failure. Calls are serialized through a [Mutex].
 */
class SecureConnectionStore(
    private val storage: SecureStorage,
    private val json: Json = Json,
) : ConnectionStore {
    private val mutex = Mutex()

    private fun storageFailure(): ConnectionFailure = ConnectionFailure(
        ConnectionProblem.storage,
        "I couldn't access secure storage. The connection has not been confirmed as saved. ${secureStorageRecoveryHelp()}",
    )

    override suspend fun load(): SavedConnection? = mutex.withLock {
        try {
            val raw = storage.read(CATALOG_KEY) ?: return null
            return decode(raw)
        } catch (e: ConnectionFailure) {
            throw e
        } catch (_: Exception) {
            throw storageFailure()
        }
    }

    override suspend fun credentialFor(profile: SavedConnection): ConnectionCredential =
        mutex.withLock {
            try {
                val secret = storage.read(credentialKey(profile))
                    ?: throw ConnectionFailure(
                        ConnectionProblem.authentication,
                        "The saved credentials are unavailable. Edit this connection to enter it again.",
                    )
                return if (profile.authenticationMethod == AuthenticationMethod.apiToken) {
                    ApiToken(profile.tokenId, secret)
                } else {
                    PasswordCredential(profile.username, secret)
                }
            } catch (e: ConnectionFailure) {
                throw e
            } catch (_: Exception) {
                throw storageFailure()
            }
        }

    private suspend fun writeVerified(key: String, value: String) {
        storage.write(key, value)
        if (storage.read(key) != value) throw storageFailure()
    }

    private suspend fun deleteVerified(key: String) {
        // Some keychain backends reject deletion of an absent item.
        // Read first so optional credential kinds and interrupted retries are no-ops.
        if (storage.read(key) == null) return
        storage.delete(key)
        if (storage.read(key) != null) throw storageFailure()
    }

    override suspend fun save(profile: SavedConnection, credential: ConnectionCredential) =
        mutex.withLock {
            var oldMetadata: String? = null
            val oldSecrets = mutableMapOf<String, String?>()
            var captured = false
            try {
                if (credential.method != profile.authenticationMethod ||
                    credential.id != profile.credentialId
                ) {
                    throw storageFailure()
                }
                // Validate caller metadata before writing anything.
                SavedConnection.fromMap(profile.toMap())
                oldMetadata = storage.read(CATALOG_KEY)
                if (oldMetadata != null && decode(oldMetadata).id != profile.id) {
                    throw storageFailure()
                }
                for (key in listOf(tokenKey(profile.id), passwordKey(profile.id))) {
                    oldSecrets[key] = storage.read(key)
                }
                captured = true
                writeVerified(credentialKey(profile), credential.secretForStorage)
                writeVerified(CATALOG_KEY, encode(profile))
                // Retire the previous method only after the replacement is durably saved.
                for (key in oldSecrets.keys.filter { it != credentialKey(profile) }) {
                    deleteVerified(key)
                }
            } catch (_: Exception) {
                if (captured) {
                    try {
                        for ((key, value) in oldSecrets.entries) {
                            if (value == null) deleteVerified(key) else writeVerified(key, value)
                        }
                        if (oldMetadata == null) deleteVerified(CATALOG_KEY)
                        else writeVerified(CATALOG_KEY, oldMetadata)
                    } catch (_: Exception) {
                        throw ConnectionFailure(
                            ConnectionProblem.storage,
                            "Saving failed and secure storage needs review. Retry loading before reconnecting.",
                        )
                    }
                }
                throw storageFailure()
            }
        }

    override suspend fun saveMetadata(profile: SavedConnection) = mutex.withLock {
        try {
            val raw = storage.read(CATALOG_KEY) ?: throw storageFailure()
            val current = decode(raw)
            if (current.id != profile.id ||
                current.authenticationMethod != profile.authenticationMethod ||
                current.credentialId != profile.credentialId
            ) {
                throw storageFailure()
            }
            writeVerified(CATALOG_KEY, encode(profile))
        } catch (_: Exception) {
            throw storageFailure()
        }
    }

    override suspend fun remove(id: String) = mutex.withLock {
        var reconnectDisabled = false
        try {
            val raw = storage.read(CATALOG_KEY)
            if (raw != null) {
                val saved = decode(raw)
                if (saved.id != id) throw storageFailure()
                // Persist removal intent before either deletion. If deletion fails,
                // restoring this remaining profile must not reconnect automatically.
                if (saved.autoConnect) {
                    writeVerified(CATALOG_KEY, encode(saved.copy(autoConnect = false)))
                }
            }
            reconnectDisabled = true
            deleteVerified(tokenKey(id))
            deleteVerified(passwordKey(id))
            deleteVerified(CATALOG_KEY)
        } catch (_: Exception) {
            throw ConnectionFailure(
                ConnectionProblem.storage,
                if (reconnectDisabled) {
                    "Removal could not be completed. The connection will stay disconnected; retry removing its saved data."
                } else {
                    "I couldn't save the removal change. This session is disconnected, but automatic reconnection may still be enabled. Check device secure-storage access and retry."
                },
            )
        }
    }

    companion object {
        const val CATALOG_KEY = "proxmie.connection.catalog"
        fun tokenKey(id: String): String = "proxmie.connection.token.v1.$id"
        fun passwordKey(id: String): String = "proxmie.connection.password.v1.$id"

        private fun credentialKey(profile: SavedConnection): String =
            if (profile.authenticationMethod == AuthenticationMethod.apiToken) {
                tokenKey(profile.id)
            } else {
                passwordKey(profile.id)
            }

        fun encode(profile: SavedConnection): String = buildJsonObject {
            put("schemaVersion", 2)
            put("profile", profile.toMap().toJsonElement())
        }.toString()

        fun decode(raw: String): SavedConnection {
            try {
                val json = Json.parseToJsonElement(raw) as? JsonObject
                    ?: throw IllegalArgumentException("not an object")
                val map = json.toPlain() as? Map<*, *>
                    ?: throw IllegalArgumentException("not a map")
                val schema = (map["schemaVersion"] as? Number)?.toLong()
                if (schema != 1L && schema != 2L) {
                    throw ConnectionFailure(
                        ConnectionProblem.storage,
                        "This saved connection uses an unsupported format. Its data has been preserved.",
                    )
                }
                @Suppress("UNCHECKED_CAST")
                val profile = (map["profile"] as? Map<String, Any?>)?.toMutableMap()
                    ?: throw IllegalArgumentException("no profile")
                if (schema == 1L) {
                    // Legacy records remain token-only; do not reinterpret injected fields.
                    profile.remove("authenticationMethod")
                    profile.remove("username")
                } else if (!profile.containsKey("authenticationMethod")) {
                    throw IllegalArgumentException("missing method")
                }
                return SavedConnection.fromMap(profile)
            } catch (e: ConnectionFailure) {
                throw e
            } catch (_: Exception) {
                throw ConnectionFailure(
                    ConnectionProblem.storage,
                    "The saved connection could not be read. Its data has been preserved.",
                )
            }
        }
    }
}
