package com.prady.proxmie.presentation.screens.connections

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.label
import com.prady.proxmie.domain.connections.AuthenticationMethod
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.SecondFactor
import com.prady.proxmie.domain.connections.SecondFactorPrompt
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.components.CompanionPanel
import com.prady.proxmie.presentation.components.DetailLine
import com.prady.proxmie.presentation.components.MessagePanel
import com.prady.proxmie.presentation.components.PrimaryButton
import com.prady.proxmie.presentation.theme.ControlShape
import com.prady.proxmie.presentation.theme.ProxmieTheme
import com.prady.proxmie.presentation.theme.ProxmieWordmark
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
        onEditAddresses = viewModel::editAddresses,
        onConnect = viewModel::connect,
        onRetrySaved = viewModel::retrySaved,
        onReviewCertificate = viewModel::reviewCertificate,
        onApproveCertificate = viewModel::approveCertificate,
        onDismissCertificate = viewModel::dismissCertificate,
        onSecondFactor = viewModel::submitSecondFactor,
    )
}

/**
 * Server setup, 1:1 with Flutter's `ServerSetupPage`: the same two-pane
 * onboarding above 1000dp, the same logo/status header, the same four steps,
 * review panel and footer, and the same 480dp form column on phones.
 */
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
    onEditAddresses: () -> Unit,
    onConnect: () -> Unit,
    onRetrySaved: () -> Unit = {},
    onReviewCertificate: () -> Unit = {},
    onApproveCertificate: () -> Unit,
    onDismissCertificate: () -> Unit,
    onSecondFactor: (SecondFactor, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        // Flutter switches to the split composition at exactly 1000dp.
        val wide = maxWidth >= 1000.dp
        val form: @Composable (Modifier, Boolean) -> Unit = { formModifier, isWide ->
            SetupForm(
                state = state,
                onNameChange = onNameChange,
                onAddressChange = onAddressChange,
                onBackupChange = onBackupChange,
                onAddBackupChange = onAddBackupChange,
                onKindChange = onKindChange,
                onMethodChange = onMethodChange,
                onTokenIdChange = onTokenIdChange,
                onUsernameChange = onUsernameChange,
                onSecretChange = onSecretChange,
                onRealmChange = onRealmChange,
                onCustomRealmChange = onCustomRealmChange,
                onNext = onNext,
                onBack = onBack,
                onCancel = onCancel,
                onEditAddresses = onEditAddresses,
                onConnect = onConnect,
                onRetrySaved = onRetrySaved,
                onReviewCertificate = onReviewCertificate,
                onApproveCertificate = onApproveCertificate,
                onDismissCertificate = onDismissCertificate,
                onSecondFactor = onSecondFactor,
                modifier = formModifier,
                wide = isWide,
            )
        }
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                BrandPanel(Modifier.weight(5f).fillMaxHeight())
                form(Modifier.weight(6f).fillMaxHeight(), true)
            }
        } else {
            form(Modifier.fillMaxSize(), false)
        }
    }
}

/** Flutter's rose onboarding panel: wordmark, cottage glyph and the promise. */
@Composable
private fun RowScope.BrandPanel(modifier: Modifier) {
    val panel = MaterialTheme.colorScheme.primaryContainer
    val onPanel = MaterialTheme.colorScheme.onPrimaryContainer
    Box(modifier.background(panel), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(56.dp).widthIn(max = 420.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            // Flutter sets the wordmark to 280 wide; the mark's own ratio is
            // 1016.1 × 206, so 57dp keeps the same width.
            ProxmieWordmark(height = 57.dp, tint = onPanel)
            Spacer(Modifier.height(68.dp))
            CottageGlyph(tint = onPanel)
            Spacer(Modifier.height(30.dp))
            Text(
                "Your lab.\nA familiar place.",
                style = MaterialTheme.typography.displaySmall,
                color = onPanel,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-1.5).sp,
            )
            Spacer(Modifier.height(20.dp))
            Text(
                "A little guidance. A clearer picture.\nAnd another way back when you need it.",
                color = onPanel,
                fontSize = 18.sp,
                lineHeight = 28.8.sp,
            )
        }
    }
}

