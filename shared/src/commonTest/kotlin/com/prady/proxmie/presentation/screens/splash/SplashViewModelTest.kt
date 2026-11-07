package com.prady.proxmie.presentation.screens.splash

import com.prady.proxmie.data.connections.ConnectionStore
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.LivePhase
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.testing.FAKE_CERT
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private class FixedStore(private val profile: SavedConnection?) : ConnectionStore {
    override suspend fun load(): SavedConnection? = profile

    override suspend fun credentialFor(profile: SavedConnection): ConnectionCredential =
        ApiToken(profile.tokenId, "synthetic-not-a-real-token")

    override suspend fun save(profile: SavedConnection, credential: ConnectionCredential) = Unit

    override suspend fun saveMetadata(profile: SavedConnection) = Unit

    override suspend fun remove(id: String) = Unit
}

private fun savedProfile() = SavedConnection(
    id = "server-" + "e".repeat(32),
    name = "Home lab",
    primary = ServerAddress.parse("https://pve.lab:8006"),
    kind = AddressKind.other,
    tokenId = "root@pve!companion",
    primaryFingerprint = FAKE_CERT.fingerprint,
)

/**
 * Flutter's `ProxmieApp` routes `/` to `/home` when `saved?.id != null` and the
 * connection is not busy, before and independent of reachability
 * (`main:lib/app.dart:34-43`). A failed cold-start probe must therefore still
 * open Home, where the shell shows the unreachable state and retry action.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SplashViewModelTest {

    @Test
    fun aSavedProfileOpensHomeEvenWhenTheColdStartProbeIsUnreachable() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val saved = savedProfile()
            val transport = FakeProxmoxTransport().apply {
                failInspectAddresses += saved.primary.url
            }
            val live = LiveConnectionController(
                ProxmoxClient(transport),
                FixedStore(saved),
            )

            val viewModel = SplashViewModel(live)
            advanceUntilIdle()

            assertTrue(viewModel.hasSession.value == true)
            assertEquals(saved.id, live.state.value.saved?.id)
            assertEquals(LivePhase.failed, live.state.value.phase)
            assertEquals(ConnectionProblem.unreachable, live.state.value.failure?.problem)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun noSavedProfileStillOpensSetup() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val live = LiveConnectionController(
                ProxmoxClient(FakeProxmoxTransport()),
                FixedStore(null),
            )

            val viewModel = SplashViewModel(live)
            advanceUntilIdle()

            assertFalse(viewModel.hasSession.value == true)
            assertNotNull(viewModel.hasSession.value)
            assertEquals(null, live.state.value.saved)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
