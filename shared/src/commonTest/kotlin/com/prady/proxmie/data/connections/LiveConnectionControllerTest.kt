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
import com.prady.proxmie.testing.FAKE_CERT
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
    var metadataWrites = 0

    override suspend fun load(): SavedConnection? = saved

    override suspend fun credentialFor(profile: SavedConnection): ConnectionCredential =
        ApiToken(profile.tokenId, "synthetic-not-a-real-token")

    override suspend fun save(profile: SavedConnection, credential: ConnectionCredential) {
        saved = profile
    }

    override suspend fun saveMetadata(profile: SavedConnection) {
        metadataWrites++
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
        autoConnect: Boolean = true,
    ) = SavedConnection(
        id = "server-" + "a".repeat(32),
        name = "Home lab",
        primary = ServerAddress.parse("https://pve.lab:8006"),
        kind = AddressKind.other,
        tokenId = "root@pve!companion",
        primaryFingerprint = fingerprint,
        localBackup = localBackup,
        backupFingerprint = backupFingerprint,
        autoConnect = autoConnect,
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

    @Test
    fun savedCardReconnectUsesTheReviewedPrimaryAndEnablesAutoConnect() = runTest {
        val store = SavedStore(saved(SAVED_PIN, autoConnect = false))
        val transport = FakeProxmoxTransport()
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertFalse(controller.restore())

        assertTrue(controller.reconnect())

        assertEquals(listOf<String?>(SAVED_PIN), transport.inspectFingerprints)
        assertEquals(LivePhase.connected, controller.state.value.phase)
        assertTrue(assertNotNull(store.saved).autoConnect)
    }

    @Test
    fun savedCardReconnectUsesOnlyAVerifiedBackupAfterAnUnreachablePrimary() = runTest {
        val backup = ServerAddress.parse("https://backup.lab:8006")
        val store = SavedStore(
            saved(
                SAVED_PIN,
                localBackup = backup,
                backupFingerprint = SAVED_PIN,
                autoConnect = false,
            ),
        )
        val transport = FakeProxmoxTransport()
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertFalse(controller.restore())
        transport.failInspectAddresses += "https://pve.lab:8006"

        assertTrue(controller.reconnect())

        assertEquals(
            listOf("https://pve.lab:8006", "https://backup.lab:8006"),
            transport.inspectAddresses.map { it.url },
        )
        assertEquals("https://backup.lab:8006", controller.state.value.verification?.activeUrl)
        assertTrue(assertNotNull(store.saved).autoConnect)
        assertNull(controller.state.value.backupNote)
    }

    @Test
    fun savedCardReconnectReportsBothRoutesUnreachableWithoutEnablingAutoConnect() = runTest {
        val backup = ServerAddress.parse("https://backup.lab:8006")
        val store = SavedStore(
            saved(
                SAVED_PIN,
                localBackup = backup,
                backupFingerprint = SAVED_PIN,
                autoConnect = false,
            ),
        )
        val transport = FakeProxmoxTransport()
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertFalse(controller.restore())
        transport.failInspectAddresses += setOf("https://pve.lab:8006", "https://backup.lab:8006")

        assertFalse(controller.reconnect())

        assertEquals(ConnectionProblem.unreachable, controller.state.value.failure?.problem)
        assertEquals(
            "Neither your primary address nor your verified local backup is reachable. " +
                "Check your network and server, then retry.",
            controller.state.value.failure?.message,
        )
        assertFalse(assertNotNull(store.saved).autoConnect)
    }

    @Test
    fun savedCardReconnectNeverTriesAnUnverifiedBackup() = runTest {
        val backup = ServerAddress.parse("https://backup.lab:8006")
        val store = SavedStore(
            saved(SAVED_PIN, localBackup = backup, autoConnect = false),
        )
        val transport = FakeProxmoxTransport()
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertFalse(controller.restore())
        transport.failInspectAddresses += "https://pve.lab:8006"

        assertFalse(controller.reconnect())

        assertEquals(listOf("https://pve.lab:8006"), transport.inspectAddresses.map { it.url })
        assertEquals(ConnectionProblem.unreachable, controller.state.value.failure?.problem)
        assertFalse(assertNotNull(store.saved).autoConnect)
    }

    @Test
    fun verifyBackupStoresTheMatchingLeafWithoutSendingCredentials() = runTest {
        val backup = ServerAddress.parse("https://backup.lab:8006")
        val store = SavedStore(
            saved(
                FAKE_CERT.fingerprint,
                localBackup = backup,
                autoConnect = false,
            ),
        )
        val transport = FakeProxmoxTransport()
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertFalse(controller.restore())

        assertTrue(controller.verifyBackup())

        assertEquals(listOf(backup), transport.inspectAddresses)
        assertEquals(listOf<String?>(FAKE_CERT.fingerprint), transport.inspectFingerprints)
        assertEquals(FAKE_CERT.fingerprint, assertNotNull(store.saved).backupFingerprint)
        assertEquals(1, store.metadataWrites)
        assertEquals(LivePhase.disconnected, controller.state.value.phase)
        assertEquals("Local backup certificate verified.", controller.state.value.backupNote)
    }

    @Test
    fun verifyBackupRejectsADifferentLeafWithFluttersExactCopy() = runTest {
        val backup = ServerAddress.parse("https://backup.lab:8006")
        val store = SavedStore(
            saved(
                FAKE_CERT.fingerprint,
                localBackup = backup,
                autoConnect = false,
            ),
        )
        val transport = FakeProxmoxTransport().apply {
            inspectCertificate = FAKE_CERT.copy(fingerprint = "e".repeat(64))
        }
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertFalse(controller.restore())

        assertFalse(controller.verifyBackup())

        assertEquals(ConnectionProblem.certificateChanged, controller.state.value.failure?.problem)
        assertEquals(
            "The backup certificate does not match the primary. No credentials were sent.",
            controller.state.value.failure?.message,
        )
        assertNull(assertNotNull(store.saved).backupFingerprint)
        assertEquals(0, store.metadataWrites)
    }

    @Test
    fun verifyBackupMapsATransportLeafChangeToTheSameExactCopy() = runTest {
        val backup = ServerAddress.parse("https://backup.lab:8006")
        val store = SavedStore(
            saved(
                SAVED_PIN,
                localBackup = backup,
                autoConnect = false,
            ),
        )
        val transport = FakeProxmoxTransport().apply {
            inspectFailure = ConnectionFailure(
                ConnectionProblem.certificateChanged,
                "Synthetic changed leaf.",
            )
        }
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertFalse(controller.restore())

        assertFalse(controller.verifyBackup())

        assertEquals(ConnectionProblem.certificateChanged, controller.state.value.failure?.problem)
        assertEquals(
            "The backup certificate does not match the primary. No credentials were sent.",
            controller.state.value.failure?.message,
        )
        assertNull(assertNotNull(store.saved).backupFingerprint)
        assertEquals(0, store.metadataWrites)
    }
}
