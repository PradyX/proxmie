package com.prady.proxmie.data.connections

import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.connections.LivePhase
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SAVED_PIN =
    "5c3f4286ef69fba4947ade638a6c058a6ae8a2637cabfe01c54319aca6cd25d7"

/**
 * The saved inventory and credential are all restore needs; the transport is
 * the boundary where the reviewed leaf has to appear.
 */
private class SavedStore(private val saved: SavedConnection) : ConnectionStore {
    override suspend fun load(): SavedConnection = saved

    override suspend fun credentialFor(profile: SavedConnection): ConnectionCredential =
        ApiToken(profile.tokenId, "synthetic-not-a-real-token")

    override suspend fun save(profile: SavedConnection, credential: ConnectionCredential) = Unit

    override suspend fun saveMetadata(profile: SavedConnection) = Unit

    override suspend fun remove(id: String) = Unit
}

class LiveConnectionControllerTest {
    private fun saved(fingerprint: String) = SavedConnection(
        id = "server-" + "a".repeat(32),
        name = "Home lab",
        primary = ServerAddress.parse("https://pve.lab:8006"),
        kind = AddressKind.other,
        tokenId = "root@pve!companion",
        primaryFingerprint = fingerprint,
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
}
