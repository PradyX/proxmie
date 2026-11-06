package com.prady.proxmie.data.connections

import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionRoute
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.connections.LivePhase
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SAVED_PIN =
    "5c3f4286ef69fba4947ade638a6c058a6ae8a2637cabfe01c54319aca6cd25d7"

/**
 * The saved inventory and credential are all restore needs; the transport is
 * the boundary where the reviewed leaf has to appear.
 */
private class SavedStore(initial: SavedConnection) : ConnectionStore {
    var saved: SavedConnection? = initial
    var removed: String? = null
    var failRemove: ConnectionFailure? = null

    override suspend fun load(): SavedConnection? = saved

    override suspend fun credentialFor(profile: SavedConnection): ConnectionCredential =
        ApiToken(profile.tokenId, "synthetic-not-a-real-token")

    override suspend fun save(profile: SavedConnection, credential: ConnectionCredential) {
        saved = profile
    }

    override suspend fun saveMetadata(profile: SavedConnection) {
        saved = profile
    }

    override suspend fun remove(id: String) {
        failRemove?.let { throw it }
        removed = id
        saved = null
    }
}

class LiveConnectionControllerTest {
    private fun saved(
        fingerprint: String,
        localBackup: ServerAddress? = null,
        backupFingerprint: String? = null,
    ) = SavedConnection(
        id = "server-" + "a".repeat(32),
        name = "Home lab",
        primary = ServerAddress.parse("https://pve.lab:8006"),
        kind = AddressKind.other,
        tokenId = "root@pve!companion",
        primaryFingerprint = fingerprint,
        localBackup = localBackup,
        backupFingerprint = backupFingerprint,
        autoConnect = true,
    )

    private fun controller(
        saved: SavedConnection,
        transport: FakeProxmoxTransport,
    ): LiveConnectionController = LiveConnectionController(
        ProxmoxClient(transport),
        SavedStore(saved),
    )

    /**
     * Restoring used to reconnect with a null fingerprint. The self-signed
     * server then failed system trust and setup appeared despite a saved
     * login. The reviewed leaf must reach the probe unchanged.
     */
    @Test
    fun restoreReconnectsWithTheSavedPrimaryFingerprint() = runTest {
        val transport = FakeProxmoxTransport()
        val controller = controller(saved(SAVED_PIN), transport)

        assertTrue(controller.restore())

        assertEquals(SAVED_PIN, transport.inspectFingerprints.single())
        assertEquals(LivePhase.connected, controller.state.value.phase)
    }

    /**
     * A profile saved without a reviewed leaf uses the zero placeholder;
     * restore must still attempt the connection instead of refusing it.
     */
    @Test
    fun restoreStillRunsWhenNoLeafWasReviewed() = runTest {
        val placeholder = "0".repeat(64)
        val transport = FakeProxmoxTransport()
        val controller = controller(saved(placeholder), transport)

        assertTrue(controller.restore())

        assertEquals(placeholder, transport.inspectFingerprints.single())
        assertEquals(LivePhase.connected, controller.state.value.phase)
    }

    @Test
    fun recheckUsesPrimaryAndReportsPrimaryRoute() = runTest {
        val transport = FakeProxmoxTransport()
        val controller = controller(saved(SAVED_PIN), transport)
        assertTrue(controller.restore())

        val result = assertNotNull(controller.recheckSaved())

        assertTrue(result.success)
        assertEquals(ConnectionRoute.primary, result.route)
        assertFalse(result.backupAttempted)
        assertEquals("https://pve.lab:8006", transport.inspectAddresses.last().url)
    }

    /** A fallback is only useful if the verified backup can actually become active. */
    @Test
    fun recheckFallsBackToVerifiedBackupWhenPrimaryIsUnreachable() = runTest {
        val backup = ServerAddress.parse("https://backup.lab:8006")
        val transport = FakeProxmoxTransport()
        val controller = controller(
            saved(SAVED_PIN, localBackup = backup, backupFingerprint = SAVED_PIN),
            transport,
        )
        assertTrue(controller.restore())
        transport.failInspectAddress = "https://pve.lab:8006"

        val result = assertNotNull(controller.recheckSaved())

        assertTrue(result.success)
        assertEquals(ConnectionRoute.localBackup, result.route)
        assertTrue(result.backupAttempted)
        assertEquals("https://backup.lab:8006", controller.state.value.verification?.activeUrl)
        assertEquals(backup, transport.inspectAddresses.last())
    }

    @Test
    fun disconnectDisablesAutoConnectButKeepsTheProfile() = runTest {
        val store = SavedStore(saved(SAVED_PIN))
        val controller = LiveConnectionController(ProxmoxClient(FakeProxmoxTransport()), store)
        assertTrue(controller.restore())

        assertTrue(controller.disconnect())

        assertEquals(false, store.saved?.autoConnect)
        assertEquals(false, controller.state.value.saved?.autoConnect)
        assertEquals(LivePhase.disconnected, controller.state.value.phase)
        assertNotNull(controller.state.value.saved)
    }

    @Test
    fun removeDeletesTheProfileAndClearsTheLiveState() = runTest {
        val store = SavedStore(saved(SAVED_PIN))
        val controller = LiveConnectionController(ProxmoxClient(FakeProxmoxTransport()), store)
        assertTrue(controller.restore())
        val id = assertNotNull(store.saved).id

        assertTrue(controller.remove())

        assertEquals(id, store.removed)
        assertNull(store.saved)
        assertEquals(LiveConnectionState(), controller.state.value)
    }

    @Test
    fun aFailedRemoveKeepsTheProfileAndReportsTheStorageFailure() = runTest {
        val store = SavedStore(saved(SAVED_PIN))
        val controller = LiveConnectionController(ProxmoxClient(FakeProxmoxTransport()), store)
        assertTrue(controller.restore())
        store.failRemove = ConnectionFailure(
            ConnectionProblem.storage,
            "Synthetic removal failure",
        )

        assertFalse(controller.remove())

        assertNotNull(store.saved)
        assertEquals(ConnectionProblem.storage, controller.state.value.failure?.problem)
    }

    @Test
    fun recheckDoesNotFallBackAfterAnAuthenticationFailure() = runTest {
        val backup = ServerAddress.parse("https://backup.lab:8006")
        val transport = FakeProxmoxTransport()
        val controller = controller(
            saved(SAVED_PIN, localBackup = backup, backupFingerprint = SAVED_PIN),
            transport,
        )
        assertTrue(controller.restore())
        transport.failEverything = com.prady.proxmie.domain.connections.ConnectionFailure(
            com.prady.proxmie.domain.connections.ConnectionProblem.authentication,
            "Synthetic sign-in failure.",
        )

        val result = assertNotNull(controller.recheckSaved())

        assertFalse(result.success)
        assertEquals(ConnectionRoute.primary, result.route)
        assertFalse(result.backupAttempted)
        assertEquals("https://pve.lab:8006", transport.inspectAddresses.last().url)
    }
}
