package com.prady.proxmie.core.secure

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanFalse
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecDuplicateItem
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleWhenUnlockedThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecAttrSynchronizable
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

actual fun platformSecureStorage(): SecureStorage = IosSecureStorage()

actual fun secureStorageRecoveryHelp(): String =
    "Unlock this iPhone or iPad and retry. Saved credentials stay on this device."

/**
 * iOS Keychain in the `proxmie.connections.v1` service. Items are readable
 * while unlocked, never synchronize to iCloud, and never migrate to another
 * device — mirroring the Flutter iOS accessibility options.
 *
 * Built with Core Foundation dictionaries because the Security framework
 * functions take `CFDictionaryRef`; the NSDictionary toll-free bridge does
 * not apply to Kotlin/Native objects.
 */
@OptIn(ExperimentalForeignApi::class)
private class IosSecureStorage : SecureStorage {
    override suspend fun read(key: String): String? = memScoped {
        val query = identity(key)
        CFDictionarySetValue(query, kSecReturnData, kCFBooleanTrue)
        CFDictionarySetValue(query, kSecMatchLimit, kSecMatchLimitOne)
        val out = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(query, out.ptr)
        CFRelease(query)
        when {
            status == errSecItemNotFound -> return@memScoped null
            status != errSecSuccess -> throw IllegalStateException("Keychain read failed ($status)")
        }
        val data: CFDataRef = out.value?.reinterpret()
            ?: throw IllegalStateException("Keychain returned no data")
        val length = CFDataGetLength(data)
        val bytes = CFDataGetBytePtr(data) ?: return@memScoped null
        bytes.readBytes(length.toInt()).decodeToString()
    }

    override suspend fun write(key: String, value: String) {
        val data = value.encodeToByteArray().toCFData()
        val payload = payload(data)
        val add = identity(key)
        CFDictionarySetValue(add, kSecValueData, data)
        CFDictionarySetValue(add, kSecAttrAccessible, kSecAttrAccessibleWhenUnlockedThisDeviceOnly)
        CFDictionarySetValue(add, kSecAttrSynchronizable, kCFBooleanFalse)
        var status = SecItemAdd(add, null)
        if (status == errSecDuplicateItem) status = SecItemUpdate(identity(key), payload)
        CFRelease(add)
        CFRelease(payload)
        CFRelease(data)
        if (status != errSecSuccess) throw IllegalStateException("Keychain write failed ($status)")
    }

    override suspend fun delete(key: String) {
        val query = identity(key)
        val status = SecItemDelete(query)
        CFRelease(query)
        if (status != errSecSuccess && status != errSecItemNotFound) {
            throw IllegalStateException("Keychain delete failed ($status)")
        }
    }

    /** Class + service + account: the item's identity. */
    private fun identity(key: String): CFMutableDictionaryRef {
        val dict = newDictionary()
        CFDictionarySetValue(dict, kSecClass, kSecClassGenericPassword)
        setString(dict, kSecAttrService, SERVICE)
        setString(dict, kSecAttrAccount, key)
        return dict
    }

    /** The mutable attributes of an existing item. */
    private fun payload(data: CFDataRef): CFMutableDictionaryRef {
        val dict = newDictionary()
        CFDictionarySetValue(dict, kSecValueData, data)
        CFDictionarySetValue(dict, kSecAttrAccessible, kSecAttrAccessibleWhenUnlockedThisDeviceOnly)
        CFDictionarySetValue(dict, kSecAttrSynchronizable, kCFBooleanFalse)
        return dict
    }

    private fun newDictionary(): CFMutableDictionaryRef =
        CFDictionaryCreateMutable(
            null,
            4,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr,
        ) ?: throw IllegalStateException("Keychain dictionary allocation failed")

    private fun setString(target: CFMutableDictionaryRef, key: CFTypeRef?, value: String) {
        val cf = CFStringCreateWithCString(null, value, kCFStringEncodingUTF8)
            ?: throw IllegalStateException("Keychain string allocation failed")
        CFDictionarySetValue(target, key, cf)
        CFRelease(cf)
    }

    private fun ByteArray.toCFData(): CFDataRef = usePinned { pinned ->
        CFDataCreate(null, pinned.addressOf(0).reinterpret(), size.toLong())
            ?: throw IllegalStateException("Keychain data allocation failed")
    }

    private companion object {
        const val SERVICE = "proxmie.connections.v1"
    }
}
