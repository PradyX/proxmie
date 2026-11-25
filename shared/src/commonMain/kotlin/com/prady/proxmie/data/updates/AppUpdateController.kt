package com.prady.proxmie.data.updates

import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.updates.AppUpdateCheck
import com.prady.proxmie.domain.updates.AppUpdateGateway
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Owns the one update prompt for this launch.
 *
 * The check runs once per process and only when the platform can actually ask
 * its store, so a debug APK, a sideload, desktop or iOS never sees it. Choosing
 * "Not now" is remembered for that store version only: the next release is
 * offered again, the dismissed one is not repeated on every launch.
 */
class AppUpdateController(
    private val gateway: AppUpdateGateway,
    private val store: PreferenceStore? = null,
) {

    private val _prompt = MutableStateFlow<AppUpdateCheck.Available?>(null)
    val prompt: StateFlow<AppUpdateCheck.Available?> = _prompt.asStateFlow()

    private var checked = false

    /** Asks the store at most once per process; every failure stays silent. */
    suspend fun check() {
        if (checked) return
        checked = true
        val result = runCatching { gateway.check() }.getOrDefault(AppUpdateCheck.Unsupported)
        if (result !is AppUpdateCheck.Available) return
        if (result.availableVersionCode?.toString() == dismissedVersion()) return
        _prompt.value = result
    }

    /** Closes the prompt and remembers this store version as declined. */
    suspend fun dismiss() {
        val current = _prompt.value ?: return
        _prompt.value = null
        val code = current.availableVersionCode?.toString() ?: return
        runCatching { store?.write(DismissedKey, code) }
    }

    /** Starts the store's update flow. Returns whether it was shown. */
    suspend fun startUpdate(): Boolean {
        val current = _prompt.value ?: return false
        val started = runCatching { gateway.startUpdate(current) }.getOrDefault(false)
        if (started) _prompt.value = null
        return started
    }

    private suspend fun dismissedVersion(): String? =
        runCatching { store?.read(DismissedKey) }.getOrNull()

    companion object {
        const val DismissedKey = "updates.dismissedVersionCode.v1"
    }
}
