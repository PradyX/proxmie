package com.prady.proxmie.data.connections

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.AuthenticationMethod
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionRoute
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.connections.LivePhase
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.connections.SecondFactor
import com.prady.proxmie.domain.connections.SecondFactorChallenge
import com.prady.proxmie.domain.connections.TicketAuthentication
import com.prady.proxmie.testing.FAKE_CERT
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val SAVED_PIN =
    "5c3f4286ef69fba4947ade638a6c058a6ae8a2637cabfe01c54319aca6cd25d7"

/**
 * The saved inventory and credential are all restore needs; the transport is
 * the boundary where the reviewed leaf has to appear.
 */
private class SavedStore(initial: SavedConnection?) : ConnectionStore {
    var saved: SavedConnection? = initial
    var removed: String? = null
    var failRemove: ConnectionFailure? = null
    var metadataWrites = 0

    override suspend fun load(): SavedConnection? = saved

    override suspend fun credentialFor(profile: SavedConnection): ConnectionCredential =
        when (profile.authenticationMethod) {
            AuthenticationMethod.apiToken ->
                ApiToken(profile.tokenId, "synthetic-not-a-real-token")
            AuthenticationMethod.password ->
                PasswordCredential(profile.username, "synthetic-password")
        }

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

    private fun savedPassword(
        fingerprint: String,
        localBackup: ServerAddress? = null,
        backupFingerprint: String? = null,
        autoConnect: Boolean = true,
    ): SavedConnection = saved(fingerprint, localBackup, backupFingerprint, autoConnect).copy(
        authenticationMethod = AuthenticationMethod.password,
        tokenId = "",
        username = "root@pve",
    )

    private fun ticket(username: String = "root@pve"): TicketAuthentication {
        val now = nowInstant()
        val stamp = (now.toEpochMilliseconds() / 1000).toString(16).padStart(8, '0')
        return TicketAuthentication.parse(
            mapOf(
                "ticket" to "PVE:$username:$stamp::c3ludGhldGlj",
                "CSRFPreventionToken" to "ABCDEF12:c3ludGhldGlj",
                "username" to username,
            ),
            username,
            now,
        )
    }

    /**
     * A ticket the server issued [ago] ago, parsed as it was issued then, so a
     * test can hold a session the clock has since outlived.
     */
    private fun ticketIssued(ago: Duration, username: String = "root@pve"): TicketAuthentication {
        val issued = nowInstant() - ago
        val stamp = (issued.toEpochMilliseconds() / 1000).toString(16).padStart(8, '0')
        return TicketAuthentication.parse(
            mapOf(
                "ticket" to "PVE:$username:$stamp::c3ludGhldGlj",
                "CSRFPreventionToken" to "ABCDEF12:c3ludGhldGlj",
                "username" to username,
            ),
            username,
            issued,
        )
    }

    private suspend fun signedIn(
        transport: FakeProxmoxTransport,
        store: ConnectionStore,
    ): LiveConnectionController {
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertTrue(
            controller.connectAndSave(
                name = "Home lab",
                primary = ServerAddress.parse("https://pve.lab:8006"),
                kind = AddressKind.other,
                localBackup = null,
                credential = PasswordCredential("root@pve", "synthetic-password"),
                approvedFingerprint = null,
            ),
        )
        return controller
    }

    private fun challenge(username: String = "root@pve"): SecondFactorChallenge {
        val now = nowInstant()
        val stamp = (now.toEpochMilliseconds() / 1000).toString(16).padStart(8, '0')
        return assertNotNull(
            SecondFactorChallenge.fromLogin(
                mapOf(
                    "ticket" to "PVE:!tfa!%7B%22totp%22%3Atrue%7D:$stamp::c3ludGhldGlj",
                    "NeedTFA" to true,
                    "username" to username,
                ),
                username,
                now,
            ),
        )
    }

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

    @Test
    fun restoreFallsBackToTheVerifiedBackupAfterAnUnreachablePrimary() = runTest {
        val backup = ServerAddress.parse("https://backup.lab:8006")
        val transport = FakeProxmoxTransport().apply { loginSession = ticket() }
        val store = SavedStore(
            savedPassword(
                FAKE_CERT.fingerprint,
                localBackup = backup,
                backupFingerprint = FAKE_CERT.fingerprint,
            ),
        )
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        transport.failInspectAddresses += "https://pve.lab:8006"

        assertTrue(controller.restore())

        assertEquals("https://backup.lab:8006", controller.state.value.verification?.activeUrl)
        assertEquals(1, transport.loginCalls)
        assertEquals(LivePhase.connected, controller.state.value.phase)
    }