/** A cottage outline instead of the rail's solid-looking house at 88dp. */
@Composable
private fun CottageGlyph(tint: Color) {
    Canvas(
        Modifier
            .size(88.dp)
            .semantics { contentDescription = "Cottage" },
    ) {
        val factor = size.minDimension / 24f
        val stroke = Stroke(
            width = 2f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        fun path(block: Path.() -> Unit) = Path().apply(block)
        val frame = path {
            moveTo(3.5f, 10.5f)
            lineTo(12f, 3.5f)
            lineTo(20.5f, 10.5f)
            moveTo(5.5f, 9.5f)
            lineTo(5.5f, 20.5f)
            lineTo(18.5f, 20.5f)
            lineTo(18.5f, 9.5f)
        }
        val door = path {
            moveTo(14f, 20.5f)
            lineTo(14f, 14f)
            lineTo(9.5f, 14f)
            lineTo(9.5f, 20.5f)
        }
        val window = path {
            moveTo(8.5f, 10.5f)
            lineTo(12f, 10.5f)
            lineTo(12f, 13f)
        }
        scale(factor, factor, pivot = Offset.Zero) {
            listOf(frame, door, window).forEach {
                drawPath(it, color = tint, style = stroke)
            }
        }
    }
}

@Composable
private fun SetupForm(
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
    onEditAddresses: () -> Unit,
    onConnect: () -> Unit,
    onRetrySaved: () -> Unit,
    onReviewCertificate: () -> Unit,
    onApproveCertificate: () -> Unit,
    onDismissCertificate: () -> Unit,
    onSecondFactor: (SecondFactor, String) -> Unit,
    modifier: Modifier,
    wide: Boolean,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(if (wide) 40.dp else 20.dp),
        ) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Flutter draws the 120dp wordmark here; 24dp keeps that width.
                ProxmieWordmark(height = 24.dp)
                Spacer(Modifier.weight(1f))
                ConnectionStatus(state)
            }
            Spacer(Modifier.height(28.dp))
            Text(
                "YOUR HOME LAB, A LITTLE CLOSER",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                letterSpacing = 1.1.sp,
            )
            Spacer(Modifier.height(14.dp))
            Text(
                when (state.step) {
                    0 -> if (state.editing) "Let’s update your server." else "Let’s add your server."
                    1 -> "A second way home?"
                    2 -> "Your own key home."
                    else -> "Looking good. Take a look."
                },
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-1.1).sp,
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
            Spacer(Modifier.height(20.dp))

            when (state.step) {
                0 -> AddressStep(state, onNameChange, onAddressChange)
                1 -> BackupStep(state, onBackupChange, onAddBackupChange, onKindChange, onNext)
                2 -> CredentialStep(
                    state, onMethodChange, onTokenIdChange, onUsernameChange,
                    onSecretChange, onRealmChange, onCustomRealmChange,
                )
                else -> ReviewStep(state, onEditAddresses)
            }

            Spacer(Modifier.height(24.dp))
            val problem = state.formError ?: if (
                state.certificate == null &&
                (state.step == FINAL_SETUP_STEP || state.editing)
            ) {
                state.failure?.message
            } else {
                null
            }
            if (problem != null) {
                MessagePanel("Let’s check this connection", problem)
                Spacer(Modifier.height(18.dp))
            }
            if (state.editing && state.failure != null && state.step == 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onRetrySaved,
                        enabled = !state.busy,
                        shape = ControlShape,
                    ) { Text("Retry saved connection") }
                    if (state.canReviewCertificate) {
                        OutlinedButton(
                            onClick = onReviewCertificate,
                            enabled = !state.busy,
                            shape = ControlShape,
                        ) { Text("Review new certificate") }
                    }
                }
                Spacer(Modifier.height(18.dp))
            }

            state.secondFactor?.let { prompt ->
                SecondFactorPromptCard(
                    prompt = prompt,
                    submitting = state.factorSubmitting,
                    error = state.factorError,
                    onSubmit = onSecondFactor,
                )
                Spacer(Modifier.height(18.dp))
            }

            Text(
                "Your credentials stay in this device’s secure storage.\nNo hosted account is needed.",
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
            }
            Spacer(Modifier.height(14.dp))
            SetupActions(
                step = state.step,
                editing = state.editing,
                busy = state.busy,
                waitingForSecondFactor = state.secondFactor != null,
                onBack = onBack,
                onCancel = onCancel,
                onNext = onNext,
                onConnect = onConnect,
            )
        }
    }
    state.certificate?.let { certificate ->
        CertificateReviewDialog(
            address = state.address,
            certificate = certificate,
            onApprove = onApproveCertificate,
            onDismiss = onDismissCertificate,
        )
    }
}

