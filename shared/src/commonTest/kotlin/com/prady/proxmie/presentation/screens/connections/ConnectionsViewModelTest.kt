package com.prady.proxmie.presentation.screens.connections

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.testing.FAKE_CERT
import com.prady.proxmie.testing.FakeProxmoxTransport
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.AuthenticationMethod
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.SavedConnection
import kotlinx.serialization.json.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val CERT = CertificateDetails(
    fingerprint = "c".repeat(64),
    subject = "Synthetic setup endpoint",
    issuer = "Synthetic setup issuer",
    validFrom = Instant.parse("2020-01-01T00:00:00Z"),
    validUntil = Instant.parse("2100-01-01T00:00:00Z"),
)

private class FakeStorage : SecureStorage {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

private data class FailedChangedRestore(
    val live: LiveConnectionController,
    val saved: SavedConnection,
    val transport: FakeProxmoxTransport,
    val store: SecureConnectionStore,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(storage: FakeStorage = FakeStorage(), transport: FakeProxmoxTransport = FakeProxmoxTransport()): Pair<
        ConnectionsViewModel,
        FakeStorage,
        > {
        val controller = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(storage, kotlinx.serialization.json.Json),
        )
        return ConnectionsViewModel(controller) to storage
    }

    private suspend fun failedRestore(): Pair<LiveConnectionController, SavedConnection> {
        val store = SecureConnectionStore(FakeStorage(), Json)
        val saved = SavedConnection(
            id = "server-" + "b".repeat(32),
            name = "Home lab",
            primary = ServerAddress.parse("https://pve.lab:8006"),
            kind = AddressKind.other,
            tokenId = "root@pve!companion",
            primaryFingerprint = FAKE_CERT.fingerprint,
        )
        store.save(saved, ApiToken(saved.tokenId, "synthetic-not-a-real-token"))
        val live = LiveConnectionController(
            ProxmoxClient(
                FakeProxmoxTransport().apply {
                    failEverything = ConnectionFailure(
                        ConnectionProblem.certificate,
                        "The certificate needs review.",
                        FAKE_CERT,
                    )
                },
            ),
            store,
        )
        assertFalse(live.restore())
        return live to saved
    }

    private data class RestoredRetention(
        val live: LiveConnectionController,
        val saved: SavedConnection,
        val transport: FakeProxmoxTransport,
        val storage: FakeStorage,
    )

    /** A verified saved server whose secret is only in secure storage. */
    private suspend fun restoredRetention(): RestoredRetention {
        val storage = FakeStorage()
        val store = SecureConnectionStore(storage, Json)
        val saved = SavedConnection(
            id = "server-" + "f".repeat(32),
            name = "Home lab",
            primary = ServerAddress.parse("https://pve.lab:8006"),
            kind = AddressKind.other,
            tokenId = "root@pve!companion",
            primaryFingerprint = FAKE_CERT.fingerprint,
        )
        store.save(saved, ApiToken(saved.tokenId, "synthetic-previous-secret"))
        val transport = FakeProxmoxTransport()
        val live = LiveConnectionController(ProxmoxClient(transport), store)
        assertTrue(live.restore())
        return RestoredRetention(live, saved, transport, storage)
    }

    private suspend fun failedChangedCertificateRestore(): FailedChangedRestore {
        val store = SecureConnectionStore(FakeStorage(), Json)
        val saved = SavedConnection(
            id = "server-" + "c".repeat(32),
            name = "Home lab",
            primary = ServerAddress.parse("https://pve.lab:8006"),
            kind = AddressKind.other,
            tokenId = "root@pve!companion",
            primaryFingerprint = "a".repeat(64),
        )
        store.save(saved, ApiToken(saved.tokenId, "synthetic-old-secret"))
        val transport = FakeProxmoxTransport().apply {
            failEverything = ConnectionFailure(
                ConnectionProblem.certificateChanged,
                "The server presented a different certificate.",
                FAKE_CERT,
            )
        }
        val live = LiveConnectionController(ProxmoxClient(transport), store)

        assertFalse(live.restore())
        assertEquals(saved.primaryFingerprint, transport.inspectFingerprints.single())

        return FailedChangedRestore(live, saved, transport, store)
    }

