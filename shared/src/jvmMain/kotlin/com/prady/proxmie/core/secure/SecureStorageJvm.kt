package com.prady.proxmie.core.secure

actual fun platformSecureStorage(): SecureStorage = when {
    System.getProperty("os.name").lowercase().contains("mac") -> MacOsKeychainStorage()
    else -> SecretToolStorage()
}

actual fun secureStorageRecoveryHelp(): String = when {
    System.getProperty("os.name").lowercase().contains("linux") ->
        "Unlock your desktop keyring and check that Secret Service is running in your desktop session, then retry."
    else -> "Check device secure-storage access and retry."
}

private const val SERVICE = "proxmie.connections.v1"

private fun runCommand(vararg args: String): Pair<Int, String> {
    val process = ProcessBuilder(*args).redirectErrorStream(true).start()
    val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
    val code = process.waitFor()
    return code to output
}

/** macOS login Keychain via the `security` CLI. No plaintext fallback. */
private class MacOsKeychainStorage : SecureStorage {
    override suspend fun read(key: String): String? {
        val (code, output) = runCommand(
            "/usr/bin/security", "find-generic-password", "-a", key, "-s", SERVICE, "-w",
        )
        if (code == 0) return output.trimEnd('\n')
        // 44 = item not found. Anything else is a real access failure.
        if (output.contains("could not be found") || code == 44) return null
        throw IllegalStateException("macOS Keychain unavailable (exit $code)")
    }

    override suspend fun write(key: String, value: String) {
        val (code, output) = runCommand(
            "/usr/bin/security", "add-generic-password", "-a", key, "-s", SERVICE,
            "-w", value, "-U",
        )
        if (code != 0) throw IllegalStateException("macOS Keychain write failed: $output")
    }

    override suspend fun delete(key: String) {
        val (code, output) = runCommand(
            "/usr/bin/security", "delete-generic-password", "-a", key, "-s", SERVICE,
        )
        if (code != 0 && !output.contains("could not be found") && code != 44) {
            throw IllegalStateException("macOS Keychain delete failed: $output")
        }
    }
}

/** Linux Secret Service via `secret-tool`. Requires a running Secret Service. */
private class SecretToolStorage : SecureStorage {
    override suspend fun read(key: String): String? {
        val (code, output) = runCommand(
            "secret-tool", "lookup", "service", SERVICE, "account", key,
        )
        if (code == 0) return output.trimEnd('\n')
        if (code == 1) return null
        throw IllegalStateException("Secret Service unavailable (exit $code)")
    }

    override suspend fun write(key: String, value: String) {
        val process = ProcessBuilder(
            "secret-tool", "store", "--label=proxmie-connection",
            "service", SERVICE, "account", key,
        ).redirectErrorStream(true).start()
        process.outputStream.use { it.write(value.toByteArray(Charsets.UTF_8)) }
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
        val code = process.waitFor()
        if (code != 0) throw IllegalStateException("Secret Service write failed: $output")
    }

    override suspend fun delete(key: String) {
        val (code, output) = runCommand(
            "secret-tool", "clear", "service", SERVICE, "account", key,
        )
        if (code != 0) throw IllegalStateException("Secret Service delete failed: $output")
    }
}
