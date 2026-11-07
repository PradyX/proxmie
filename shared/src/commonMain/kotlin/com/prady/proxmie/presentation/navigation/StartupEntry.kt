package com.prady.proxmie.presentation.navigation

/** What the nav graph must do when it opens on an already-restored screen. */
internal enum class StartupEntryAction {
    None,
    MarkResolved,
    RestoreSession,
}

/**
 * Android can reclaim the process while the task stays in recents. Tapping a
 * notification then restores the NavHost directly onto a pushed screen,
 * skipping Splash and its connection restore. Restore the saved profile in
 * that case. A configuration change is different: the live session is still
 * in memory, so only the entry needs to be marked resolved — restoring again
 * would drop the ticket and reconnect for no reason.
 */
internal fun startupEntryAction(
    current: ProxmoxDestination?,
    entryResolved: Boolean,
    hasSavedSession: Boolean,
): StartupEntryAction = when {
    current == null || entryResolved -> StartupEntryAction.None
    hasSavedSession -> StartupEntryAction.MarkResolved
    else -> StartupEntryAction.RestoreSession
}