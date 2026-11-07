package com.prady.proxmie.data.scripts

import com.prady.proxmie.data.preferences.PreferenceStore

/**
 * The reference's `CatalogStore` seam: raw JSON in, raw JSON out. Keeping the
 * parser outside the store lets a corrupt or newer record be preserved instead
 * of being silently replaced.
 */
interface CatalogStore {
    suspend fun read(): String?
    suspend fun write(value: String)
}

/**
 * Stores the public catalog in the shared preference row. Flutter keeps a
 * public file under app support; this app already has one preference store for
 * public, non-credential data, so the same document is kept there.
 */
class PreferenceCatalogStore(private val prefs: PreferenceStore) : CatalogStore {
    override suspend fun read(): String? {
        val raw = prefs.read(Key) ?: return null
        if (raw.encodeToByteArray().size > CommunityScriptsParser.MaxBytes) {
            throw IllegalStateException("The saved catalog is too large.")
        }
        return raw
    }

    override suspend fun write(value: String) {
        if (value.encodeToByteArray().size > CommunityScriptsParser.MaxBytes) {
            throw IllegalArgumentException("The catalog is too large.")
        }
        // Validate before touching the stored value; a torn response can never
        // replace a good cache even when the store is called independently.
        CommunityScriptsParser.parseCache(value)
        prefs.write(Key, value)
    }

    companion object {
        const val Key = "proxmie.scripts.catalog.v1"
    }
}
