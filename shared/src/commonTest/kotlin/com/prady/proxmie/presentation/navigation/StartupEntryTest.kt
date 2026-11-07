package com.prady.proxmie.presentation.navigation

import kotlin.test.Test
import kotlin.test.assertEquals

class StartupEntryTest {

    @Test
    fun aRestoredPushedScreenWithoutASessionRestoresIt() {
        assertEquals(
            StartupEntryAction.RestoreSession,
            startupEntryAction(
                current = ProxmoxDestination.NotificationPreferences,
                entryResolved = false,
                hasSavedSession = false,
            ),
        )
    }

    @Test
    fun splashStillOwnsTheNormalLaunchRestore() {
        assertEquals(
            StartupEntryAction.None,
            startupEntryAction(
                current = null,
                entryResolved = false,
                hasSavedSession = false,
            ),
        )
    }

    @Test
    fun aResolvedEntryNeverRestoresAgain() {
        assertEquals(
            StartupEntryAction.None,
            startupEntryAction(
                current = ProxmoxDestination.Home,
                entryResolved = true,
                hasSavedSession = false,
            ),
        )
    }

    @Test
    fun aConfigurationChangeKeepsTheInMemorySession() {
        assertEquals(
            StartupEntryAction.MarkResolved,
            startupEntryAction(
                current = ProxmoxDestination.Settings,
                entryResolved = false,
                hasSavedSession = true,
            ),
        )
    }
}