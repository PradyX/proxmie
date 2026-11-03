package com.prady.proxmie.presentation.screens.connections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.label
import com.prady.proxmie.domain.connections.AuthenticationMethod
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.SecondFactor
import com.prady.proxmie.domain.connections.SecondFactorPrompt
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.adaptive.LocalWindowWidthClass
import com.prady.proxmie.presentation.adaptive.WindowWidthClass
import com.prady.proxmie.presentation.components.PrimaryButton
import com.prady.proxmie.presentation.theme.ProxmieTheme
import kotlinx.coroutines.flow.collectLatest
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Instant

@Composable
fun ServerSetupScreen(
    onConnected: () -> Unit,
    onCancel: () -> Unit,
    viewModel: ConnectionsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {
        viewModel.events.collectLatest {
            when (it) {
                ConnectionsEvent.Connected -> onConnected()
                ConnectionsEvent.Cancelled -> onCancel()
            }
        }
    }

    ServerSetupContent(
        state = state,
        onNameChange = viewModel::onNameChange,
        onAddressChange = viewModel::onAddressChange,
        onBackupChange = viewModel::onBackupChange,
        onAddBackupChange = viewModel::onAddBackupChange,
        onKindChange = viewModel::onKindChange,
        onMethodChange = viewModel::onMethodChange,
        onTokenIdChange = viewModel::onTokenIdChange,
        onUsernameChange = viewModel::onUsernameChange,
        onSecretChange = viewModel::onSecretChange,
        onRealmChange = viewModel::onRealmChange,
        onCustomRealmChange = viewModel::onCustomRealmChange,
        onNext = viewModel::next,
        onBack = viewModel::back,
        onCancel = viewModel::cancel,
        onConnect = viewModel::connect,
        onApproveCertificate = viewModel::approveCertificate,
        onDismissCertificate = viewModel::dismissCertificate,
        onSecondFactor = viewModel::submitSecondFactor,
    )
}

@Composable
fun ServerSetupContent(
    state: ConnectionsUiState,
    onNameChange: (String) -> Unit,
    onAddressChange: (String) -> Unit,
    onBackupChange: (String) -> Unit,
    onAddBackupChange: (Boolean) -> Unit,
    onKindChange: (AddressKind) -> Unit,
    onMethodChange: (AuthenticationMethod) -> Unit,
    onTokenIdChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onSecretChange: (String) -> Unit,
    onRealmChange: (String) -> Unit,
    onCustomRealmChange: (String) -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    onConnect: () -> Unit,
    onApproveCertificate: () -> Unit,
    onDismissCertificate: () -> Unit,
    onSecondFactor: (SecondFactor, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val wide = LocalWindowWidthClass.current != WindowWidthClass.Compact
    Box(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (wide) 48.dp else 24.dp, vertical = 24.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
            Text(
                "YOUR HOME LAB, A LITTLE CLOSER",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(14.dp))
            Text(
                when (state.step) {
                    0 -> "Let’s add your server."
                    1 -> "A second way home?"
                    2 -> "Your own key home."
                    else -> "Looking good. Take a look."
                },
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                when (state.step) {
                    0 -> "I’ll help you stay close to your home lab. Where can I find your Proxmox server?"
                    1 -> "Let’s choose how you reach this server. You can change my address hint."
                    2 -> "Choose how to sign in. An API token is recommended for dedicated, scoped access."
                    else -> "I’ll verify your server, read its version and check your permissions."
                },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(28.dp))

            when (state.step) {
                0 -> AddressStep(state, onNameChange, onAddressChange)
                1 -> BackupStep(state, onBackupChange, onAddBackupChange, onKindChange)
                2 -> CredentialStep(
                    state, onMethodChange, onTokenIdChange, onUsernameChange,
                    onSecretChange, onRealmChange, onCustomRealmChange,
                )
                else -> ReviewStep(state)
            }

            Spacer(Modifier.height(28.dp))
            PrimaryButton(
                text = when {
                    state.busy && state.secondFactor != null -> "Waiting for verification…"
                    state.busy -> "Checking your server…"
                    state.step == FINAL_SETUP_STEP -> "Connect and save"
                    else -> "Continue"
                },
                onClick = if (state.step == FINAL_SETUP_STEP) onConnect else onNext,
                loading = state.busy,
            )
            Spacer(Modifier.height(10.dp))
            TextButton(onClick = if (state.step > 0) onBack else onCancel) {
                Text(if (state.step > 0) "Back" else "Cancel")
            }

            val problem = state.formError ?: state.failure?.message
            if (problem != null) {
                Spacer(Modifier.height(18.dp))
                Notice("Let’s check this connection", problem)
            }

            state.certificate?.let { certificate ->
                Spacer(Modifier.height(18.dp))
                CertificateReview(
                    address = state.address,
                    certificate = certificate,
                    onApprove = onApproveCertificate,
                    onDismiss = onDismissCertificate,
                )
            }

            state.secondFactor?.let { prompt ->
                Spacer(Modifier.height(18.dp))
                SecondFactorPromptCard(
                    prompt = prompt,
                    submitting = state.factorSubmitting,
                    error = state.factorError,
                    onSubmit = onSecondFactor,
                )
            }
        }
    }
}