    /**
     * The whole recovery path must send the newly reviewed leaf, not the pin
     * still stored from the previous certificate, and the save must persist it.
     */
    @Test
    fun approvingAChangedCertificateUsesThatPinForTheVerifiedReconnect() = runTest {
        val failed = failedChangedCertificateRestore()
        val vm = ConnectionsViewModel(failed.live)

        vm.reviewCertificate()
        assertNotNull(vm.uiState.value.certificate)
        vm.approveCertificate()
        assertEquals(2, vm.uiState.value.step)

        vm.onSecretChange("synthetic-replacement-secret")
        vm.next()
        assertEquals(FINAL_SETUP_STEP, vm.uiState.value.step)

        failed.transport.failEverything = null
        vm.connect()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertNull(state.failure)
        assertTrue(state.connected)
        assertEquals(FAKE_CERT.fingerprint, failed.transport.inspectFingerprints.last())
        assertTrue(failed.transport.inspectFingerprints.last() != failed.saved.primaryFingerprint)
        assertEquals(FAKE_CERT.fingerprint, failed.store.load()?.primaryFingerprint)
    }

    @Test
    fun aFailedRestoreSeedsSetupWithTheSavedServerAndFailure() = runTest {
        val (live, saved) = failedRestore()

        val state = ConnectionsViewModel(live).uiState.value

        assertEquals(saved.primary.url, state.address)
        assertEquals(saved.name, state.name)
        assertEquals(saved.tokenId, state.tokenId)
        assertTrue(state.editing)
        assertNotNull(state.failure)
        assertTrue(state.canReviewCertificate)
    }

    @Test
    fun approvingARestoreCertificateReturnsToCredentialsInsteadOfConnecting() = runTest {
        val (live, _) = failedRestore()
        val vm = ConnectionsViewModel(live)

        vm.reviewCertificate()
        assertNotNull(vm.uiState.value.certificate)
        vm.approveCertificate()

        assertEquals(2, vm.uiState.value.step)
        assertNull(vm.uiState.value.certificate)
        assertNotNull(vm.uiState.value.formError)
    }

    @Test
    fun rejectsARejectedAddressBeforeAdvancing() = runTest {
        val (vm, _) = viewModel()
        vm.onAddressChange("not a host")
        vm.next()
        assertEquals(0, vm.uiState.value.step)
        assertNotNull(vm.uiState.value.formError)
    }

    @Test
    fun rejectsPlainHttpBecauseCredentialsWouldTravelInTheClear() = runTest {
        val (vm, _) = viewModel()
        vm.onAddressChange("http://pve.lab:8006")
        vm.next()
        assertEquals(0, vm.uiState.value.step)
        assertEquals("Use HTTPS for real credentials.", vm.uiState.value.formError)
    }

    @Test
    fun aBackupThatIsTheSameAddressIsRefused() = runTest {
        val (vm, _) = viewModel()
        vm.onAddressChange("https://pve.lab:8006")
        vm.next()
        assertEquals(1, vm.uiState.value.step)
        vm.onAddBackupChange(true)
        vm.onBackupChange("pve.lab:8006")
        vm.next()
        assertEquals(1, vm.uiState.value.step)
        assertEquals(
            "The backup needs a different address for the same server.",
            vm.uiState.value.formError,
        )
    }

    @Test
    fun theUsernameRealmBecomesItsOwnField() = runTest {
        val (vm, _) = viewModel()
        vm.onMethodChange(com.prady.proxmie.domain.connections.AuthenticationMethod.password)
        vm.onUsernameChange("root@pve")
        assertEquals("root", vm.uiState.value.username)
        assertEquals("pve", vm.uiState.value.realm)

        vm.onUsernameChange("root@lab.internal")
        assertEquals("root", vm.uiState.value.username)
        assertEquals("custom", vm.uiState.value.realm)
        assertEquals("lab.internal", vm.uiState.value.customRealm)
    }

