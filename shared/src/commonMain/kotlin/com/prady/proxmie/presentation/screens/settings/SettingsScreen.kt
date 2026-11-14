package com.prady.proxmie.presentation.screens.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.core.common.localMinuteOfDay
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.appearance.Accent
import com.prady.proxmie.domain.appearance.AppearancePreferences
import com.prady.proxmie.domain.appearance.HomeStyle
import com.prady.proxmie.domain.appearance.SurfaceStyle
import com.prady.proxmie.domain.appearance.ThemeMode
import com.prady.proxmie.domain.connections.AuthenticationMethod
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.adaptive.LocalWindowWidthClass
import com.prady.proxmie.presentation.adaptive.WindowWidthClass
import com.prady.proxmie.presentation.components.CompanionPanel
import com.prady.proxmie.presentation.theme.AccentScheme
import com.prady.proxmie.presentation.theme.Brightness
import com.prady.proxmie.presentation.theme.ProxmieTheme
import com.prady.proxmie.presentation.theme.homeDesign
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.roundToInt
import kotlin.time.Instant

/**
 * Settings, 1:1 with Flutter's companion settings: the saved server card, one
 * grouped appearance panel, the notification entry, continuous monitoring and
 * the About copy. Appearance writes through one repository so the app theme and
 * this preview never drift.
 */
@Composable
fun SettingsScreen(
    onEditServer: () -> Unit,
    onDisconnect: () -> Unit,
    onAlertPreferences: () -> Unit,
    onObserverSetup: () -> Unit,
    onLicences: () -> Unit,
    viewModel: SettingsViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val removal by viewModel.removal.collectAsStateWithLifecycle()
    val connection by live.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(removal.removed) {
        if (removal.removed) {
            viewModel.consumeRemovalResult()
            onDisconnect()
        }
    }

    SettingsContent(
        state = state,
        saved = connection.saved,
        removal = removal,
        failure = connection.failure?.message,
        busy = connection.busy,
        connected = connection.connected,
        verification = connection.verification,
        backupNote = connection.backupNote,
        onReconnect = { scope.launch { live.reconnect() } },
        onVerifyBackup = { scope.launch { live.verifyBackup() } },
        onRemove = viewModel::removeConnection,
        onMode = viewModel::setMode,
        onAccent = viewModel::setAccent,
        onSurface = viewModel::setSurface,
        onHomeStyle = viewModel::setHomeStyle,
        onContrast = viewModel::setContrast,
        onGlass = viewModel::setGlassOpacity,
        onEditServer = onEditServer,
        onDisconnect = onDisconnect,
        onAlertPreferences = onAlertPreferences,
        onObserverSetup = onObserverSetup,
        onLicences = onLicences,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsContent(
    state: AppearancePreferences,
    saved: SavedConnection?,
    removal: ConnectionRemovalState,
    failure: String?,
    busy: Boolean,
    connected: Boolean,
    verification: ConnectionVerification?,
    backupNote: String?,
    onReconnect: () -> Unit,
    onVerifyBackup: () -> Unit,
    onRemove: () -> Unit,
    onMode: (ThemeMode) -> Unit,
    onAccent: (Accent) -> Unit,
    onSurface: (SurfaceStyle) -> Unit,
    onHomeStyle: (HomeStyle) -> Unit,
    onContrast: (Float) -> Unit,
    onGlass: (Float) -> Unit,
    onEditServer: () -> Unit,
    onDisconnect: () -> Unit,
    onAlertPreferences: () -> Unit,
    onObserverSetup: () -> Unit,
    onLicences: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmRemove by remember { mutableStateOf(false) }
    val compact = LocalWindowWidthClass.current == WindowWidthClass.Compact
    val horizontal = if (compact) 20.dp else 36.dp
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = horizontal, vertical = 24.dp),
    ) {
        SettingsPageHeading()

        SettingsServerCard(
            saved = saved,
            verification = verification,
            failure = failure,
            busy = busy,
            connected = connected,
            backupNote = backupNote,
            removing = removal.removing,
            removalError = removal.error,
            onReconnect = onReconnect,
            onVerifyBackup = onVerifyBackup,
            onEditServer = onEditServer,
            onDisconnect = onDisconnect,
            onRemoveRequest = { confirmRemove = true },
        )

        Spacer(Modifier.height(24.dp))
        SettingsAppearancePanel(
            state = state,
            onMode = onMode,
            onAccent = onAccent,
            onSurface = onSurface,
            onHomeStyle = onHomeStyle,
            onContrast = onContrast,
            onGlass = onGlass,
        )

        Spacer(Modifier.height(24.dp))
        SettingsNotificationsPanel(onAlertPreferences)

        Spacer(Modifier.height(24.dp))
        SettingsMonitoringPanel(onObserverSetup)

        Spacer(Modifier.height(24.dp))
        SettingsAboutPanel(onLicences)
        Spacer(Modifier.height(24.dp))
    }

    if (confirmRemove && saved != null) {
        AlertDialog(
            onDismissRequest = { if (!removal.removing) confirmRemove = false },
            title = { Text("Remove ${saved.name}?") },
            text = {
                Text(
                    "Remove ${saved.primary.url}, its saved credentials, notification " +
                        "preferences and local notification/operation history from this " +
                        "device? Server tasks can continue after removal. This does not " +
                        "revoke access in Proxmox.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmRemove = false
                        onRemove()
                    },
                    enabled = !removal.removing,
                ) { Text("Remove saved data") }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmRemove = false },
                    enabled = !removal.removing,
                ) { Text("Keep connection") }
            },
        )
    }
}