@Composable
private fun AddressStep(
    state: ConnectionsUiState,
    onNameChange: (String) -> Unit,
    onAddressChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = state.name,
        onValueChange = onNameChange,
        label = { Text("Name") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
        value = state.address,
        onValueChange = onAddressChange,
        label = { Text("Server address") },
        placeholder = { Text("https://pve.example:8006") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun BackupStep(
    state: ConnectionsUiState,
    onBackupChange: (String) -> Unit,
    onAddBackupChange: (Boolean) -> Unit,
    onKindChange: (AddressKind) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = state.addBackup, onCheckedChange = onAddBackupChange)
        Spacer(Modifier.widthIn(min = 12.dp))
        Text("Reach this server another way when I’m away")
    }
    if (state.addBackup) {
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = state.backup,
            onValueChange = onBackupChange,
            label = { Text("Backup address") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Spacer(Modifier.height(16.dp))
    Text("Address hint", style = MaterialTheme.typography.labelLarge)
    AddressKind.entries.forEach { kind ->
        Row(
            Modifier
                .fillMaxWidth()
                .selectable(selected = state.kind == kind, onClick = { onKindChange(kind) })
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = state.kind == kind, onClick = { onKindChange(kind) })
            Text(kind.label)
        }
    }
}

@Composable
private fun CredentialStep(
    state: ConnectionsUiState,
    onMethodChange: (AuthenticationMethod) -> Unit,
    onTokenIdChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onSecretChange: (String) -> Unit,
    onRealmChange: (String) -> Unit,
    onCustomRealmChange: (String) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(
            selected = state.method == AuthenticationMethod.apiToken,
            onClick = { onMethodChange(AuthenticationMethod.apiToken) },
        )
        Text("API token")
        Spacer(Modifier.widthIn(min = 16.dp))
        RadioButton(
            selected = state.method == AuthenticationMethod.password,
            onClick = { onMethodChange(AuthenticationMethod.password) },
        )
        Text("Password")
    }
    Spacer(Modifier.height(12.dp))
    if (state.method == AuthenticationMethod.apiToken) {
        OutlinedTextField(
            value = state.tokenId,
            onValueChange = onTokenIdChange,
            label = { Text("Token ID") },
            placeholder = { Text("user@realm!token") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        OutlinedTextField(
            value = state.username,
            onValueChange = onUsernameChange,
            label = { Text("Username") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("pam", "pve", "custom").forEach { option ->
                Row(
                    Modifier.selectable(
                        selected = state.realm == option,
                        onClick = { onRealmChange(option) },
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = state.realm == option,
                        onClick = { onRealmChange(option) },
                    )
                    Text(option)
                }
            }
        }
        if (state.realm == "custom") {
            OutlinedTextField(
                value = state.customRealm,
                onValueChange = onCustomRealmChange,
                label = { Text("Realm") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
        value = state.secret,
        onValueChange = onSecretChange,
        label = { Text(if (state.method == AuthenticationMethod.apiToken) "Token secret" else "Password") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ReviewStep(state: ConnectionsUiState) {
    SummaryRow("Name", state.name.trim().ifEmpty { "Home lab" })
    SummaryRow("Server", state.address)
    if (state.addBackup) SummaryRow("Backup", state.backup)
    SummaryRow("Hint", state.kind.label)
    SummaryRow(
        "Sign-in",
        if (state.method == AuthenticationMethod.apiToken) {
            "API token · ${state.tokenId.trim()}"
        } else {
            "Password · ${state.username.trim()}@${state.effectiveRealm}"
        },
    )
}

@Composable
private fun SummaryRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 88.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Notice(title: String, message: String) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun CertificateReview(
    address: String,
    certificate: CertificateDetails,
    onApprove: () -> Unit,
    onDismiss: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Check your server certificate", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            Text(address, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp))
            Text(
                "Compare this SHA-256 fingerprint with the certificate on your Proxmox server. " +
                    "Trust applies only to this address and certificate.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            Text(certificate.fingerprint, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp))
            Text("Issuer: ${certificate.issuer}", style = MaterialTheme.typography.bodySmall)
            Text(
                "Valid until ${formatInstant(certificate.validUntil)}",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "No credentials were sent to this unverified certificate.",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss) { Text("Cancel") }
                PrimaryButton(
                    text = "Trust this certificate",
                    onClick = onApprove,
                    modifier = Modifier.widthIn(max = 260.dp),
                )
            }
        }
    }
}

@Composable
private fun SecondFactorPromptCard(
    prompt: SecondFactorPrompt,
    submitting: Boolean,
    error: String?,
    onSubmit: (SecondFactor, String) -> Unit,
) {
    var selected by remember(prompt.factors) {
        mutableStateOf(prompt.factors.firstOrNull() ?: SecondFactor.totp)
    }
    var code by remember { mutableStateOf("") }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Verify this sign-in", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(6.dp))
            Text(
                "${prompt.username} at ${prompt.url} asked for a second factor.",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(12.dp))
            prompt.factors.forEach { factor ->
                Row(
                    Modifier.selectable(
                        selected = selected == factor,
                        onClick = { selected = factor },
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selected == factor, onClick = { selected = factor })
                    Text(
                        when (factor) {
                            SecondFactor.totp -> "Authenticator code"
                            SecondFactor.recovery -> "Recovery key"
                            SecondFactor.yubico -> "Hardware key code"
                        },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                label = { Text("Code") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Text(error, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(12.dp))
            PrimaryButton(
                text = "Verify",
                onClick = { onSubmit(selected, code) },
                loading = submitting,
            )
        }
    }
}

/** Local, timezone-correct rendering without a platform date formatter. */
internal fun formatInstant(instant: Instant): String {
    val text = instant.toString()
    return text.replace('T', ' ').removeSuffix("Z") + " UTC"
}

@FormFactorPreviews
@Composable
private fun ServerSetupContentPreview() {
    ProxmieTheme {
        ServerSetupContent(
            state = ConnectionsUiState(step = 0, address = "https://pve.example:8006"),
            onNameChange = {},
            onAddressChange = {},
            onBackupChange = {},
            onAddBackupChange = {},
            onKindChange = {},
            onMethodChange = {},
            onTokenIdChange = {},
            onUsernameChange = {},
            onSecretChange = {},
            onRealmChange = {},
            onCustomRealmChange = {},
            onNext = {},
            onBack = {},
            onCancel = {},
            onConnect = {},
            onApproveCertificate = {},
            onDismissCertificate = {},
            onSecondFactor = { _, _ -> },
        )
    }
}