    @Test
    fun aFailedConnectSavesNothingAndShowsTheReason() = runTest {
        val transport = FakeProxmoxTransport().apply {
            failEverything = ConnectionFailure(
                ConnectionProblem.unreachable,
                "I can't reach this address. Check your network, server and port, then retry.",
            )
        }
        val (vm, storage) = viewModel(transport = transport)
        vm.onAddressChange("https://pve.lab:8006")
        vm.next()
        vm.next()
        vm.onTokenIdChange("root@pve!companion")
        vm.onSecretChange("synthetic-not-a-real-token")
        vm.next()
        assertEquals(FINAL_SETUP_STEP, vm.uiState.value.step)

        vm.connect()
        advanceUntilIdle()

        assertEquals(ConnectionProblem.unreachable, vm.uiState.value.failure?.problem)
        assertNull(vm.uiState.value.certificate)
        assertTrue(storage.values.isEmpty())
    }

    /**
     * A saved server already occupies secure storage, so setup updates that
     * record. Before this regression test the controller always minted a new
     * id and the store refused it as a different connection, which surfaced as
     * "I couldn't access secure storage."
     */
    @Test
    fun updatingTheSavedServerReusesItsIdInsteadOfFailingStorage() = runTest {
        val storage = FakeStorage()
        val store = SecureConnectionStore(storage, Json)
        val saved = SavedConnection(
            id = "server-" + "a".repeat(32),
            name = "Home lab",
            primary = ServerAddress.parse("https://pve.lab:8006"),
            kind = AddressKind.other,
            tokenId = "root@pve!companion",
            primaryFingerprint = "d".repeat(64),
        )
        store.save(saved, ApiToken(saved.tokenId, "synthetic-previous-secret"))

        val (vm, _) = viewModel(storage = storage)
        vm.onAddressChange("https://pve.lab:8006")
        vm.next()
        vm.next()
        vm.onTokenIdChange("root@pve!companion")
        vm.onSecretChange("synthetic-replacement-secret")
        vm.next()

        vm.connect()
        advanceUntilIdle()

        assertNull(vm.uiState.value.failure)
        assertTrue(vm.uiState.value.connected)
        val catalog = storage.values.getValue(SecureConnectionStore.CATALOG_KEY)
        assertEquals(saved.id, SecureConnectionStore.decode(catalog).id)
    }

    /**
     * Flutter's `_canRetainCredential`: editing the saved server and leaving
     * the secret blank must reuse the stored secret, not send an empty one.
     */
    @Test
    fun aBlankSecretOnTheSavedServerReusesTheStoredToken() = runTest {
        val restored = restoredRetention()
        val vm = ConnectionsViewModel(restored.live)

        assertEquals("", vm.uiState.value.secret)
        assertTrue(vm.uiState.value.editing)
        assertTrue(vm.uiState.value.canRetainCredential)

        vm.next()
        vm.next()
        assertEquals(2, vm.uiState.value.step)
        vm.next()
        assertEquals(FINAL_SETUP_STEP, vm.uiState.value.step)

        val readsBefore = restored.transport.readTokens.size
        vm.connect()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertNull(state.failure)
        assertTrue(state.connected)
        assertEquals("", state.secret)
        assertEquals(readsBefore + 1, restored.transport.readTokens.size)
        val sent = restored.transport.readTokens.last() as ApiToken
        assertEquals("root@pve!companion", sent.id)
        assertEquals("synthetic-previous-secret", sent.secretForStorage)
        assertEquals(
            "synthetic-previous-secret",
            restored.storage.values[SecureConnectionStore.tokenKey(restored.saved.id)],
        )
    }

