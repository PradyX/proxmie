package com.prady.proxmie.presentation.navigation

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * Navigation intents that must fire exactly once — the KMP stand-in for the
 * Flutter router's `go`/`pop` calls made from application code.
 *
 * A buffered [Channel] rather than shared state: a re-collection (recomposition,
 * returning to the foreground) never replays a navigation that already happened,
 * and an intent sent before the collector starts is delivered when it does.
 */
class NavigationEvents {
    private val channel = Channel<NavigationEvent>(capacity = Channel.BUFFERED)

    val events: Flow<NavigationEvent> = channel.receiveAsFlow()

    fun send(event: NavigationEvent) {
        channel.trySend(event)
    }
}

/** One-shot navigation intents emitted by screens and view models. */
sealed interface NavigationEvent {
    /** Splash decided where the app starts. */
    data class Session(val hasSession: Boolean) : NavigationEvent

    /** A connection was verified; enter the signed-in shell and finish setup. */
    data object EnterSession : NavigationEvent

    /** A connection was verified, or the user asked to set up a new one. */
    data object OpenConnections : NavigationEvent

    /** The stored session was dropped; return to setup with a clean back stack. */
    data object ResetToConnections : NavigationEvent

    /** Open the cluster home. */
    data object OpenHome : NavigationEvent

    data class OpenGuest(val guestKey: String) : NavigationEvent

    /** Open the full roster from a lab-brief line. */
    data object OpenGuests : NavigationEvent

    /** Open the node list from a lab-brief line. */
    data object OpenNodes : NavigationEvent

    /** Open the console of one guest. */
    data class OpenConsole(val guestKey: String) : NavigationEvent

    /** Open one guest's editable configuration and disk growth. */

    /** Open one catalog entry's details. */
    data class OpenScriptDetail(val slug: String) : NavigationEvent

    /** Open one catalog entry's interactive install page. */
    data class OpenScriptInstall(val slug: String) : NavigationEvent

    /** Open snapshots, backup, clone, provisioning and installers for one guest. */
    data class OpenScripts(val guestKey: String) : NavigationEvent

    /** Open cluster-level provisioning without choosing an existing guest. */
    data object OpenCreateGuest : NavigationEvent

    /** Open the active server's local operation journal. */
    data object OpenClusterActivity : NavigationEvent

    /** Open cluster-level template reuse without choosing an existing guest. */
    data object OpenReuseTemplate : NavigationEvent

    /** Open one node's live status detail. */
    data class OpenNode(val node: String) : NavigationEvent

    /** Open one node's bounded journal. */
    data class OpenJournal(val node: String) : NavigationEvent

    /** Open one guest's bounded, read-only activity timeline. */
    data class OpenGuestActivity(val guestKey: String) : NavigationEvent

    /** Open the storage overview, one mount, or its physical disks. */
    data object OpenStorage : NavigationEvent
    data class OpenStorageDetail(val node: String, val storage: String) : NavigationEvent
    data class OpenSmart(val node: String, val storage: String) : NavigationEvent

    /** Open server-owned backup schedules or one job. */
    data object OpenBackups : NavigationEvent
    data class OpenBackup(val id: String) : NavigationEvent

    /** Open the notification and receipt timeline. */
    data object OpenNotifications : NavigationEvent

    /** Open the saved server's alert preferences. */
    data object OpenNotificationPreferences : NavigationEvent

    /** Open the saved server's self-hosted observer setup. */
    data object OpenObserverSetup : NavigationEvent

    /** Open the application and package licence browser. */
    data object OpenLicences : NavigationEvent

    /** Open the saved service links and guest discovery. */
    data object OpenServices : NavigationEvent

    /** Open settings and appearance. */
    data object OpenSettings : NavigationEvent
}
