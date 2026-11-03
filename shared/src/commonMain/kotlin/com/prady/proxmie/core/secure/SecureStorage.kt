package com.prady.proxmie.core.secure

/**
 * Key-value secret storage backed by the platform keychain/keystore.
 * Android: EncryptedSharedPreferences. iOS: Keychain. macOS: login Keychain
 * via `security`. Linux: Secret Service via `secret-tool`. No plaintext
 * fallback exists on any platform.
 */
interface SecureStorage {
    /** Returns null when the key is absent. Throws on access failure. */
    suspend fun read(key: String): String?

    suspend fun write(key: String, value: String)

    suspend fun delete(key: String)
}

expect fun platformSecureStorage(): SecureStorage

/** User-facing recovery hint for the current platform (mirrors Flutter's). */
expect fun secureStorageRecoveryHelp(): String
