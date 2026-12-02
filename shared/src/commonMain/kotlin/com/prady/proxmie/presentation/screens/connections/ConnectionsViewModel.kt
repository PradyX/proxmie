package com.prady.proxmie.presentation.screens.connections

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.demo.DemoMode
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.AuthenticationMethod
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.connections.PasswordCredential
import com.prady.proxmie.domain.connections.SecondFactor
import com.prady.proxmie.domain.connections.SecondFactorPrompt
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The four steps of adding a server, in the order the user walks them. */
const val FINAL_SETUP_STEP = 3

data class ConnectionsUiState(
    val step: Int = 0,
    val name: String = "Home lab",
    val address: String = "",
    val backup: String = "",
    val addBackup: Boolean = false,
    val kind: AddressKind = AddressKind.other,
    val kindChosen: Boolean = false,
    val method: AuthenticationMethod = AuthenticationMethod.apiToken,
    val tokenId: String = "",
    val username: String = "",
    val secret: String = "",
    val realm: String = "pam",
    val customRealm: String = "",
    val busy: Boolean = false,
    val failure: ConnectionFailure? = null,
    val formError: String? = null,
    val certificate: CertificateDetails? = null,
    val secondFactor: SecondFactorPrompt? = null,
    val factorSubmitting: Boolean = false,
    val factorError: String? = null,
    val connected: Boolean = false,
    val savedName: String? = null,
    /** A profile is already on this device, so setup updates it. */
    val editing: Boolean = false,
    /** The saved credential identity, used only to offer secret retention. */
    val savedCredentialId: String? = null,
    val savedAuthenticationMethod: AuthenticationMethod? = null,
    /** Address as validated on step 0, for the review panel. */
    val normalizedAddress: String? = null,
    /** A failed saved restore presented a certificate that can be reviewed. */
    val canReviewCertificate: Boolean = false,
) {
    val effectiveRealm: String get() = if (realm == "custom") customRealm.trim() else realm

    val effectiveCredentialId: String
        get() = if (method == AuthenticationMethod.password) {
            "${username.trim()}@$effectiveRealm"
        } else {
            tokenId.trim()
        }

    /** A password may contain spaces; a token secret may not be only spaces. */
    val secretIsBlank: Boolean
        get() = if (method == AuthenticationMethod.password) secret.isEmpty() else secret.isBlank()

    /** Blank secret retention is valid only for the exact saved identity. */
    val canRetainCredential: Boolean
        get() = editing && savedCredentialId != null &&
            savedAuthenticationMethod == method &&
            savedCredentialId == effectiveCredentialId

    /** A duplicate backup address can never mean "another way home". */
    val backupProblem: String?
        get() = if (!addBackup) {
            null
        } else {
            try {
                val primary = ServerAddress.parse(address)
                val secondary = ServerAddress.parse(backup)
                if (secondary.url == primary.url) {
                    "The backup needs a different address for the same server."
                } else {
                    null
                }
            } catch (e: IllegalArgumentException) {
                e.message
            }
        }
}

sealed interface ConnectionsEvent {
    data object Connected : ConnectionsEvent
    data object Cancelled : ConnectionsEvent
}

/**
 * Server setup, 1:1 with Flutter's `ServerSetupPage`: address, optional
 * second route, credentials, then a verified connect. Nothing is saved until
 * the server has answered for the entered identity.
 */