    @Test
    fun savedCardReconnectReusesTheOwnersSessionWithoutSigningInAgain() = runTest {
        val transport = FakeProxmoxTransport().apply { loginSession = ticket() }
        val store = SavedStore(null)
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertTrue(
            controller.connectAndSave(
                name = "Home lab",
                primary = ServerAddress.parse("https://pve.lab:8006"),
                kind = AddressKind.other,
                localBackup = null,
                credential = PasswordCredential("root@pve", "synthetic-password"),
                approvedFingerprint = null,
            ),
        )
        val first = assertNotNull(controller.activeSession)
        assertEquals(1, transport.loginCalls)

        assertTrue(controller.reconnect())

        assertEquals(1, transport.loginCalls)
        assertSame(first, controller.activeSession)
        assertEquals(LivePhase.connected, controller.state.value.phase)
    }

    @Test
    fun savedCardReconnectKeepsTheOwnersSessionForTheBackupFallback() = runTest {
        val backup = ServerAddress.parse("https://backup.lab:8006")
        val transport = FakeProxmoxTransport().apply { loginSession = ticket() }
        val store = SavedStore(null)
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertTrue(
            controller.connectAndSave(
                name = "Home lab",
                primary = ServerAddress.parse("https://pve.lab:8006"),
                kind = AddressKind.other,
                localBackup = backup,
                credential = PasswordCredential("root@pve", "synthetic-password"),
                approvedFingerprint = null,
            ),
        )
        assertEquals(1, transport.loginCalls)
        transport.failInspectAddresses += "https://pve.lab:8006"

        assertTrue(controller.reconnect())

        assertEquals(1, transport.loginCalls)
        assertEquals(backup.url, controller.state.value.verification?.activeUrl)
    }

    @Test
    fun savedCardReconnectSignsInAgainAfterTheBackupFingerprintChanges() = runTest {
        val backup = ServerAddress.parse("https://backup.lab:8006")
        val transport = FakeProxmoxTransport().apply { loginSession = ticket() }
        val store = SavedStore(savedPassword(FAKE_CERT.fingerprint, localBackup = backup))
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertTrue(controller.restore())
        assertEquals(1, transport.loginCalls)

        assertTrue(controller.verifyBackup())
        assertEquals(FAKE_CERT.fingerprint, assertNotNull(store.saved).backupFingerprint)

        assertTrue(controller.reconnect())

        assertEquals(2, transport.loginCalls)
    }

    @Test
    fun connectAndSaveClearsAPreviousSessionBeforeAChallengedSignIn() = runTest {
        val transport = FakeProxmoxTransport().apply { loginSession = ticket() }
        val store = SavedStore(null)
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertTrue(
            controller.connectAndSave(
                name = "Home lab",
                primary = ServerAddress.parse("https://pve.lab:8006"),
                kind = AddressKind.other,
                localBackup = null,
                credential = PasswordCredential("root@pve", "synthetic-password"),
                approvedFingerprint = null,
            ),
        )
        assertNotNull(controller.activeSession)
        transport.loginChallenge = challenge()

        assertFalse(
            controller.connectAndSave(
                name = "Home lab",
                primary = ServerAddress.parse("https://pve.lab:8006"),
                kind = AddressKind.other,
                localBackup = null,
                credential = PasswordCredential("root@pve", "synthetic-password"),
                approvedFingerprint = null,
            ),
        )

        assertNull(controller.activeSession)
        assertEquals(LivePhase.secondFactor, controller.state.value.phase)
    }

    @Test
    fun firstRunSecondFactorSavesTheCompletedSessionWithoutSigningInAgain() = runTest {
        val transport = FakeProxmoxTransport().apply {
            loginChallenge = challenge()
            completedSession = ticket()
        }
        val store = SavedStore(null)
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertFalse(
            controller.connectAndSave(
                name = "Home lab",
                primary = ServerAddress.parse("https://pve.lab:8006"),
                kind = AddressKind.other,
                localBackup = null,
                credential = PasswordCredential("root@pve", "synthetic-password"),
                approvedFingerprint = null,
            ),
        )
        assertEquals(LivePhase.secondFactor, controller.state.value.phase)
        assertNull(controller.activeSession)

        assertTrue(controller.submitSecondFactor(SecondFactor.totp, "123456"))

        assertEquals(1, transport.loginCalls)
        assertEquals(1, transport.completeSecondFactorCalls)
        assertEquals(LivePhase.connected, controller.state.value.phase)
        assertNotNull(controller.activeSession)
        assertEquals(FAKE_CERT.fingerprint, assertNotNull(store.saved).primaryFingerprint)
    }

    @Test
    fun connectAndSaveSavesAnUnreachableBackupAsUnverified() = runTest {
        val backup = ServerAddress.parse("https://backup.lab:8006")
        val transport = FakeProxmoxTransport().apply {
            failInspectAddresses += backup.url
        }
        val store = SavedStore(saved(SAVED_PIN))
        val controller = LiveConnectionController(ProxmoxClient(transport), store)

        assertTrue(
            controller.connectAndSave(
                name = "Home lab",
                primary = ServerAddress.parse("https://pve.lab:8006"),
                kind = AddressKind.other,
                localBackup = backup,
                credential = ApiToken("root@pve!companion", "synthetic-not-a-real-token"),
                approvedFingerprint = null,
            ),
        )

        assertNull(assertNotNull(store.saved).backupFingerprint)
        assertEquals(
            "Local backup is saved but unverified. Automatic fallback is off until its " +
                "certificate matches the primary.",
            controller.state.value.backupNote,
        )
        assertEquals(1, transport.readCalls)
        assertEquals(LivePhase.connected, controller.state.value.phase)
    }

