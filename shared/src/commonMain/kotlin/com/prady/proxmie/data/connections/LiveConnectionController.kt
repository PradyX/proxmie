package com.prady.proxmie.data.connections

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.demo.DemoMode
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.AuthenticationMethod
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionRecheckResult
import com.prady.proxmie.domain.connections.ConnectionRoute
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.connections.LivePhase
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.connections.SecondFactor
import com.prady.proxmie.domain.connections.SecondFactorChallenge
import com.prady.proxmie.domain.connections.SecondFactorPrompt
import com.prady.proxmie.domain.connections.SecondFactorRequired
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random
import kotlin.time.Instant

/**
 * The one active Proxmox connection. Mirrors Flutter's
 * `liveConnectionProvider`: exactly one server is live at a time, the
 * session ticket stays in memory only, and a failure is always surfaced
 * with its safe message rather than thrown at the UI.
 */
class LiveConnectionController(
    private val client: ProxmoxClient,
    private val store: ConnectionStore,
) {
    private val _state = MutableStateFlow(LiveConnectionState())
    val state: StateFlow<LiveConnectionState> = _state.asStateFlow()

    /** In-memory session for reads. Never persisted; never logged. */
    private var session: RequestAuthentication? = null
    private var sessionOwner: SessionOwner? = null
    private var certificate: CertificateDetails? = null

    /** One renewal at a time: two screens can poll through the same session. */
    private val sessionRenewal = Mutex()

    /** A pending two-factor challenge, held in memory only. */
    private var challenge: SecondFactorChallenge? = null
    private var challengeAddress: ServerAddress? = null
    private var challengeCredential: ConnectionCredential? = null
    private var challengeName: String? = null
    private var challengeKind: AddressKind? = null
    private var challengeBackup: ServerAddress? = null

    val activeSession: RequestAuthentication? get() = session
    val activeCertificate: CertificateDetails? get() = certificate

    /**
     * Restores the saved profile and, when auto-connect is enabled, runs the
     * same primary-then-verified-backup reconnect Flutter uses. The reviewed
     * leaf is always supplied so a self-signed server can restore.
     */
    suspend fun restore(): Boolean {
        forgetSession()
        val saved = try {
            store.load()
        } catch (failure: ConnectionFailure) {
            _state.update { it.copy(saved = null, phase = LivePhase.failed, failure = failure) }
            return false
        }
        if (saved == null) {
            _state.value = LiveConnectionState()
            return false
        }
        if (DemoMode.isDemo(saved)) {
            _state.value = LiveConnectionState(
                saved = saved,
                phase = if (saved.autoConnect) LivePhase.restoring else LivePhase.disconnected,
            )
            if (!saved.autoConnect) return false
            activateDemo(saved)
            return true
        }
        _state.value = LiveConnectionState(
            saved = saved,
            phase = if (saved.autoConnect) LivePhase.restoring else LivePhase.disconnected,
        )
        if (!saved.autoConnect) return false
        return reconnect()
    }

    /**
     * Opens the bundled, read-only store-review profile. Nothing in this path
     * reaches [client], secure credentials or the real connection store.
     */
    suspend fun connectDemo(): Boolean {
        forgetSession()
        val profile = DemoMode.profile
        _state.value = LiveConnectionState(saved = profile, phase = LivePhase.connecting)
        try {
            // Persist only when this is the sole profile. A reviewer's demo must
            // never replace a real saved server, and a failed keychain write must
            // not prevent the in-memory demo from opening.
            val existing = try {
                store.load()
            } catch (_: Exception) {
                null
            }
            if (existing == null || DemoMode.isDemo(existing)) {
                runCatching { store.save(profile, DemoMode.credential()) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The demo remains usable for this process even if it cannot be saved.
        }
        activateDemo(profile)
        return true
    }

    private fun activateDemo(saved: SavedConnection) {
        val now = nowInstant()
        session = DemoMode.session()
        certificate = DemoMode.certificate(now)
        sessionOwner = ownerFor(saved)
        _state.value = LiveConnectionState(
            saved = saved,
            phase = LivePhase.connected,
            verification = DemoMode.verification(now),
        )
    }

    /**
     * Verifies [primary] before any credential is written, optionally saves
     * it, and returns true only when the server answered for this identity.
     */
    suspend fun connectAndSave(
        name: String,
        primary: ServerAddress,
        kind: AddressKind,
        localBackup: ServerAddress?,
        credential: ConnectionCredential,
        approvedFingerprint: String?,
    ): Boolean {
        // Setup and edit both start a new identity. A ticket from the old
        // profile must never survive a failed or challenged replacement.
        forgetSession()
        val profile = profileFor(name, primary, kind, localBackup, credential, approvedFingerprint)
        _state.update { it.copy(phase = LivePhase.connecting, failure = null, saved = profile) }
        return try {
            val verified = try {
                client.connect(primary, credential, expectedFingerprint = approvedFingerprint)
            } catch (required: SecondFactorRequired) {
                holdChallenge(required.challenge, primary, credential)
                challengeName = name
                challengeKind = kind
                challengeBackup = localBackup
                return false
            }
            persistVerified(profile, credential, verified)
            true
        } catch (failure: ConnectionFailure) {
            forgetSession()
            certificate = failure.certificate
            _state.update { it.copy(phase = LivePhase.failed, failure = failure) }
            false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // An unexpected failure must never crash the screen or claim a save.
            forgetSession()
            _state.update {
                it.copy(phase = LivePhase.failed, failure = unexpectedFailure())
            }
            false
        }
    }

    /**
     * Setup's edit path when the saved secret is intentionally left blank.
     * The secret is loaded inside the controller and is never put in UI state;
     * a changed method or credential id is refused before any network call.
     */
    suspend fun connectAndSaveRetainingCredential(
        name: String,
        primary: ServerAddress,
        kind: AddressKind,
        localBackup: ServerAddress?,
        authenticationMethod: AuthenticationMethod,
        credentialId: String,
        approvedFingerprint: String?,
    ): Boolean {
        val saved = _state.value.saved
        if (saved == null) {
            _state.update {
                it.copy(
                    phase = LivePhase.failed,
                    failure = ConnectionFailure(
                        ConnectionProblem.authentication,
                        "The saved secret is unavailable. Enter it again to reconnect.",
                    ),
                )
            }
            return false
        }
        if (saved.authenticationMethod != authenticationMethod ||
            saved.credentialId != credentialId
        ) {
            _state.update {
                it.copy(
                    phase = LivePhase.failed,
                    failure = ConnectionFailure(
                        ConnectionProblem.authentication,
                        "That sign-in identity no longer matches the saved connection. Enter the secret to reconnect.",
                    ),
                )
            }
            return false
        }
        val credential = try {
            store.credentialFor(saved)
        } catch (failure: ConnectionFailure) {
            _state.update { it.copy(phase = LivePhase.failed, failure = failure) }
            return false
        } catch (_: Exception) {
            _state.update {
                it.copy(
                    phase = LivePhase.failed,
                    failure = ConnectionFailure(
                        ConnectionProblem.authentication,
                        "The saved secret could not be read. Enter it again to reconnect.",
                    ),
                )
            }
            return false
        }
        return connectAndSave(
            name = name,
            primary = primary,
            kind = kind,
            localBackup = localBackup,
            credential = credential,
            approvedFingerprint = approvedFingerprint,
        )
    }

    private suspend fun profileFor(
        name: String,
        primary: ServerAddress,
        kind: AddressKind,
        localBackup: ServerAddress?,
        credential: ConnectionCredential,
        approvedFingerprint: String?,
    ): SavedConnection = SavedConnection(
        // Setup is also the edit path for the one saved server. Reusing its
        // id is what lets SecureConnectionStore replace the record it holds;
        // a fresh id would be refused as a different connection.
        id = savedProfileId() ?: newId(),
        name = name,
        primary = primary,
        kind = kind,
        tokenId = if (credential.method == AuthenticationMethod.apiToken) credential.id else "",
        authenticationMethod = credential.method,
        username = if (credential.method == AuthenticationMethod.password) credential.id else "",
        primaryFingerprint = approvedFingerprint ?: "0".repeat(64),
        localBackup = localBackup,
        backupFingerprint = null,
    )

    /**
     * Saves a profile only after proving the primary identity and, when one is
     * configured, checking the backup leaf without sending a credential. An
     * unreachable or different backup is saved as unverified, not fatal.
     */
    private suspend fun persistVerified(
        profile: SavedConnection,
        credential: ConnectionCredential,
        verified: ProxmoxClient.VerifiedConnection,
    ) {
        val primaryFingerprint = verified.verification.certificate.fingerprint
        var backupFingerprint: String? = null
        var backupNote: String? = null
        if (profile.localBackup != null) {
            try {
                val certificate = client.inspect(
                    profile.localBackup,
                    expectedFingerprint = primaryFingerprint,
                )
                if (certificate.fingerprint != primaryFingerprint) {
                    throw ConnectionFailure(
                        ConnectionProblem.certificateChanged,
                        "Different certificate.",
                    )
                }
                backupFingerprint = certificate.fingerprint
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                backupNote = BACKUP_SAVED_UNVERIFIED_NOTE
            }
        }
        val saved = profile.copy(
            primaryFingerprint = primaryFingerprint,
            backupFingerprint = backupFingerprint,
        )
        // Validate before persisting: a rejected profile must never land.
        SavedConnection.fromMap(saved.toMap())
        store.save(saved, credential)
        session = verified.authentication
        certificate = verified.verification.certificate
        sessionOwner = ownerFor(saved)
        _state.value = LiveConnectionState(
            saved = saved,
            phase = LivePhase.connected,
            verification = verified.verification,
            backupNote = backupNote,
        )
    }

    private fun unexpectedFailure() = ConnectionFailure(
        ConnectionProblem.response,
        "I couldn't finish setting up this connection. Check the server and retry.",
    )

    /**
     * Flutter's saved-card reconnect: probe the reviewed primary, use the
     * verified backup only after an unreachable failure, and enable
     * auto-connect only after a route actually answers.
     */
    suspend fun reconnect(): Boolean {
        val saved = _state.value.saved ?: return false
        if (DemoMode.isDemo(saved)) {
            _state.value = LiveConnectionState(saved = saved, phase = LivePhase.connecting)
            val updated = saved.copy(autoConnect = true)
            runCatching { store.saveMetadata(updated) }
            activateDemo(updated)
            return true
        }
        val reusable = reusableSession(saved)
        _state.value = LiveConnectionState(saved = saved, phase = LivePhase.connecting)
        return try {
            if (!connect(saved, saved.primary, saved.primaryFingerprint, reusable)) {
                val primaryFailure = _state.value.failure
                val backup = saved.localBackup
                if (primaryFailure?.problem != ConnectionProblem.unreachable ||
                    backup == null ||
                    !saved.backupVerified
                ) {
                    return false
                }
                _state.value = LiveConnectionState(
                    saved = saved,
                    phase = LivePhase.connecting,
                    backupNote = BACKUP_FALLBACK_NOTE,
                )
                if (!connect(
                        saved,
                        backup,
                        saved.backupFingerprint ?: saved.primaryFingerprint,
                        reusable,
                    )
                ) {
                    if (_state.value.failure?.problem == ConnectionProblem.unreachable) {
                        _state.value = LiveConnectionState(
                            saved = saved,
                            phase = LivePhase.failed,
                            failure = ConnectionFailure(
                                ConnectionProblem.unreachable,
                                BOTH_UNREACHABLE,
                            ),
                        )
                    }
                    return false
                }
            }
            val verification = _state.value.verification ?: return false
            val updated = saved.copy(autoConnect = true)
            store.saveMetadata(updated)
            sessionOwner = ownerFor(updated)
            _state.value = LiveConnectionState(
                saved = updated,
                phase = LivePhase.connected,
                verification = verification,
                backupNote = if (saved.localBackup != null && !saved.backupVerified) {
                    BACKUP_UNVERIFIED_NOTE
                } else {
                    null
                },
            )
            true
        } catch (failure: ConnectionFailure) {
            if (failure.problem != ConnectionProblem.unreachable) forgetSession()
            _state.value = LiveConnectionState(
                saved = saved,
                phase = LivePhase.failed,
                failure = failure,
            )
            false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            forgetSession()
            _state.value = LiveConnectionState(
                saved = saved,
                phase = LivePhase.failed,
                failure = unexpectedFailure(),
            )
            false
        }
    }

    /**
     * Verifies the saved local backup's leaf without sending credentials, as
     * Flutter's `verifyBackup` does. A match is persisted; a mismatch is
     * blocking and the saved certificate is left untouched.
     */
    suspend fun verifyBackup(): Boolean {
        val saved = _state.value.saved ?: return false
        val backup = saved.localBackup ?: return false
        val previous = _state.value.verification
        _state.value = LiveConnectionState(saved = saved, phase = LivePhase.connecting)
        return try {
            val certificate = try {
                client.inspect(backup, expectedFingerprint = saved.primaryFingerprint)
            } catch (failure: ConnectionFailure) {
                if (failure.problem == ConnectionProblem.certificateChanged) {
                    throw ConnectionFailure(
                        ConnectionProblem.certificateChanged,
                        BACKUP_MISMATCH,
                        failure.certificate,
                        failure.httpStatus,
                    )
                }
                throw failure
            }
            if (certificate.fingerprint != saved.primaryFingerprint) {
                throw ConnectionFailure(
                    ConnectionProblem.certificateChanged,
                    BACKUP_MISMATCH,
                    certificate,
                )
            }
            val updated = saved.copy(backupFingerprint = certificate.fingerprint)
            store.saveMetadata(updated)
            _state.value = LiveConnectionState(
                saved = updated,
                phase = if (previous == null) LivePhase.disconnected else LivePhase.connected,
                verification = previous,
                backupNote = BACKUP_VERIFIED_NOTE,
            )
            true
        } catch (failure: ConnectionFailure) {
            _state.value = LiveConnectionState(
                saved = saved,
                phase = LivePhase.failed,
                failure = failure,
            )
            false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _state.value = LiveConnectionState(
                saved = saved,
                phase = LivePhase.failed,
                failure = unexpectedFailure(),
            )
            false
        }
    }

    /**
     * Brings a lapsed ticket back before a poll reads with it. Proxmox tickets
     * last two hours, so a laptop that slept — or an app that sat idle — finds
     * every read refused at the transport. A full ticket renews itself, and an
     * older one signs in again with the saved credential, so an unattended poll
     * recovers instead of asking for a reconnect it could do itself.
     *
     * Returns true when a usable session is ready. A ticket that is still good,
     * a disconnect and a demo all return without touching the network.
     */
    suspend fun renewIfExpired(now: Instant = nowInstant()): Boolean {
        val state = _state.value
        val saved = state.saved ?: return false
        // Only a live session is this method's to renew. A disconnect, a failed
        // check or a pending second factor stays the user's decision.
        if (!state.connected) return false
        if (DemoMode.isDemo(saved)) return true
        val token = session ?: return false
        if (token.usableAt(now)) return true
        return sessionRenewal.withLock {
            // A screen that polled first may have renewed while this one waited.
            if (session?.usableAt(nowInstant()) == true) return@withLock true
            reconnect()
        }
    }

    /**
     * Re-probes the saved server from the shell. The primary is tried first;
     * only an unreachable primary falls through to the verified local backup,
     * matching Flutter's reconnect path. This reuses [connect] for both probes,
     * so the shell has no second certificate/credential/failure implementation.
     */
    suspend fun recheckSaved(): ConnectionRecheckResult? {
        val saved = _state.value.saved ?: return null
        if (DemoMode.isDemo(saved)) {
            return ConnectionRecheckResult(route = ConnectionRoute.primary, success = true)
        }
        return reconnectSaved(saved)
    }

    private suspend fun reconnectSaved(saved: SavedConnection): ConnectionRecheckResult {
        val reusable = reusableSession(saved)
        val primarySucceeded = connect(saved, saved.primary, saved.primaryFingerprint, reusable)
        if (primarySucceeded) {
            return ConnectionRecheckResult(route = ConnectionRoute.primary, success = true)
        }
        val primaryFailure = _state.value.failure
        val backup = saved.localBackup
        if (primaryFailure?.problem != ConnectionProblem.unreachable ||
            backup == null ||
            !saved.backupVerified
        ) {
            return connectionRecheckFailure(
                route = ConnectionRoute.primary,
                backupAttempted = false,
            )
        }
        val backupSucceeded = connect(
            saved,
            backup,
            saved.backupFingerprint ?: saved.primaryFingerprint,
            reusable,
        )
        if (backupSucceeded) {
            return ConnectionRecheckResult(
                route = ConnectionRoute.localBackup,
                success = true,
                backupAttempted = true,
            )
        }
        return connectionRecheckFailure(
            route = ConnectionRoute.localBackup,
            backupAttempted = true,
            bothUnreachable = primaryFailure.problem == ConnectionProblem.unreachable &&
                _state.value.failure?.problem == ConnectionProblem.unreachable,
        )
    }

    private fun connectionRecheckFailure(
        route: ConnectionRoute,
        backupAttempted: Boolean,
        bothUnreachable: Boolean = false,
    ): ConnectionRecheckResult {
        val failure = when {
            _state.value.phase == LivePhase.secondFactor ->
                "Two-factor verification is required."
            bothUnreachable ->
                "Neither your primary address nor your verified local backup is reachable. " +
                    "Check your network and server, then retry."
            else -> _state.value.failure?.message ?: "The connection check did not finish."
        }
        return ConnectionRecheckResult(
            route = route,
            success = false,
            failure = failure,
            backupAttempted = backupAttempted,
        )
    }

    private suspend fun connect(
        saved: SavedConnection,
        address: ServerAddress,
        expectedFingerprint: String?,
        reusable: RequestAuthentication? = null,
    ): Boolean {
        _state.update { it.copy(phase = LivePhase.connecting, failure = null) }
        return try {
            val credential = store.credentialFor(saved)
            val verified = try {
                client.connect(
                    address,
                    credential,
                    session = reusable,
                    expectedFingerprint = expectedFingerprint,
                )
            } catch (required: SecondFactorRequired) {
                holdChallenge(required.challenge, address, credential)
                challengeName = null
                return false
            }
            session = verified.authentication
            certificate = verified.verification.certificate
            finishConnect(saved, verified.verification)
            true
        } catch (failure: ConnectionFailure) {
            if (failure.problem != ConnectionProblem.unreachable) forgetSession()
            certificate = failure.certificate
            _state.update { it.copy(phase = LivePhase.failed, failure = failure) }
            false
        } catch (e: CancellationException) {
            throw e
        } catch (error: Exception) {
            forgetSession()
            _state.update { it.copy(phase = LivePhase.failed, failure = unexpectedFailure()) }
            false
        }
    }

    private fun holdChallenge(
        required: SecondFactorChallenge,
        address: ServerAddress,
        credential: ConnectionCredential,
    ) {
        challenge = required
        challengeAddress = address
        challengeCredential = credential
        _state.update {
            it.copy(
                phase = LivePhase.secondFactor,
                secondFactor = SecondFactorPrompt(
                    username = required.username,
                    url = address.url,
                    factors = required.factors,
                    expiresAt = required.expiresAt,
                    hardwareKeyAvailable = required.hardwareKeyAvailable,
                ),
                factorError = null,
            )
        }
    }

    /**
     * Completes a held challenge. The one-time code is never stored; only
     * the resulting ticket reaches memory.
     */
    suspend fun submitSecondFactor(factor: SecondFactor, code: String): Boolean {
        val pending = challenge ?: return false
        val address = challengeAddress ?: return false
        val credential = challengeCredential ?: return false
        _state.update { it.copy(factorSubmitting = true, factorError = null) }
        val verified = try {
            client.completeSecondFactor(address, pending, factor, code)
        } catch (failure: ConnectionFailure) {
            _state.update {
                it.copy(
                    phase = LivePhase.secondFactor,
                    factorSubmitting = false,
                    factorError = failure.message,
                )
            }
            return false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _state.update {
                it.copy(
                    phase = LivePhase.secondFactor,
                    factorSubmitting = false,
                    factorError = unexpectedFailure().message,
                )
            }
            return false
        }
        session = verified.authentication
        certificate = verified.verification.certificate
        challenge = null
        challengeAddress = null
        challengeCredential = null
        val name = challengeName
        val kind = challengeKind ?: AddressKind.other
        val backup = challengeBackup
        challengeName = null
        challengeKind = null
        challengeBackup = null
        _state.update {
            it.copy(phase = LivePhase.connecting, secondFactor = null, factorSubmitting = false)
        }
        return try {
            if (name != null) {
                // A first-run sign-in has no saved profile yet. Persist the exact
                // identity just completed; do not log in again and risk a second
                // challenge or consuming a recovery code twice.
                val profile = profileFor(
                    name = name,
                    primary = address,
                    kind = kind,
                    localBackup = backup,
                    credential = credential,
                    approvedFingerprint = verified.verification.certificate.fingerprint,
                )
                persistVerified(profile, credential, verified)
            } else {
                val saved = _state.value.saved ?: store.load()
                if (saved != null) finishConnect(saved, verified.verification)
            }
            true
        } catch (failure: ConnectionFailure) {
            forgetSession()
            _state.value = LiveConnectionState(
                saved = _state.value.saved,
                phase = LivePhase.failed,
                failure = failure,
            )
            false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            forgetSession()
            _state.value = LiveConnectionState(
                saved = _state.value.saved,
                phase = LivePhase.failed,
                failure = unexpectedFailure(),
            )
            false
        }
    }

    private fun finishConnect(saved: SavedConnection, verification: ConnectionVerification) {
        sessionOwner = ownerFor(saved)
        _state.value = LiveConnectionState(
            saved = saved,
            phase = LivePhase.connected,
            verification = verification,
        )
    }

    /** Clears the session and disables auto-connect, keeping the saved profile. */
    suspend fun disconnect(): Boolean {
        val saved = _state.value.saved ?: return false
        if (DemoMode.isDemo(saved)) {
            forgetSession()
            val updated = saved.copy(autoConnect = false)
            runCatching { store.saveMetadata(updated) }
            _state.value = LiveConnectionState(saved = updated, phase = LivePhase.disconnected)
            return true
        }
        forgetSession()
        _state.update {
            it.copy(
                phase = LivePhase.disconnected,
                verification = null,
                secondFactor = null,
                failure = null,
            )
        }
        return try {
            val updated = saved.copy(autoConnect = false)
            store.saveMetadata(updated)
            _state.update { state ->
                if (state.saved?.id == saved.id) state.copy(saved = updated) else state
            }
            true
        } catch (failure: ConnectionFailure) {
            _state.update { it.copy(phase = LivePhase.failed, failure = failure) }
            false
        }
    }

    /** Deletes the saved profile and credentials after clearing the session. */
    suspend fun remove(): Boolean {
        val saved = _state.value.saved ?: return false
        if (DemoMode.isDemo(saved)) {
            forgetSession()
            runCatching { store.remove(saved.id) }
            _state.value = LiveConnectionState()
            return true
        }
        forgetSession()
        _state.update {
            it.copy(
                phase = LivePhase.disconnected,
                verification = null,
                secondFactor = null,
                failure = null,
            )
        }
        return try {
            store.remove(saved.id)
            _state.value = LiveConnectionState()
            true
        } catch (failure: ConnectionFailure) {
            _state.update { it.copy(saved = saved, phase = LivePhase.failed, failure = failure) }
            false
        }
    }

    private fun ownerFor(saved: SavedConnection): SessionOwner = SessionOwner(
        id = saved.id,
        method = saved.authenticationMethod,
        credentialId = saved.credentialId,
        primaryUrl = saved.primary.url,
        primaryFingerprint = saved.primaryFingerprint,
        backupUrl = saved.localBackup?.url,
        backupFingerprint = saved.backupFingerprint,
    )

    private fun reusableSession(saved: SavedConnection): RequestAuthentication? =
        session.takeIf { sessionOwner == ownerFor(saved) }

    private fun forgetSession() {
        session = null
        sessionOwner = null
        certificate = null
        challenge = null
        challengeAddress = null
        challengeCredential = null
        challengeName = null
        challengeKind = null
        challengeBackup = null
    }

    /** True when the failure is a fresh, currently valid certificate to review. */
    fun reviewableCertificate(now: Instant = nowInstant()): CertificateDetails? {
        val failure = _state.value.failure ?: return null
        if (failure.problem != ConnectionProblem.certificate &&
            failure.problem != ConnectionProblem.certificateChanged
        ) {
            return null
        }
        val details = failure.certificate ?: return null
        return if (details.isCurrentAt(now)) details else null
    }

    private suspend fun savedProfileId(): String? =
        _state.value.saved?.id ?: try {
            store.load()?.id
        } catch (_: Exception) {
            // An unreadable catalog leaves the save path to report the failure.
            null
        }

    private fun newId(): String = buildString {
        append("server-")
        repeat(4) {
            append(Random.nextInt().toUInt().toString(16).padStart(8, '0'))
        }
    }
}

private data class SessionOwner(
    val id: String,
    val method: AuthenticationMethod,
    val credentialId: String,
    val primaryUrl: String,
    val primaryFingerprint: String,
    val backupUrl: String?,
    val backupFingerprint: String?,
)

private const val BACKUP_FALLBACK_NOTE =
    "The primary address isn’t responding. Trying your verified local backup…"
private const val BACKUP_UNVERIFIED_NOTE =
    "Local backup is unverified. Automatic fallback is off."
private const val BACKUP_VERIFIED_NOTE = "Local backup certificate verified."
private const val BACKUP_SAVED_UNVERIFIED_NOTE =
    "Local backup is saved but unverified. Automatic fallback is off until its certificate " +
        "matches the primary."
private const val BACKUP_MISMATCH =
    "The backup certificate does not match the primary. No credentials were sent."
private const val BOTH_UNREACHABLE =
    "Neither your primary address nor your verified local backup is reachable. " +
        "Check your network and server, then retry."