class ConnectionsViewModel(
    private val live: LiveConnectionController,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ConnectionsUiState())
    val uiState: StateFlow<ConnectionsUiState> = _uiState.asStateFlow()

    private val _events = Channel<ConnectionsEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var parsed: ServerAddress? = null
    private var approvedFingerprint: String? = null
    private var approvedOrigin: String? = null

    init {
        // A failed launch lands here with the saved profile still in memory.
        // Seed the form so the failure is visible and editing does not start blank.
        live.state.value.saved?.let { saved ->
            parsed = saved.primary
            val at = saved.username.lastIndexOf('@')
            val savedRealm = if (at >= 0) saved.username.substring(at + 1) else "pam"
            val knownRealm = savedRealm == "pam" || savedRealm == "pve"
            _uiState.update {
                it.copy(
                    name = saved.name,
                    address = saved.primary.url,
                    backup = saved.localBackup?.url ?: "",
                    addBackup = saved.localBackup != null,
                    kind = saved.kind,
                    kindChosen = true,
                    method = saved.authenticationMethod,
                    tokenId = saved.tokenId,
                    username = if (at >= 0) saved.username.substring(0, at) else saved.username,
                    realm = if (knownRealm) savedRealm else "custom",
                    customRealm = if (knownRealm) "" else savedRealm,
                    editing = true,
                    savedCredentialId = saved.credentialId,
                    savedAuthenticationMethod = saved.authenticationMethod,
                    normalizedAddress = saved.primary.url,
                    failure = live.state.value.failure,
                    canReviewCertificate = live.reviewableCertificate() != null,
                )
            }
        }
        viewModelScope.launch {
            live.state.collect { state ->
                _uiState.update {
                    it.copy(
                        busy = state.busy,
                        failure = state.failure,
                        secondFactor = state.secondFactor,
                        factorSubmitting = state.factorSubmitting,
                        factorError = state.factorError,
                        editing = state.saved != null,
                        savedCredentialId = state.saved?.credentialId,
                        savedAuthenticationMethod = state.saved?.authenticationMethod,
                        canReviewCertificate = live.reviewableCertificate() != null,
                    )
                }
            }
        }
    }

    fun onNameChange(value: String) = _uiState.update { it.copy(name = value, formError = null) }

    fun onAddressChange(value: String) = _uiState.update {
        it.copy(address = value, formError = null, failure = null)
    }

    fun onBackupChange(value: String) = _uiState.update { it.copy(backup = value, formError = null) }

    fun onAddBackupChange(value: Boolean) = _uiState.update {
        it.copy(addBackup = value, formError = null)
    }

    fun onKindChange(value: AddressKind) = _uiState.update {
        it.copy(kind = value, kindChosen = true)
    }

    fun onMethodChange(value: AuthenticationMethod) = _uiState.update {
        it.copy(method = value, formError = null)
    }

    fun onTokenIdChange(value: String) = _uiState.update { it.copy(tokenId = value, formError = null) }

    fun onSecretChange(value: String) = _uiState.update { it.copy(secret = value, formError = null) }

    fun onRealmChange(value: String) = _uiState.update { it.copy(realm = value, formError = null) }

    fun onCustomRealmChange(value: String) = _uiState.update {
        it.copy(customRealm = value, formError = null)
    }

    /** Splits `user@realm` into the two fields the form edits separately. */
    fun onUsernameChange(value: String) {
        val full = value.trim()
        if (!PasswordCredential.validUsername(full)) {
            _uiState.update { it.copy(username = value, formError = null) }
            return
        }
        val at = full.lastIndexOf('@')
        val realm = full.substring(at + 1)
        val known = realm == "pam" || realm == "pve"
        _uiState.update {
            it.copy(
                username = full.substring(0, at),
                realm = if (known) realm else "custom",
                customRealm = if (known) "" else realm,
                formError = null,
            )
        }
    }

    fun next() {
        val state = _uiState.value
        if (state.busy) return
        when (state.step) {
            0 -> {
                if (DemoMode.matches(state.address)) {
                    openDemo()
                    return
                }
                val address = try {
                    ServerAddress.parse(state.address)
                } catch (e: IllegalArgumentException) {
                    _uiState.update { it.copy(formError = e.message) }
                    return
                }
                if (address.scheme != "https") {
                    _uiState.update { it.copy(formError = "Use HTTPS for real credentials.") }
                    return
                }
                if (approvedOrigin != address.url) approvedFingerprint = null
                parsed = address
                _uiState.update {
                    it.copy(
                        step = 1,
                        formError = null,
                        kind = if (it.kindChosen) it.kind else address.hint,
                        normalizedAddress = address.url,
                    )
                }
            }

            1 -> {
                val problem = state.backupProblem
                if (problem != null) {
                    _uiState.update { it.copy(formError = problem) }
                    return
                }
                _uiState.update { it.copy(step = 2, formError = null) }
            }

            else -> {
                if (state.secretIsBlank && !state.canRetainCredential) {
                    _uiState.update {
                        it.copy(
                            formError = if (it.method == AuthenticationMethod.password) {
                                "Enter your password to continue."
                            } else {
                                "Enter the token secret to continue."
                            },
                        )
                    }
                    return
                }
                _uiState.update { it.copy(step = it.step + 1, formError = null) }
            }
        }
    }

    /** The reserved reviewer address opens the bundled cluster directly. */
    private fun openDemo() {
        _uiState.update {
            it.copy(
                name = DemoMode.NAME,
                address = DemoMode.ADDRESS,
                normalizedAddress = DemoMode.URL,
                method = AuthenticationMethod.apiToken,
                tokenId = DemoMode.TOKEN_ID,
                busy = true,
                formError = null,
                failure = null,
            )
        }
        viewModelScope.launch {
            if (live.connectDemo()) {
                _uiState.update {
                    it.copy(secret = "", connected = true, busy = false, formError = null)
                }
                _events.send(ConnectionsEvent.Connected)
            } else {
                _uiState.update {
                    it.copy(
                        busy = false,
                        failure = live.state.value.failure,
                        formError = "The demo could not be opened. Try again.",
                    )
                }
            }
        }
    }

    fun back() {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(step = (it.step - 1).coerceAtLeast(0), formError = null) }
    }

    fun cancel() {
        viewModelScope.launch { _events.send(ConnectionsEvent.Cancelled) }
    }

    /** Retries the saved profile after a failed launch. */
    fun retrySaved() {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            if (live.reconnect()) {
                _uiState.update { it.copy(connected = true, formError = null) }
                _events.send(ConnectionsEvent.Connected)
            } else {
                _uiState.update {
                    it.copy(
                        failure = live.state.value.failure,
                        canReviewCertificate = live.reviewableCertificate() != null,
                    )
                }
            }
        }
    }

    /** Opens the changed certificate carried by a failed saved restore. */
    fun reviewCertificate() {
        val certificate = live.reviewableCertificate() ?: return
        _uiState.update { it.copy(certificate = certificate) }
    }

    /** The review panel's "Edit addresses" returns to the first step. */
    fun editAddresses() {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(step = 0, formError = null) }
    }

    /** The review panel's sign-in row returns to the credentials step. */
    fun editCredentials() {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(step = 2, formError = null) }
    }

    fun connect() {
        val state = _uiState.value
        if (state.busy) return
        val address = parsed ?: return
        if (state.secretIsBlank && !state.canRetainCredential) {
            _uiState.update {
                it.copy(
                    formError = if (it.method == AuthenticationMethod.password) {
                        "Enter your password to continue."
                    } else {
                        "Enter the token secret to continue."
                    },
                )
            }
            return
        }
        val retainSecret = state.secretIsBlank
        val credential: ConnectionCredential? = if (retainSecret) {
            null
        } else {
            try {
                if (state.method == AuthenticationMethod.password) {
                    PasswordCredential(state.effectiveCredentialId, state.secret)
                } else {
                    ApiToken(state.effectiveCredentialId, state.secret)
                }
            } catch (failure: ConnectionFailure) {
                _uiState.update { it.copy(formError = failure.message) }
                return
            }
        }
        val backup = if (state.addBackup) ServerAddress.parse(state.backup) else null
        viewModelScope.launch {
            val ok = if (credential == null) {
                live.connectAndSaveRetainingCredential(
                    name = state.name.trim().ifEmpty { "Home lab" },
                    primary = address,
                    kind = state.kind,
                    localBackup = backup,
                    authenticationMethod = state.method,
                    credentialId = state.effectiveCredentialId,
                    approvedFingerprint = approvedFingerprint,
                )
            } else {
                live.connectAndSave(
                    name = state.name.trim().ifEmpty { "Home lab" },
                    primary = address,
                    kind = state.kind,
                    localBackup = backup,
                    credential = credential,
                    approvedFingerprint = approvedFingerprint,
                )
            }
            if (ok) {
                _uiState.update { it.copy(secret = "", connected = true) }
                _events.send(ConnectionsEvent.Connected)
            } else {
                // Only a fresh, currently valid certificate is worth reviewing.
                _uiState.update { it.copy(certificate = live.reviewableCertificate()) }
            }
        }
    }

    /**
     * Trusts exactly the certificate just shown, then retries once. The
     * approval is bound to this origin so another host cannot inherit it.
     */
    fun approveCertificate() {
        val certificate = _uiState.value.certificate ?: return
        val address = parsed ?: return
        // The user already asked to save this identity from the review step.
        // Resume that same save with the approved leaf; a blank secret still
        // goes through retention instead of dropping back to the form.
        val resumingSave = _uiState.value.step == FINAL_SETUP_STEP
        approvedOrigin = address.url
        approvedFingerprint = certificate.fingerprint
        _uiState.update { it.copy(certificate = null) }
        if (resumingSave) {
            connect()
            return
        }
        // A restore failure has no secret in the form. A changed leaf must not
        // resend one automatically, so approval returns to the credentials step.
        if (_uiState.value.editing && _uiState.value.secret.isBlank()) {
            _uiState.update {
                it.copy(
                    step = 2,
                    formError = "Certificate approved. Enter your secret again to reconnect.",
                )
            }
            return
        }
        connect()
    }

    fun dismissCertificate() = _uiState.update { it.copy(certificate = null) }

    fun submitSecondFactor(factor: SecondFactor, code: String) {
        if (_uiState.value.factorSubmitting) return
        viewModelScope.launch {
            if (live.submitSecondFactor(factor, code)) {
                _uiState.update { it.copy(secret = "", connected = true) }
                _events.send(ConnectionsEvent.Connected)
            }
        }
    }

    /** The reason a connect attempt stopped, if the user can act on it. */
    val unreachableHint: String?
        get() = _uiState.value.failure
            ?.takeIf { it.problem == ConnectionProblem.unreachable }
            ?.message
}