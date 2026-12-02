package com.prady.proxmie.presentation.screens.connections

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.IconButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.prady.proxmie.domain.companion.ServerAddress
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
import com.prady.proxmie.presentation.components.PrimaryButton
import com.prady.proxmie.presentation.theme.BrandColors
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
        onEditCredentials = viewModel::editCredentials,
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
    onEditCredentials: () -> Unit = onEditAddresses,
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
                onEditCredentials = onEditCredentials,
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
    // Flutter deliberately uses the decorative rose and brand ink here, not the
    // Material primary-container pair that colours controls.
    val panel = BrandColors.Rose
    val onPanel = BrandColors.Ink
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
    onEditCredentials: () -> Unit = onEditAddresses,
    onConnect: () -> Unit,
    onRetrySaved: () -> Unit,
    onReviewCertificate: () -> Unit,
    onApproveCertificate: () -> Unit,
    onDismissCertificate: () -> Unit,
    onSecondFactor: (SecondFactor, String) -> Unit,
    modifier: Modifier,
    wide: Boolean,
) {
    // A failure belongs in front of you, not at the bottom of a scrolling body
    // that can sit below the fold. Dismissing hides this attempt's message; the
    // next attempt re-arms it so a repeated failure still reports itself.
    var dismissedProblem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.busy) {
        if (state.busy) dismissedProblem = null
    }
    val problem = state.formError ?: if (
        state.certificate == null &&
        (state.step == FINAL_SETUP_STEP || state.editing)
    ) {
        state.failure?.message
    } else {
        null
    }
    // Setup is a root route, so it pads for the system bars itself: the wordmark
    // used to sit under the status bar here. The IME rides with the action bar,
    // which keeps the field being typed into above the keyboard.
    val insetSides = WindowInsetsSides.Top + WindowInsetsSides.Bottom +
        if (wide) WindowInsetsSides.End else WindowInsetsSides.Horizontal
    Column(
        modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(insetSides))
            .imePadding(),
    ) {
        SetupTopBar(
            step = state.step,
            busy = state.busy,
            onBack = onBack,
            onClose = onCancel,
        )
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = if (wide) 48.dp else 24.dp)
                    .padding(top = 8.dp, bottom = 24.dp),
            ) {
            Spacer(Modifier.height(8.dp))
            Text(
                when (state.step) {
                    0 -> "Where is your Proxmox server?"
                    1 -> "Add a second way home"
                    2 -> "Your own key home"
                    else -> "Ready to verify"
                },
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-1.1).sp,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                when (state.step) {
                    0 -> "The address you use for the Proxmox web UI. I’ll add https:// if you leave it off."
                    1 -> "Optional. A local address reaches the same server when your main route is down."
                    2 -> "A scoped API token is safer than your Proxmox password. Create one under Datacenter → Permissions → API Tokens."
                    else -> "Nothing is saved until your server answers and read-only access is confirmed."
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
                else -> ReviewStep(state, onEditAddresses, onEditCredentials)
            }

            Spacer(Modifier.height(28.dp))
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

            }
        }
        SetupActionBar(
            step = state.step,
            busy = state.busy,
            waitingForSecondFactor = state.secondFactor != null,
            onBack = onBack,
            onNext = onNext,
            onConnect = onConnect,
        )
    }
    state.certificate?.let { certificate ->
        CertificateReviewDialog(
            address = state.address,
            certificate = certificate,
            onApprove = onApproveCertificate,
            onDismiss = onDismissCertificate,
        )
    }
    if (problem != null && problem != dismissedProblem) {
        ConnectionProblemDialog(
            problem = problem,
            onDismiss = { dismissedProblem = problem },
        )
    }
}

/**
 * Reports the answer to "Verify & save" as a dialog. As a panel it landed at
 * the end of the form, under the pinned action bar's shadow of content, where
 * a failed connection read as part of the layout instead of a result.
 */