    /**
     * A self-signed server stops the save for certificate review. Approving
     * that leaf must resume the save, not strand the user back on the form
     * with a blank secret they were told they could leave blank.
     */
    @Test
    fun approvingACertificateDuringASaveResumesTheBlankSecretConnect() = runTest {
        val restored = restoredRetention()
        val vm = ConnectionsViewModel(restored.live)
        vm.next()
        vm.next()
        vm.next()
        assertEquals(FINAL_SETUP_STEP, vm.uiState.value.step)

        restored.transport.failEverything = ConnectionFailure(
            ConnectionProblem.certificate,
            "The certificate needs review.",
            FAKE_CERT,
        )
        vm.connect()
        advanceUntilIdle()
        assertEquals(FINAL_SETUP_STEP, vm.uiState.value.step)
        assertNotNull(vm.uiState.value.certificate)
        assertFalse(vm.uiState.value.connected)

        restored.transport.failEverything = null
        val readsBefore = restored.transport.readTokens.size
        vm.approveCertificate()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertNull(state.certificate)
        assertNull(state.formError)
        assertNull(state.failure)
        assertTrue(state.connected)
        assertEquals("", state.secret)
        assertEquals(readsBefore + 1, restored.transport.readTokens.size)
        assertEquals(
            "synthetic-previous-secret",
            (restored.transport.readTokens.last() as ApiToken).secretForStorage,
        )
    }

    @Test
    fun aChangedTokenIdRefusesBlankSecretRetentionWithoutTouchingTheServer() = runTest {
        val restored = restoredRetention()
        val vm = ConnectionsViewModel(restored.live)
        vm.next()
        vm.next()

        vm.onTokenIdChange("root@pve!other")
        assertFalse(vm.uiState.value.canRetainCredential)

        val readsBefore = restored.transport.readTokens.size
        vm.next()
        assertEquals(2, vm.uiState.value.step)
        assertEquals("Enter the token secret to continue.", vm.uiState.value.formError)

        vm.connect()
        advanceUntilIdle()
        assertEquals(readsBefore, restored.transport.readTokens.size)
        assertFalse(vm.uiState.value.connected)

        vm.onMethodChange(AuthenticationMethod.password)
        assertFalse(vm.uiState.value.canRetainCredential)
    }

    @Test
    fun theControllerRefusesRetentionWhenTheIdentityNoLongerMatches() = runTest {
        val restored = restoredRetention()
        val inspectionsBefore = restored.transport.inspectAddresses.size

        assertFalse(
            restored.live.connectAndSaveRetainingCredential(
                name = "Home lab",
                primary = restored.saved.primary,
                kind = restored.saved.kind,
                localBackup = null,
                authenticationMethod = AuthenticationMethod.apiToken,
                credentialId = "root@pve!other",
                approvedFingerprint = null,
            ),
        )

        assertEquals(ConnectionProblem.authentication, restored.live.state.value.failure?.problem)
        assertEquals(
            "That sign-in identity no longer matches the saved connection. Enter the secret to reconnect.",
            restored.live.state.value.failure?.message,
        )
        // Refused before any certificate inspection or credential request.
        assertEquals(inspectionsBefore, restored.transport.inspectAddresses.size)
    }

    @Test
    fun aMissingStoredSecretFailsRetentionBeforeAnyNetworkCall() = runTest {
        val restored = restoredRetention()
        restored.storage.values.remove(SecureConnectionStore.tokenKey(restored.saved.id))
        val inspectionsBefore = restored.transport.inspectAddresses.size

        assertFalse(
            restored.live.connectAndSaveRetainingCredential(
                name = "Home lab",
                primary = restored.saved.primary,
                kind = restored.saved.kind,
                localBackup = null,
                authenticationMethod = AuthenticationMethod.apiToken,
                credentialId = restored.saved.tokenId,
                approvedFingerprint = null,
            ),
        )

        assertEquals(ConnectionProblem.authentication, restored.live.state.value.failure?.problem)
        assertEquals(inspectionsBefore, restored.transport.inspectAddresses.size)
    }
}