@Composable
private fun SetupActions(
    step: Int,
    editing: Boolean,
    busy: Boolean,
    waitingForSecondFactor: Boolean,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    onNext: () -> Unit,
    onConnect: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (step > 0) {
            OutlinedButton(
                onClick = onBack,
                enabled = !busy,
                shape = ControlShape,
                modifier = Modifier.weight(0.38f).heightIn(min = 56.dp),
            ) { Text("Back") }
        } else if (!editing) {
            OutlinedButton(
                onClick = onCancel,
                enabled = !busy,
                shape = ControlShape,
                modifier = Modifier.weight(0.38f).heightIn(min = 56.dp),
            ) { Text("Cancel") }
        }
        PrimaryButton(
            text = when {
                busy && waitingForSecondFactor -> "Waiting for verification…"
                busy -> "Checking your server…"
                step == FINAL_SETUP_STEP -> "Connect and save"
                else -> "Continue"
            },
            onClick = if (step == FINAL_SETUP_STEP) onConnect else onNext,
            loading = busy,
            leadingArrow = !busy,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Flutter's `ConnectionStatusButton`, reduced to its label and status dot. */
@Composable
private fun ConnectionStatus(state: ConnectionsUiState) {
    val connected = state.connected && state.failure == null
    val dot = when {
        connected -> MaterialTheme.colorScheme.primary
        state.busy -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.outline
    }
    val label = when {
        state.failure != null -> "Offline"
        connected -> "Online"
        state.busy -> "Connecting…"
        else -> "Not connected"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(8.dp).background(dot, CircleShape))
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}

@Composable
private fun AddressStep(
    state: ConnectionsUiState,
    onNameChange: (String) -> Unit,
    onAddressChange: (String) -> Unit,
) {
    SetupField(
        value = state.address,
        onValueChange = onAddressChange,
        label = "Proxmox server address",
        hint = "https://192.168.1.10:8006",
        helper = "Include a port if your server uses one.\nWithout a scheme, I’ll use https://.",
        keyboardType = KeyboardType.Uri,
    )
    Spacer(Modifier.height(22.dp))
    SetupField(
        value = state.name,
        onValueChange = onNameChange,
        label = "Server nickname",
        hint = "Home lab",
    )
}

@Composable
private fun BackupStep(
    state: ConnectionsUiState,
    onBackupChange: (String) -> Unit,
    onAddBackupChange: (Boolean) -> Unit,
    onKindChange: (AddressKind) -> Unit,
    onNext: () -> Unit,
) {
    CompanionPanel {
        Text("Primary address")
        Spacer(Modifier.height(8.dp))
        SelectionContainer {
            Text(state.normalizedAddress ?: state.address)
        }
        Spacer(Modifier.height(18.dp))
        PickerField(
            label = "Address type",
            value = state.kind.label,
            options = AddressKind.entries.map { it.name to it.label },
            onSelect = { onKindChange(AddressKind.valueOf(it)) },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "This is an address hint, not a reachability check.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(20.dp))
    Text(
        if (state.kind == AddressKind.tailscale) {
            "This looks like a Tailscale address."
        } else {
            "Want an optional backup address?"
        },
        style = MaterialTheme.typography.titleMedium,
    )
    Spacer(Modifier.height(8.dp))
    Text(
        "Add a local address for this same server. It can help if the primary route is " +
            "unavailable and you’re on your local network.",
    )
    Spacer(Modifier.height(16.dp))
    if (!state.addBackup) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = { onAddBackupChange(true) },
                shape = ControlShape,
                modifier = Modifier.heightIn(min = 52.dp),
            ) { Text("Add local address") }
            TextButton(onClick = onNext) { Text("Skip for now") }
        }
    } else {
        SetupField(
            value = state.backup,
            onValueChange = onBackupChange,
            label = "Local backup address",
            hint = "https://192.168.1.10:8006",
            helper = "Use the address of the same Proxmox server.",
            keyboardType = KeyboardType.Uri,
        )
        Spacer(Modifier.height(10.dp))
        TextButton(
            onClick = {
                onAddBackupChange(false)
                onBackupChange("")
            },
        ) { Text("Remove backup address") }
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
    var helpOpen by remember { mutableStateOf(false) }
    val password = state.method == AuthenticationMethod.password

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Sign-in method", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.weight(1f))
        TextButton(
            onClick = { helpOpen = true },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp),
        ) { Text("Connection help") }
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MethodChoice(
            text = "API token · Recommended",
            selected = !password,
            onClick = { onMethodChange(AuthenticationMethod.apiToken) },
            modifier = Modifier.weight(1f),
        )
        MethodChoice(
            text = "Username & password",
            selected = password,
            onClick = { onMethodChange(AuthenticationMethod.password) },
            modifier = Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(20.dp))

    if (password) {
        SetupField(
            value = state.username,
            onValueChange = onUsernameChange,
            label = "Username",
            hint = "example",
            helper = "Enter your username; choose its authentication realm below.",
        )
        Spacer(Modifier.height(20.dp))
        PickerField(
            label = "Realm",
            value = when (state.realm) {
                "pam" -> "Linux PAM"
                "pve" -> "Proxmox VE"
                else -> "Custom realm"
            },
            options = listOf(
                "pam" to "Linux PAM",
                "pve" to "Proxmox VE",
                "custom" to "Custom realm",
            ),
            onSelect = onRealmChange,
        )
        if (state.realm == "custom") {
            Spacer(Modifier.height(20.dp))
            SetupField(
                value = state.customRealm,
                onValueChange = onCustomRealmChange,
                label = "Realm ID",
                hint = "example",
                helper = "Use a password realm configured on your server. " +
                    "Browser SSO is not supported.",
            )
        }
    } else {
        SetupField(
            value = state.tokenId,
            onValueChange = onTokenIdChange,
            label = "API token ID",
            hint = "example@pam!token-name",
            helper = "Include the user, realm and token name.",
        )
    }
    Spacer(Modifier.height(20.dp))
    SetupField(
        value = state.secret,
        onValueChange = onSecretChange,
        label = if (password) "Password" else "Token secret",
        helper = when {
            state.canRetainCredential -> "Leave blank to retain the saved credentials."
            password -> "Stored securely on this device for reconnecting."
            else -> "Shown once when you create the token in Proxmox."
        },
        secret = true,
        keyboardType = KeyboardType.Password,
    )
    Spacer(Modifier.height(20.dp))
    Text(
        if (password) {
            "Use a dedicated Proxmox user with PVEAuditor for read-only access. Features " +
                "follow that user’s permissions. If your account has two-factor authentication " +
                "enabled, I’ll ask for its code after checking your password."
        } else {
            "Use PVEAuditor read-only access for both the user and token, with Privilege " +
                "Separation enabled. The help above walks you through each setting."
        },
    )

    if (helpOpen) {
        ApiConnectionHelpDialog(
            method = state.method,
            onDismiss = { helpOpen = false },
        )
    }
}

@Composable
private fun MethodChoice(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        shape = ControlShape,
        modifier = modifier.heightIn(min = 52.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                Color.Transparent
            },
            contentColor = if (selected) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.primary
            },
        ),
    ) {
        Text(text, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
private fun ReviewStep(state: ConnectionsUiState, onEditAddresses: () -> Unit) {
    val password = state.method == AuthenticationMethod.password
    CompanionPanel(title = state.name.trim().ifEmpty { "Home lab" }) {
        DetailLine(
            "Primary · ${state.kind.label}",
            state.normalizedAddress ?: state.address,
        )
        DetailLine(
            "Local backup",
            if (state.addBackup && state.backup.isNotBlank()) {
                state.backup.trim()
            } else {
                "Skipped · you can add it later"
            },
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(8.dp))
        DetailLine(
            if (password) "Username & password" else "API token",
            if (password) {
                "${state.username.trim()}@${state.effectiveRealm}"
            } else {
                state.tokenId.trim()
            },
        )
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = onEditAddresses) { Text("Edit addresses") }
    }
}

/** Flutter's themed `TextFormField`: filled, outlined and 14dp cornered. */
@Composable
private fun SetupField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    hint: String? = null,
    helper: String? = null,
    secret: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = hint?.let { { Text(it) } },
        supportingText = helper?.let {
            {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge,
        visualTransformation = if (secret) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        shape = ControlShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            errorBorderColor = MaterialTheme.colorScheme.error,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Flutter's `DropdownButtonFormField`, drawn as a matching picker. */
@Composable
private fun PickerField(
    label: String,
    value: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            shape = ControlShape,
            modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = 18.dp,
                vertical = 10.dp,
            ),
        ) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(value, style = MaterialTheme.typography.bodyLarge)
            }
            Text("▾", style = MaterialTheme.typography.bodyLarge)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (id, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        onSelect(id)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun CertificateReviewDialog(
    address: String,
    certificate: CertificateDetails,
    onApprove: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Check your server certificate") },
        text = {
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SelectionContainer { Text(address, style = MaterialTheme.typography.bodySmall) }
                Text(
                    "Compare this SHA-256 fingerprint with the certificate on your Proxmox server. " +
                        "Trust applies only to this address and certificate.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                SelectionContainer {
                    Text(certificate.fingerprint, style = MaterialTheme.typography.bodySmall)
                }
                Text("Issuer: ${certificate.issuer}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "Valid until ${formatInstant(certificate.validUntil)}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "No credentials were sent to this unverified certificate.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Button(onClick = onApprove, shape = ControlShape) {
                Text("Trust this certificate")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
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

    CompanionPanel {
        Text("Verify this sign-in", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text(
            "${prompt.username} at ${prompt.url} asked for a second factor.",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(12.dp))
        prompt.factors.forEach { factor ->
            Row(verticalAlignment = Alignment.CenterVertically) {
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
        SetupField(
            value = code,
            onValueChange = { code = it },
            label = "Code",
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
            onEditAddresses = {},
            onConnect = {},
            onApproveCertificate = {},
            onDismissCertificate = {},
            onSecondFactor = { _, _ -> },
        )
    }
}