@Composable
private fun ConnectionProblemDialog(problem: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        // White, like the form's cards: the stock tonal surface reads as a
        // system dialog dropped on top of the flow.
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        icon = {
            Glyph(
                SetupGlyph.Alert,
                glyphSize = 28.dp,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = { Text("Let’s check this connection") },
        text = { Text(problem, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            Button(onClick = onDismiss, shape = ControlShape) { Text("Got it") }
        },
    )
}

/** The fixed header: where you are, how far is left, and a way back out. */
@Composable
private fun SetupTopBar(
    step: Int,
    busy: Boolean,
    onBack: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(start = 8.dp, end = 24.dp, top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = if (step > 0) onBack else onClose,
                enabled = !busy,
                modifier = Modifier.size(44.dp),
            ) {
                Glyph(
                    kind = if (step > 0) SetupGlyph.Back else SetupGlyph.Close,
                    glyphSize = 20.dp,
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                "Add server",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "STEP ${step + 1} OF ${FINAL_SETUP_STEP + 1}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            repeat(FINAL_SETUP_STEP + 1) { index ->
                Box(
                    Modifier
                        .weight(1f)
                        .height(4.dp)
                        .background(
                            if (index <= step) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                            CircleShape,
                        ),
                )
            }
        }
    }
}

/**
 * The pinned action bar. Keeping the primary action in one place means the
 * button does not move between steps as the form above it grows or shrinks.
 */
@Composable
private fun SetupActionBar(
    step: Int,
    busy: Boolean,
    waitingForSecondFactor: Boolean,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onConnect: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PrimaryButton(
                    text = when {
                        busy && waitingForSecondFactor -> "Waiting for verification…"
                        busy -> "Checking your server…"
                        step == FINAL_SETUP_STEP -> "Verify & save"
                        else -> "Continue"
                    },
                    onClick = if (step == FINAL_SETUP_STEP) onConnect else onNext,
                    loading = busy,
                    leadingArrow = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                when (step) {
                    1 -> TextButton(onClick = onNext, enabled = !busy) {
                        Text("Skip · add it later")
                    }
                    FINAL_SETUP_STEP -> TextButton(onClick = onBack, enabled = !busy) {
                        Text("Back")
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Glyph(
                        SetupGlyph.Lock,
                        glyphSize = 12.dp,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "Stored on this device",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Flutter's `ConnectionStatusButton`, reduced to its label and status dot. */
@Composable
private fun AddressStep(
    state: ConnectionsUiState,
    onNameChange: (String) -> Unit,
    onAddressChange: (String) -> Unit,
) {
    val resolved = remember(state.address) {
        runCatching { ServerAddress.parse(state.address) }.getOrNull()
    }
    SetupField(
        value = state.address,
        onValueChange = onAddressChange,
        label = "Proxmox server address",
        hint = "https://192.168.1.10:8006",
        helper = "Include a port if your server uses one.\nWithout a scheme, I’ll use https://.",
        keyboardType = KeyboardType.Uri,
    )
    if (resolved != null) {
        Spacer(Modifier.height(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Glyph(SetupGlyph.Check, glyphSize = 14.dp, tint = MaterialTheme.colorScheme.primary)
            Text(
                resolved.url,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
    Spacer(Modifier.height(20.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Spacer(Modifier.height(16.dp))
    SetupField(
        value = state.name,
        onValueChange = onNameChange,
        label = "Name this lab",
        hint = "Home lab",
    )
}

@Composable
private fun BackupStep(
    state: ConnectionsUiState,
    onBackupChange: (String) -> Unit,
    onAddBackupChange: (Boolean) -> Unit,
    onKindChange: (AddressKind) -> Unit,
) {
    SetupCard {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Glyph(SetupGlyph.Globe, glyphSize = 18.dp, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SectionLabel("PRIMARY ROUTE")
                SelectionContainer {
                    Text(
                        state.normalizedAddress ?: state.address,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Text(
                    "${state.name.trim().ifEmpty { "Home lab" }} · ${state.kind.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (state.addBackup) {
            SetupField(
                value = state.backup,
                onValueChange = onBackupChange,
                label = "Local backup address",
                hint = "https://192.168.1.10:8006",
                helper = "Use the address of the same Proxmox server.",
                keyboardType = KeyboardType.Uri,
            )
            TextButton(
                onClick = {
                    onAddBackupChange(false)
                    onBackupChange("")
                },
                contentPadding = PaddingValues(0.dp),
            ) { Text("Remove backup address") }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Glyph(SetupGlyph.Plus, glyphSize = 18.dp, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    SectionLabel("LOCAL BACKUP")
                    Text(
                        "Not set yet",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = { onAddBackupChange(true) },
                        contentPadding = PaddingValues(0.dp),
                    ) { Text("Add local address") }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        PickerField(
            label = "Address type",
            value = state.kind.label,
            options = AddressKind.entries.map { it.name to it.label },
            onSelect = { onKindChange(AddressKind.valueOf(it)) },
        )
        Text(
            "This is an address hint, not a reachability check.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(14.dp))
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Glyph(SetupGlyph.Lock, glyphSize = 14.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            if (state.kind == AddressKind.tailscale) {
                "Tailscale keeps one address on every network."
            } else {
                "Only tried when the primary fails. It never leaves this device."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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

    // The recommendation labels the choice instead of living inside it: inside
    // the segment it made that cell taller than its neighbour and read as part
    // of the button.
    Row(
        Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SectionLabel("SIGN-IN METHOD")
        Text(
            "RECOMMENDED · API TOKEN",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            letterSpacing = 0.6.sp,
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SegmentedChoice(
            title = "API token",
            selected = !password,
            onClick = { onMethodChange(AuthenticationMethod.apiToken) },
            modifier = Modifier.weight(1f),
        )
        SegmentedChoice(
            title = "User & password",
            selected = password,
            onClick = { onMethodChange(AuthenticationMethod.password) },
            modifier = Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(16.dp))

    SetupCard {
        if (password) {
            SetupField(
                value = state.username,
                onValueChange = onUsernameChange,
                label = "Username",
                hint = "example",
                helper = "Enter your username; choose its authentication realm below.",
            )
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Glyph(SetupGlyph.Check, glyphSize = 14.dp, tint = MaterialTheme.colorScheme.primary)
            Text(
                if (password) {
                    "Dedicated user · PVEAuditor read-only"
                } else {
                    "PVEAuditor · read-only · privilege separation on"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = { helpOpen = true }, contentPadding = PaddingValues(0.dp)) {
            Text("How to create this token")
        }
    }

    if (helpOpen) {
        ApiConnectionHelpDialog(
            method = state.method,
            onDismiss = { helpOpen = false },
        )
    }
}

/** One cell of the two-way sign-in choice. */
@Composable
private fun SegmentedChoice(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(ControlShape)
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLowest
                },
            )
            .border(
                width = 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = ControlShape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Every summary row is also the way back to the step that owns it, so the
 * review page has no separate "edit" affordance to hunt for.
 */
@Composable
private fun ReviewStep(
    state: ConnectionsUiState,
    onEditAddresses: () -> Unit,
    onEditCredentials: () -> Unit,
) {
    val password = state.method == AuthenticationMethod.password
    val backup = if (state.addBackup && state.backup.isNotBlank()) state.backup.trim() else null
    SetupCard {
        SummaryRow(
            label = "SERVER",
            value = state.name.trim().ifEmpty { "Home lab" },
            onClick = onEditAddresses,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SummaryRow(
            label = "PRIMARY · ${state.kind.label}",
            value = state.normalizedAddress ?: state.address,
            onClick = onEditAddresses,
            mono = true,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SummaryRow(
            label = "BACKUP",
            value = backup ?: "Not set · add later",
            onClick = onEditAddresses,
            muted = backup == null,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SummaryRow(
            label = "SIGN-IN",
            value = if (password) {
                "${state.username.trim()}@${state.effectiveRealm}"
            } else {
                state.tokenId.trim()
            },
            onClick = onEditCredentials,
            mono = !password,
        )
    }
    Spacer(Modifier.height(20.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("WHAT HAPPENS NEXT")
        NextStepRow(SetupGlyph.Lock, "Verify the TLS certificate")
        NextStepRow(SetupGlyph.Globe, "Read the Proxmox version")
        NextStepRow(SetupGlyph.Check, "Confirm read-only permissions")
    }
}

/** A white, hairline-bordered container: the setup flow's standard card. */
@Composable
private fun SetupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(ControlShape)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, ControlShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        letterSpacing = 0.6.sp,
    )
}

/** A tappable summary row: label, value and the chevron that says "edit me". */
@Composable
private fun SummaryRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    mono: Boolean = false,
    muted: Boolean = false,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(ControlShape)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SectionLabel(label)
            Text(
                value.ifBlank { "—" },
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = if (mono) FontFamily.Monospace else null,
                color = if (muted) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Glyph(SetupGlyph.Chevron, glyphSize = 16.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NextStepRow(kind: SetupGlyph, text: String) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Glyph(kind, glyphSize = 14.dp, tint = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

private enum class SetupGlyph { Close, Back, Chevron, Check, Plus, Globe, Alert, Lock }

/** The flow's line glyphs, drawn from primitives like the rest of the UI. */
@Composable
private fun Glyph(kind: SetupGlyph, glyphSize: Dp, tint: Color) {
    Canvas(Modifier.size(glyphSize)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = size.minDimension * 0.1f, cap = StrokeCap.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(
                tint,
                Offset(x1 * w, y1 * h),
                Offset(x2 * w, y2 * h),
                stroke.width,
                StrokeCap.Round,
            )
        }
        when (kind) {
            SetupGlyph.Close -> {
                line(0.22f, 0.22f, 0.78f, 0.78f)
                line(0.78f, 0.22f, 0.22f, 0.78f)
            }
            SetupGlyph.Back -> {
                line(0.28f, 0.5f, 0.76f, 0.5f)
                line(0.28f, 0.5f, 0.48f, 0.3f)
                line(0.28f, 0.5f, 0.48f, 0.7f)
            }
            SetupGlyph.Chevron -> {
                line(0.4f, 0.28f, 0.62f, 0.5f)
                line(0.62f, 0.5f, 0.4f, 0.72f)
            }
            SetupGlyph.Check -> {
                line(0.2f, 0.54f, 0.42f, 0.75f)
                line(0.42f, 0.75f, 0.8f, 0.27f)
            }
            SetupGlyph.Plus -> {
                line(0.5f, 0.2f, 0.5f, 0.8f)
                line(0.2f, 0.5f, 0.8f, 0.5f)
            }
            SetupGlyph.Alert -> {
                drawCircle(tint, radius = w * 0.36f, center = Offset(w / 2, h / 2), style = stroke)
                line(0.5f, 0.28f, 0.5f, 0.56f)
                line(0.5f, 0.7f, 0.5f, 0.705f)
            }
            SetupGlyph.Globe -> {
                drawCircle(tint, radius = w * 0.36f, center = Offset(w / 2, h / 2), style = stroke)
                line(0.14f, 0.5f, 0.86f, 0.5f)
                drawArc(
                    tint,
                    startAngle = 90f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.3f, h * 0.14f),
                    size = Size(w * 0.4f, h * 0.72f),
                    style = stroke,
                )
                drawArc(
                    tint,
                    startAngle = -90f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.3f, h * 0.14f),
                    size = Size(w * 0.4f, h * 0.72f),
                    style = stroke,
                )
            }
            SetupGlyph.Lock -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.2f, h * 0.45f),
                    size = Size(w * 0.6f, h * 0.42f),
                    cornerRadius = CornerRadius(w * 0.1f),
                    style = stroke,
                )
                drawArc(
                    tint,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(w * 0.32f, h * 0.16f),
                    size = Size(w * 0.36f, h * 0.5f),
                    style = stroke,
                )
            }
        }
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
