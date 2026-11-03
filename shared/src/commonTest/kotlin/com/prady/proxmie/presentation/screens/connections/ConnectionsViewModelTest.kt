package com.prady.proxmie.presentation.screens.connections

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.connections.SecondFactor
import com.prady.proxmie.domain.connections.SecondFactorChallenge
import com.prady.proxmie.domain.connections.TicketAuthentication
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

private class SetupTransport(var failure: ConnectionFailure? = null) : ProxmoxTransport {
    override suspend fun inspect(address: ServerAddress, expectedFingerprint: String?) = CERT
    override suspend fun login(
        address: ServerAddress,
        credential: PasswordCredential,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()
    override suspend fun completeSecondFactor(
        address: ServerAddress,
        challenge: SecondFactorChallenge,
        factor: SecondFactor,
        code: String,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()
    override suspend fun renew(
        address: ServerAddress,
        session: TicketAuthentication,
        certificate: CertificateDetails,
    ): TicketAuthentication = throw UnsupportedOperationException()
    override suspend fun read(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Map<String, Any?> = throw (failure ?: UnsupportedOperationException())
    override suspend fun resources(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): Any? = throw UnsupportedOperationException()
    override suspend fun resourcesJson(
        address: ServerAddress,
        token: RequestAuthentication,
        certificate: CertificateDetails,
    ): kotlinx.serialization.json.JsonElement = throw UnsupportedOperationException()
}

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

    private fun viewModel(storage: FakeStorage = FakeStorage(), transport: SetupTransport = SetupTransport()): Pair<
        ConnectionsViewModel,
        FakeStorage,
        > {
        val controller = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(storage, kotlinx.serialization.json.Json),
        )
        return ConnectionsViewModel(controller) to storage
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
        val transport = SetupTransport(
            ConnectionFailure(
                ConnectionProblem.unreachable,
                "I can't reach this address. Check your network, server and port, then retry.",
            ),
        )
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
}