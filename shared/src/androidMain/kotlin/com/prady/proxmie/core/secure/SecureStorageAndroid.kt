package com.prady.proxmie.core.secure

import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import com.prady.proxmie.platform.AndroidContext

actual fun platformSecureStorage(): SecureStorage = AndroidSecureStorage()

actual fun secureStorageRecoveryHelp(): String = "Check device secure-storage access and retry."

private class AndroidSecureStorage : SecureStorage {
    private val prefs by lazy {
        val alias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
        EncryptedSharedPreferences.create(
            "proxmie_connections",
            alias,
            AndroidContext.app,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    override suspend fun read(key: String): String? = prefs.getString(key, null)

    override suspend fun write(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override suspend fun delete(key: String) {
        prefs.edit().remove(key).apply()
    }
}