    @Test
    fun connectAndSaveVerifiesTheBackupWithoutAnAuthenticatedRead() = runTest {
        val backup = ServerAddress.parse("https://backup.lab:8006")
        val transport = FakeProxmoxTransport()
        val store = SavedStore(saved(SAVED_PIN))
        val controller = LiveConnectionController(ProxmoxClient(transport), store)

        assertTrue(
            controller.connectAndSave(
                name = "Home lab",
                primary = ServerAddress.parse("https://pve.lab:8006"),
                kind = AddressKind.other,
                localBackup = backup,
                credential = ApiToken("root@pve!companion", "synthetic-not-a-real-token"),
                approvedFingerprint = null,
            ),
        )

        assertEquals(1, transport.readCalls)
        assertEquals(FAKE_CERT.fingerprint, assertNotNull(store.saved).backupFingerprint)
        assertEquals(
            listOf<String?>(null, FAKE_CERT.fingerprint),
            transport.inspectFingerprints,
        )
    }

    @Test
    fun savedCardReconnectClearsTheSessionAfterAnAuthenticationFailure() = runTest {
        val transport = FakeProxmoxTransport().apply { loginSession = ticket() }
        val store = SavedStore(null)
        val controller = LiveConnectionController(ProxmoxClient(transport), store)
        assertTrue(
            controller.connectAndSave(
                name = "Home lab",
                primary = ServerAddress.parse("https://pve.lab:8006"),
                kind = AddressKind.other,
                localBackup = null,
                credential = PasswordCredential("root@pve", "synthetic-password"),
                approvedFingerprint = null,
            ),
        )
        assertNotNull(controller.activeSession)
        transport.failEverything = ConnectionFailure(
            ConnectionProblem.authentication,
            "Synthetic sign-in failure.",
        )

        assertFalse(controller.reconnect())

        assertNull(controller.activeSession)
        assertEquals(LivePhase.failed, controller.state.value.phase)
    }

    /** Pollers ask on every read, so a live ticket must cost nothing. */
    @Test
    fun aLiveTicketIsNotRenewedByAPoll() = runTest {
        val transport = FakeProxmoxTransport().apply { loginSession = ticket() }
        val controller = signedIn(transport, SavedStore(null))

        assertTrue(controller.renewIfExpired())

        assertEquals(1, transport.loginCalls)
        assertEquals(0, transport.renewCalls)
        assertEquals(1, transport.readCalls)
    }

    /**
     * A sleep shorter than the renewal window must not need the password: the
     * full ticket renews itself, exactly as a saved-card reconnect does.
     */
    @Test
    fun aTicketLapsedInsideItsRenewalWindowRenewsItself() = runTest {
        val transport = FakeProxmoxTransport().apply {
            loginSession = ticketIssued(117.minutes)
            renewSession = ticket()
        }
        val controller = signedIn(transport, SavedStore(null))
        assertFalse(assertNotNull(controller.activeSession).usableAt(nowInstant()))

        assertTrue(controller.renewIfExpired())

        assertEquals(1, transport.renewCalls)
        assertEquals(1, transport.loginCalls)
        assertTrue(assertNotNull(controller.activeSession).usableAt(nowInstant()))
        assertEquals(LivePhase.connected, controller.state.value.phase)
    }

    /** Beyond the renewal window a poll signs in again with the saved credential. */
    @Test
    fun aTicketOlderThanItsRenewalWindowSignsInAgain() = runTest {
        val transport = FakeProxmoxTransport().apply { loginSession = ticketIssued(3.hours) }
        val controller = signedIn(transport, SavedStore(null))
        // The server issues a current ticket to a real sign-in.
        transport.loginSession = ticket()

        assertTrue(controller.renewIfExpired())

        assertEquals(2, transport.loginCalls)
        assertEquals(0, transport.renewCalls)
        assertTrue(assertNotNull(controller.activeSession).usableAt(nowInstant()))
        assertEquals(LivePhase.connected, controller.state.value.phase)
    }

    /** A poll must not reopen a server the user disconnected. */
    @Test
    fun aDisconnectedServerIsNotSignedInByAPoll() = runTest {
        val transport = FakeProxmoxTransport().apply { loginSession = ticketIssued(3.hours) }
        val controller = signedIn(transport, SavedStore(null))
        assertTrue(controller.disconnect())

        assertFalse(controller.renewIfExpired())

        assertEquals(1, transport.loginCalls)
        assertEquals(LivePhase.disconnected, controller.state.value.phase)
    }
}