@Composable
private fun SettingsPageHeading() {
    Column(
        Modifier.padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Text(
            "Make yourself at home.",
            style = MaterialTheme.typography.headlineMedium,
        )
        Text(
            "A few preferences for your companion.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsServerCard(
    saved: SavedConnection?,
    verification: ConnectionVerification?,
    failure: String?,
    busy: Boolean,
    connected: Boolean,
    backupNote: String?,
    removing: Boolean,
    removalError: String?,
    onReconnect: () -> Unit,
    onVerifyBackup: () -> Unit,
    onEditServer: () -> Unit,
    onDisconnect: () -> Unit,
    onRemoveRequest: () -> Unit,
) {
    CompanionPanel(title = saved?.name ?: "Server") {
        if (saved == null) {
            Text(
                "One Proxmox server can be saved on this device, with an optional " +
                    "local backup address.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            failure?.let {
                Spacer(Modifier.height(8.dp))
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(16.dp))
            SettingsFilledAction(
                label = "Add a server",
                glyph = SettingsGlyph.Add,
                onClick = onEditServer,
                enabled = !busy,
            )
            return@CompanionPanel
        }

        SettingsStatusPill(
            if (busy) "Connecting" else if (connected) "Connected" else "Disconnected",
            connected = connected,
        )
        if (busy) {
            Spacer(Modifier.height(14.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        failure?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium)
        }

        Spacer(Modifier.height(25.dp))
        val facts = buildList {
            add(
                ServerFact(
                    if (connected) "Active address" else "Saved primary",
                    verification?.activeUrl ?: saved.primary.url,
                ),
            )
            add(
                ServerFact(
                    "Authentication",
                    if (saved.authenticationMethod == AuthenticationMethod.apiToken) {
                        "API token"
                    } else {
                        "Username & password"
                    },
                ),
            )
            add(
                ServerFact(
                    if (saved.authenticationMethod == AuthenticationMethod.apiToken) {
                        "API token ID"
                    } else {
                        "Username"
                    },
                    saved.credentialId.ifBlank { "—" },
                ),
            )
            if (verification != null && connected) {
                add(ServerFact("Proxmox VE version", verification.version))
                add(ServerFact("Last verified", verifiedText(verification.checkedAt)))
            }
            saved.localBackup?.let { add(ServerFact("Local backup", it.url)) }
        }
        ServerFactGrid(facts)

        if (verification != null && connected) {
        Spacer(Modifier.height(6.dp))
            Text(
                if (verification.privilegeCount == 0) {
                    "Signed in, but no resource privileges were reported. Review permissions in Proxmox."
                } else {
                    "Your account’s permissions were read successfully. Resource views will respect those permissions."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        saved.localBackup?.let {
            Spacer(Modifier.height(12.dp))
            Text(
                if (saved.backupVerified) {
                    "Backup certificate matches the primary. It can be tried once on a network failure."
                } else {
                    "Backup unverified. Automatic fallback is off."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        backupNote?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium)
        }

        Spacer(Modifier.height(38.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingsFilledAction(
                label = if (connected) "Check connection" else "Reconnect",
                glyph = SettingsGlyph.Refresh,
                onClick = onReconnect,
                enabled = !busy,
            )
            SettingsOutlinedAction(
                label = "Edit connection",
                glyph = SettingsGlyph.Edit,
                onClick = onEditServer,
                enabled = !busy,
            )
            if (saved.localBackup != null && !saved.backupVerified) {
                SettingsOutlinedAction(
                    label = "Verify local backup",
                    onClick = onVerifyBackup,
                    enabled = !busy,
                )
            }
            if (connected) {
                SettingsTextAction(
                    label = "Disconnect",
                    onClick = onDisconnect,
                )
            }
            SettingsTextAction(
                label = if (removing) "Removing…" else "Remove connection",
                glyph = SettingsGlyph.Delete,
                onClick = onRemoveRequest,
                enabled = !removing && !busy,
                danger = true,
            )
        }
        (failure ?: removalError)?.let { message ->
            Spacer(Modifier.height(12.dp))
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(
            "Home, VMs & LXCs and Nodes show read-only server data. Resources outside " +
                "your sign-in’s permissions are omitted by Proxmox.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsAppearancePanel(
    state: AppearancePreferences,
    onMode: (ThemeMode) -> Unit,
    onAccent: (Accent) -> Unit,
    onSurface: (SurfaceStyle) -> Unit,
    onHomeStyle: (HomeStyle) -> Unit,
    onContrast: (Float) -> Unit,
    onGlass: (Float) -> Unit,
) {
    CompanionPanel(title = "Appearance") {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val twoColumns = maxWidth >= 560.dp && LocalDensity.current.fontScale <= 1.3f
            if (twoColumns) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        ThemeModeGroup(state = state, onMode = onMode)
                    }
                    Column(Modifier.weight(1f)) {
                        SurfaceStyleGroup(state = state, onSurface = onSurface, alignEnd = true)
                    }
                }
            } else {
                ThemeModeGroup(state = state, onMode = onMode)
                SettingsDivider()
                SurfaceStyleGroup(state = state, onSurface = onSurface, alignEnd = false)
            }
        }

        SettingsDivider()
        SettingsGroup("Home style") {
            ChoiceRow {
                HomeStyle.entries.forEach { style ->
                    SettingsChoice(
                        selected = state.homeStyle == style,
                        label = if (style == HomeStyle.bento) "Bento" else "Rack",
                        glyph = if (style == HomeStyle.bento) SettingsGlyph.Bento else SettingsGlyph.Rack,
                        onClick = { onHomeStyle(style) },
                    )
                }
            }
        }

        SettingsDivider()
        SettingsGroup("Accent colour") {
            Spacer(Modifier.height(12.dp))
            AccentPaletteGrid(
                selected = state.accent,
                contrast = state.contrast,
                onSelected = onAccent,
            )
        }

        SettingsDivider()
        SettingsGroup("Interface") {
            AppearanceSlider(
                title = "Contrast",
                description = "Increase the contrast of colours, text and borders.",
                value = state.contrast,
                min = AppearancePreferences.MinContrast,
                max = AppearancePreferences.MaxContrast,
                divisions = 20,
                onCommit = onContrast,
            )
            HorizontalDivider(
                Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            val frosted = state.surface == SurfaceStyle.frosted
            AppearanceSlider(
                title = "Glass opacity",
                description = if (frosted) {
                    "Higher values make frosted panels more solid."
                } else {
                    "Choose Frosted to adjust glass opacity."
                },
                value = state.glassOpacity,
                min = AppearancePreferences.MinGlassOpacity,
                max = AppearancePreferences.MaxGlassOpacity,
                divisions = 50,
                enabled = frosted,
                onCommit = onGlass,
            )
        }
    }
}

@Composable
private fun ThemeModeGroup(
    state: AppearancePreferences,
    onMode: (ThemeMode) -> Unit,
) {
    SettingsGroup("Theme mode") {
        ChoiceRow {
            ThemeMode.entries.forEach { mode ->
                val (label, glyph) = when (mode) {
                    ThemeMode.system -> "System" to SettingsGlyph.System
                    ThemeMode.light -> "Light" to SettingsGlyph.Light
                    ThemeMode.dark -> "Dark" to SettingsGlyph.Dark
                }
                SettingsChoice(
                    selected = state.mode == mode,
                    label = label,
                    glyph = glyph,
                    onClick = { onMode(mode) },
                )
            }
        }
    }
}

@Composable
private fun SurfaceStyleGroup(
    state: AppearancePreferences,
    onSurface: (SurfaceStyle) -> Unit,
    alignEnd: Boolean,
) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start,
    ) {
        Text("Surface style", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(12.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(
                8.dp,
                if (alignEnd) Alignment.End else Alignment.Start,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SurfaceStyle.entries.forEach { surface ->
                SettingsChoice(
                    selected = state.surface == surface,
                    label = if (surface == SurfaceStyle.solid) "Solid" else "Frosted",
                    glyph = if (surface == SurfaceStyle.solid) {
                        SettingsGlyph.Solid
                    } else {
                        SettingsGlyph.Frosted
                    },
                    onClick = { onSurface(surface) },
                )
            }
        }
    }
}

@Composable
private fun SettingsNotificationsPanel(onAlertPreferences: () -> Unit) {
    CompanionPanel(title = "Notifications") {
        Text(
            "History, category preferences and quiet hours for your saved server.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(16.dp))
        SettingsOutlinedAction(
            label = "Alert preferences",
            glyph = SettingsGlyph.Bell,
            onClick = onAlertPreferences,
        )
    }
}

@Composable
private fun SettingsMonitoringPanel(onObserverSetup: () -> Unit) {
    CompanionPanel(title = "Continuous monitoring") {
        Text(
            "Run your own observer to watch backups while this app is closed. Events " +
                "go to your own ntfy or Gotify — nothing through a Proxmie service.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(16.dp))
        SettingsOutlinedAction(
            label = "Observer setup & status",
            glyph = SettingsGlyph.Pulse,
            onClick = onObserverSetup,
        )
    }
}

@Composable
private fun SettingsAboutPanel(onLicences: () -> Unit) {
    CompanionPanel(title = "About Proxmie") {
        Text(
            "Your Proxmox companion. A calmer way to stay close to your lab.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "Your server connection and token stay in secure storage on this device. " +
                "No hosted account is needed.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(12.dp))
        TextButton(
            onClick = onLicences,
            contentPadding = PaddingValues(horizontal = 0.dp),
        ) { Text("Open-source licences") }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(12.dp))
        content()
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        Modifier.padding(vertical = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceRow(content: @Composable androidx.compose.foundation.layout.FlowRowScope.() -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun SettingsChoice(
    selected: Boolean,
    label: String,
    glyph: SettingsGlyph,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                } else {
                    Color.Transparent
                },
            )
            .border(
                width = 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = shape,
            )
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SettingsGlyphIcon(glyph, tint = tint, size = 18.dp)
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun AccentPaletteGrid(
    selected: Accent,
    contrast: Float,
    onSelected: (Accent) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val tileWidth = maxWidth.coerceIn(144.dp, 160.dp)
        val listState = rememberLazyListState()
        LaunchedEffect(selected, tileWidth) {
            listState.scrollToItem(selected.ordinal / 2)
        }
        LazyRow(
            state = listState,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items((Accent.entries.size + 1) / 2, key = { it }) { column ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val first = column * 2
                    AccentTile(
                        accent = Accent.entries[first],
                        width = tileWidth,
                        selected = selected == Accent.entries[first],
                        contrast = contrast,
                        onSelected = onSelected,
                    )
                    if (first + 1 < Accent.entries.size) {
                        val second = Accent.entries[first + 1]
                        AccentTile(
                            accent = second,
                            width = tileWidth,
                            selected = selected == second,
                            contrast = contrast,
                            onSelected = onSelected,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccentTile(
    accent: Accent,
    width: Dp,
    selected: Boolean,
    contrast: Float,
    onSelected: (Accent) -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val tones = remember(accent, contrast) { accentTones(accent, contrast) }
    Column(
        Modifier
            .width(width)
            .clip(shape)
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)
                } else {
                    Color.Transparent
                },
            )
            .border(if (selected) 2.dp else 1.dp, border, shape)
            .selectable(
                selected = selected,
                onClick = { onSelected(accent) },
                role = Role.RadioButton,
            ),
    ) {
        Row(Modifier.fillMaxWidth().height(18.dp)) {
            tones.forEach { tone ->
                Box(Modifier.weight(1f).fillMaxSize().background(tone))
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                settingsAccentLabel(accent),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(18.dp)) {
                if (selected) {
                    SettingsGlyphIcon(
                        SettingsGlyph.Check,
                        tint = MaterialTheme.colorScheme.primary,
                        size = 18.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppearanceSlider(
    title: String,
    description: String,
    value: Float,
    min: Float,
    max: Float,
    divisions: Int,
    onCommit: (Float) -> Unit,
    enabled: Boolean = true,
) {
    var dragging by remember(value) { mutableStateOf<Float?>(null) }
    val shown = dragging ?: value
    val descriptionContent: @Composable () -> Unit = {
        Column {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Spacer(Modifier.height(4.dp))
            Text(description, style = MaterialTheme.typography.bodySmall)
        }
    }
    val controls: @Composable () -> Unit = {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(
                    "${(shown * 100).roundToInt()}%",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Slider(
                value = shown,
                onValueChange = { raw ->
                    dragging = snap(raw, min, max, divisions)
                },
                onValueChangeFinished = {
                    val committed = dragging ?: value
                    dragging = null
                    onCommit(committed)
                },
                enabled = enabled,
                valueRange = min..max,
                modifier = Modifier.weight(1f),
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 640.dp && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.3f
        if (wide) {
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) { descriptionContent() }
                Spacer(Modifier.width(24.dp))
                Box(Modifier.width(300.dp)) { controls() }
            }
        } else {
            Column {
                descriptionContent()
                Spacer(Modifier.height(8.dp))
                controls()
            }
        }
    }
}

private fun snap(value: Float, min: Float, max: Float, divisions: Int): Float {
    if (divisions <= 0) return value.coerceIn(min, max)
    val step = (max - min) / divisions
    val snapped = min + ((value - min) / step).roundToInt() * step
    return snapped.coerceIn(min, max)
}

private fun accentTones(accent: Accent, contrast: Float): List<Color> {
    val light = AccentScheme.build(Brightness.Light, accent, contrast)
    val dark = AccentScheme.build(Brightness.Dark, accent, contrast)
    return listOf(
        light.primaryContainer,
        dark.primary,
        light.primary,
        dark.primaryContainer,
        dark.surfaceContainerHighest,
    ).sortedByDescending { AccentScheme.luminance(it) }
}

private fun settingsAccentLabel(accent: Accent): String =
    if (accent == Accent.proxmie) "Proxmie (default)" else accent.label

private data class ServerFact(val label: String, val value: String)

@Composable
private fun ServerFactGrid(facts: List<ServerFact>) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 620.dp) {
            Column {
                facts.chunked(2).forEach { line ->
                    Row(Modifier.fillMaxWidth()) {
                        ServerFactCell(line[0], Modifier.weight(1f), TextAlign.Start)
                        Spacer(Modifier.width(32.dp))
                        if (line.size > 1) {
                            ServerFactCell(line[1], Modifier.weight(1f), TextAlign.End)
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        } else {
            Column {
                facts.forEach { fact ->
                    ServerFactCell(fact, Modifier.fillMaxWidth(), TextAlign.Start)
                }
            }
        }
    }
}

@Composable
private fun ServerFactCell(fact: ServerFact, modifier: Modifier, align: TextAlign) {
    Column(
        modifier.padding(top = 4.dp, bottom = 10.dp),
        horizontalAlignment = if (align == TextAlign.End) Alignment.End else Alignment.Start,
    ) {
        Text(
            fact.label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = align,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            fact.value,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = align,
        )
    }
}

@Composable
private fun SettingsStatusPill(label: String, connected: Boolean) {
    Row(
        Modifier
            .padding(top = 4.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsGlyphIcon(
            if (connected) SettingsGlyph.Link else SettingsGlyph.Info,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
            size = 14.dp,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
private fun SettingsFilledAction(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    glyph: SettingsGlyph? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 52.dp),
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
    ) {
        ActionContent(label, glyph)
    }
}

@Composable
private fun SettingsOutlinedAction(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    glyph: SettingsGlyph? = null,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 52.dp),
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
    ) {
        ActionContent(label, glyph)
    }
}

@Composable
private fun SettingsTextAction(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    danger: Boolean = false,
    glyph: SettingsGlyph? = null,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(8.dp),
        colors = if (danger) {
            ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
        } else {
            ButtonDefaults.textButtonColors()
        },
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
    ) {
        ActionContent(label, glyph)
    }
}

@Composable
private fun ActionContent(label: String, glyph: SettingsGlyph?) {
    if (glyph != null) {
        SettingsGlyphIcon(glyph, size = 18.dp)
        Spacer(Modifier.width(8.dp))
    }
    Text(label, maxLines = 1)
}

private enum class SettingsGlyph {
    System,
    Light,
    Dark,
    Solid,
    Frosted,
    Bento,
    Rack,
    Refresh,
    Edit,
    Delete,
    Add,
    Bell,
    Pulse,
    Check,
    Link,
    Info,
}

/**
 * Small line glyphs drawn as Compose vectors. Compose Multiplatform ships no
 * icon artifact, so Settings keeps its own 24dp geometry, matching the existing
 * route and info glyphs.
 */
@Composable
private fun SettingsGlyphIcon(
    glyph: SettingsGlyph,
    tint: Color = LocalContentColor.current,
    size: Dp = 18.dp,
) {
    Canvas(Modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val stroke = Stroke(
            width = 1.8f * u,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        when (glyph) {
            SettingsGlyph.System -> {
                drawRoundRect(
                    color = tint,
                    topLeft = p(3f, 4f),
                    size = Size(18f * u, 13f * u),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(2f * u),
                    style = stroke,
                )
                drawLine(tint, p(9f, 21f), p(15f, 21f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(12f, 17f), p(12f, 21f), stroke.width, StrokeCap.Round)
            }
            SettingsGlyph.Light -> {
                drawCircle(tint, 4.2f * u, p(12f, 12f), style = stroke)
                repeat(8) { index ->
                    val angle = index * 45.0 * kotlin.math.PI / 180.0
                    val inner = 7.8f
                    val outer = 10f
                    drawLine(
                        tint,
                        p((12 + kotlin.math.cos(angle).toFloat() * inner), (12 + kotlin.math.sin(angle).toFloat() * inner)),
                        p((12 + kotlin.math.cos(angle).toFloat() * outer), (12 + kotlin.math.sin(angle).toFloat() * outer)),
                        stroke.width,
                        StrokeCap.Round,
                    )
                }
            }
            SettingsGlyph.Dark -> {
                val crescent = Path().apply {
                    moveTo(19f * u, 15f * u)
                    cubicTo(17f * u, 21.5f * u, 7f * u, 22f * u, 4.5f * u, 13f * u)
                    cubicTo(2.5f * u, 6f * u, 8f * u, 1.5f * u, 15f * u, 3f * u)
                    cubicTo(9.5f * u, 7f * u, 10f * u, 12f * u, 19f * u, 15f * u)
                    close()
                }
                drawPath(crescent, tint, style = stroke)
            }
            SettingsGlyph.Solid -> drawRoundRect(
                tint,
                p(3.5f, 4f),
                Size(17f * u, 16f * u),
                androidx.compose.ui.geometry.CornerRadius(2f * u),
                style = stroke,
            )
            SettingsGlyph.Frosted -> {
                drawRoundRect(
                    tint,
                    p(3.5f, 4f),
                    Size(17f * u, 16f * u),
                    androidx.compose.ui.geometry.CornerRadius(2f * u),
                    style = stroke,
                )
                listOf(8f to 9f, 12f to 9f, 16f to 9f, 8f to 13f, 12f to 13f, 16f to 13f).forEach {
                    drawCircle(tint, 0.9f * u, p(it.first, it.second))
                }
            }
            SettingsGlyph.Bento -> {
                val side = 6.5f * u
                val radius = androidx.compose.ui.geometry.CornerRadius(1.5f * u)
                listOf(4f to 4f, 13.5f to 4f, 4f to 13.5f, 13.5f to 13.5f).forEach {
                    drawRoundRect(tint, p(it.first, it.second), Size(side, side), radius)
                }
            }
            SettingsGlyph.Rack -> {
                drawRoundRect(
                    tint,
                    p(3.5f, 4f),
                    Size(17f * u, 6.5f * u),
                    androidx.compose.ui.geometry.CornerRadius(1.2f * u),
                    style = stroke,
                )
                drawRoundRect(
                    tint,
                    p(3.5f, 13.5f),
                    Size(17f * u, 6.5f * u),
                    androidx.compose.ui.geometry.CornerRadius(1.2f * u),
                    style = stroke,
                )
                drawCircle(tint, 1f * u, p(7f, 7.25f))
                drawCircle(tint, 1f * u, p(7f, 16.75f))
            }
            SettingsGlyph.Refresh -> {
                drawArc(
                    color = tint,
                    startAngle = -55f,
                    sweepAngle = 285f,
                    useCenter = false,
                    topLeft = p(4f, 4f),
                    size = Size(16f * u, 16f * u),
                    style = stroke,
                )
                drawLine(tint, p(16.5f, 2.5f), p(18.8f, 6.2f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(18.8f, 6.2f), p(14.6f, 7.1f), stroke.width, StrokeCap.Round)
            }
            SettingsGlyph.Edit -> {
                drawLine(tint, p(4f, 20f), p(5.2f, 15.5f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(5.2f, 15.5f), p(16.8f, 3.8f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(16.8f, 3.8f), p(20.2f, 7.2f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(20.2f, 7.2f), p(8.7f, 18.8f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(8.7f, 18.8f), p(4f, 20f), stroke.width, StrokeCap.Round)
            }
            SettingsGlyph.Delete -> {
                drawLine(tint, p(4f, 7f), p(20f, 7f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(9f, 4f), p(15f, 4f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(6f, 7f), p(7f, 20f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(18f, 7f), p(17f, 20f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(7f, 20f), p(17f, 20f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(10f, 11f), p(10f, 16f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(14f, 11f), p(14f, 16f), stroke.width, StrokeCap.Round)
            }
            SettingsGlyph.Add -> {
                drawLine(tint, p(12f, 5f), p(12f, 19f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(5f, 12f), p(19f, 12f), stroke.width, StrokeCap.Round)
            }
            SettingsGlyph.Bell -> {
                drawArc(
                    color = tint,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = p(6f, 4f),
                    size = Size(12f * u, 12f * u),
                    style = stroke,
                )
                drawLine(tint, p(6f, 10f), p(6f, 17f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(18f, 10f), p(18f, 17f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(4f, 17f), p(20f, 17f), stroke.width, StrokeCap.Round)
                drawCircle(tint, 1.2f * u, p(12f, 20f), style = stroke)
            }
            SettingsGlyph.Pulse -> {
                val heart = Path().apply {
                    moveTo(12f * u, 20f * u)
                    cubicTo(3f * u, 14.5f * u, 3.2f * u, 7f * u, 7.8f * u, 5.5f * u)
                    cubicTo(10f * u, 4.8f * u, 11.5f * u, 6.2f * u, 12f * u, 7.5f * u)
                    cubicTo(12.5f * u, 6.2f * u, 14f * u, 4.8f * u, 16.2f * u, 5.5f * u)
                    cubicTo(20.8f * u, 7f * u, 21f * u, 14.5f * u, 12f * u, 20f * u)
                    close()
                }
                drawPath(heart, tint, style = stroke)
                drawLine(tint, p(6f, 12f), p(9f, 12f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(9f, 12f), p(10.5f, 9f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(10.5f, 9f), p(13f, 15f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(13f, 15f), p(14.5f, 12f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(14.5f, 12f), p(18f, 12f), stroke.width, StrokeCap.Round)
            }
            SettingsGlyph.Check -> {
                drawLine(tint, p(5f, 12.5f), p(10f, 17.5f), stroke.width, StrokeCap.Round)
                drawLine(tint, p(10f, 17.5f), p(19f, 6.5f), stroke.width, StrokeCap.Round)
            }
            SettingsGlyph.Link -> {
                val radius = androidx.compose.ui.geometry.CornerRadius(3f * u)
                drawRoundRect(
                    tint,
                    p(5.5f, 2.5f),
                    Size(7f * u, 11f * u),
                    radius,
                    style = stroke,
                )
                drawRoundRect(
                    tint,
                    p(11.5f, 10.5f),
                    Size(7f * u, 11f * u),
                    radius,
                    style = stroke,
                )
            }
            SettingsGlyph.Info -> {
                drawCircle(tint, 9f * u, p(12f, 12f), style = stroke)
                drawLine(tint, p(12f, 11f), p(12f, 16.5f), stroke.width, StrokeCap.Round)
                drawCircle(tint, 1.1f * u, p(12f, 7.5f))
            }
        }
    }
}

private fun verifiedText(instant: Instant): String {
    val utc = instant.toString()
    val utcMinute = utc.substring(11, 13).toInt() * 60 + utc.substring(14, 16).toInt()
    val offset = localMinuteOfDay(instant) - utcMinute
    val local = Instant.fromEpochMilliseconds(
        instant.toEpochMilliseconds() + offset * 60_000L,
    )
    return local.toString().removeSuffix("Z").substringBefore('.').replace('T', ' ')
}

@FormFactorPreviews
@Composable
private fun SettingsContentPreview() {
    ProxmieTheme {
        SettingsContent(
            state = AppearancePreferences.Default,
            saved = null,
            removal = ConnectionRemovalState(),
            failure = null,
            busy = false,
            connected = false,
            verification = null,
            backupNote = null,
            onReconnect = {},
            onVerifyBackup = {},
            onRemove = {},
            onMode = {},
            onAccent = {},
            onSurface = {},
            onHomeStyle = {},
            onContrast = {},
            onGlass = {},
            onEditServer = {},
            onDisconnect = {},
            onAlertPreferences = {},
            onObserverSetup = {},
            onLicences = {},
        )
    }
}
