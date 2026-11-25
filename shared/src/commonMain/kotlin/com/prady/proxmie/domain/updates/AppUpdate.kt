package com.prady.proxmie.domain.updates

/**
 * The answer to one update check. The mobile store is the only authority: an
 * available update is reported exactly as the store reports it, and nothing is
 * inferred from a guessed build number. Debug APKs, sideloads, desktop and iOS
 * stay silent rather than predicting a release.
 */
sealed interface AppUpdateCheck {

    /** The store holds a newer release this build may install from. */
    data class Available(
        val storeLabel: String,
        /** The store's version code for the newer release, when it reports one. */
        val availableVersionCode: Int? = null,
        /** Release notes, in the store's order. Empty when the store reports none. */
        val notes: List<String> = emptyList(),
        /** Whole days the newer release has been available, when the store reports it. */
        val daysAvailable: Int? = null,
    ) : AppUpdateCheck

    /** A store answered and this build is current. */
    data object UpToDate : AppUpdateCheck

    /**
     * No store can be asked: a debug or sideloaded build, a platform without a
     * self-updating store, or a failed read. Always silent.
     */
    data object Unsupported : AppUpdateCheck
}

/** A platform's store-backed update source. Implementations never throw. */
interface AppUpdateGateway {

    /** Asks the store once. Returns [AppUpdateCheck.Unsupported] when it cannot be asked. */
    suspend fun check(): AppUpdateCheck

    /** Opens the store's own update flow. False when it could not be shown. */
    suspend fun startUpdate(update: AppUpdateCheck.Available): Boolean
}

/** Google Play on Android; silent on every other platform today. */
expect fun platformAppUpdateGateway(): AppUpdateGateway
