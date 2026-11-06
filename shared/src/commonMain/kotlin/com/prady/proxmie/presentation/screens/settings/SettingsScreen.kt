package com.prady.proxmie.presentation.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.domain.appearance.Accent
import com.prady.proxmie.domain.appearance.AppearancePreferences
import com.prady.proxmie.domain.appearance.HomeStyle
import com.prady.proxmie.domain.appearance.SurfaceStyle
import com.prady.proxmie.domain.appearance.ThemeMode
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.theme.ProxmieTheme
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * Settings, 1:1 with Flutter's companion settings: the saved server card, the
 * appearance record, the notification entry and the About copy. Appearance
 * writes through one repository so the app theme and this preview never drift.
 */
@Composable
fun SettingsScreen(
    onEditServer: () -> Unit,
    onDisconnect: () -> Unit,
    onNotifications: () -> Unit,
    onAlertPreferences: () -> Unit,
    onObserverSetup: () -> Unit,
    onServices: () -> Unit,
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
        onTextScale = viewModel::setTextScale,
        onEditServer = onEditServer,
        onDisconnect = onDisconnect,
        onNotifications = onNotifications,
        onAlertPreferences = onAlertPreferences,
        onObserverSetup = onObserverSetup,
        onServices = onServices,
        onLicences = onLicences,
    )
}

@Composable
fun SettingsContent(
    state: AppearancePreferences,
    saved: SavedConnection?,
    removal: ConnectionRemovalState,
    failure: String?,
    busy: Boolean,
    connected: Boolean,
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
    onTextScale: (Float) -> Unit,
    onEditServer: () -> Unit,
    onDisconnect: () -> Unit,
    onNotifications: () -> Unit,
    onAlertPreferences: () -> Unit,
    onObserverSetup: () -> Unit,
    onServices: () -> Unit,
    onLicences: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmRemove by remember { mutableStateOf(false) }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "Make yourself at home.",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "A few preferences for your companion.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Server", style = MaterialTheme.typography.titleMedium)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (saved == null) {
                    Text(
                        "One Proxmox server can be saved on this device, with an optional local backup address.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = onEditServer) { Text("Add a server") }
                } else {
                    Text(saved.name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        saved.primary.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    saved.localBackup?.let { backup ->
                        Text(
                            "Local backup · ${backup.url}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            if (saved.backupVerified) {
                                "Backup certificate matches the primary. It can be tried once on a network failure."
                            } else {
                                "Backup unverified. Automatic fallback is off."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    backupNote?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Button(onClick = onReconnect, enabled = !busy) {
                            Text(if (connected) "Check connection" else "Reconnect")
                        }
                        OutlinedButton(onClick = onEditServer, enabled = !busy) {
                            Text("Edit server")
                        }
                        if (saved.localBackup != null && !saved.backupVerified) {
                            OutlinedButton(onClick = onVerifyBackup, enabled = !busy) {
                                Text("Verify local backup")
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onDisconnect, enabled = !busy) { Text("Disconnect") }
                        TextButton(
                            onClick = { confirmRemove = true },
                            enabled = !removal.removing && !busy,
                        ) {
                            Text(
                                if (removal.removing) "Removing…" else "Remove connection",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    (failure ?: removal.error)?.let { message ->
                        Text(
                            message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Appearance", style = MaterialTheme.typography.titleMedium)
                Text("Theme", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.mode == mode,
                            onClick = { onMode(mode) },
                            label = { Text(mode.name.replaceFirstChar { it.uppercase() }) },
                        )
                    }
                }
                Text("Surface", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SurfaceStyle.entries.forEach { surface ->
                        FilterChip(
                            selected = state.surface == surface,
                            onClick = { onSurface(surface) },
                            label = { Text(surface.name.replaceFirstChar { it.uppercase() }) },
                        )
                    }
                }
                Text("Home style", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HomeStyle.entries.forEach { style ->
                        FilterChip(
                            selected = state.homeStyle == style,
                            onClick = { onHomeStyle(style) },
                            label = {
                                Text(if (style == HomeStyle.bento) "Bento" else "Rack")
                            },
                        )
                    }
                }
                Text(
                    "Bento is a soft editorial grid; Rack is a graphite instrument panel. " +
                        "Both follow light/dark, your accent and the surface setting.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Accent · ${state.accent.label} (${AppearancePreferences.Count} colours)",
                    style = MaterialTheme.typography.titleMedium,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(Accent.entries, key = { it.storageId }) { accent ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                Modifier.size(48.dp).clip(CircleShape)
                                    .background(accent.seed)
                                    .clickable { onAccent(accent) },
                            )
                            Text(
                                accent.label,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Contrast · ${state.contrast.oneDecimal()}", style = MaterialTheme.typography.titleMedium)
                Slider(
                    value = state.contrast,
                    onValueChange = onContrast,
                    valueRange = AppearancePreferences.MinContrast..AppearancePreferences.MaxContrast,
                    steps = 9,
                )
                Text(
                    "Glass opacity · ${(state.glassOpacity * 100).toInt()}%",
                    style = MaterialTheme.typography.titleMedium,
                )
                Slider(
                    value = state.glassOpacity,
                    onValueChange = onGlass,
                    valueRange = AppearancePreferences.MinGlassOpacity..AppearancePreferences.MaxGlassOpacity,
                    steps = 9,
                )
                Text(
                    "Text size · ${(state.textScale * 100).toInt()}%",
                    style = MaterialTheme.typography.titleMedium,
                )
                Slider(
                    value = state.textScale,
                    onValueChange = onTextScale,
                    valueRange = 1f..AppearancePreferences.MaxTextScale,
                    steps = 9,
                )
                Text(
                    "Text scales to 200%. Touch targets stay at least 48dp.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Continuous monitoring", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Run your own observer to watch backups while this app is closed. " +
                        "Events go to your own ntfy or Gotify — nothing through a Proxmie service.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(onClick = onObserverSetup) { Text("Observer setup & status") }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Your services", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Saved links open exactly where you point them. Discovery reads guest IPs " +
                        "through your server connection.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(onClick = onServices) { Text("Manage services") }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Notifications", style = MaterialTheme.typography.titleMedium)
                Text(
                    "History, category preferences and quiet hours for your saved server.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onAlertPreferences) { Text("Alert preferences") }
                    TextButton(onClick = onNotifications) { Text("View history") }
                }
            }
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

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("About Proxmie", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Your Proxmox companion. A calmer way to stay close to your lab.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Your server connection and token stay in secure storage on this device. No hosted account is needed.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = onLicences) { Text("Open-source licences") }
            }
        }
    }
}

/** One decimal without JVM-only `String.format`, so iOS keeps compiling. */
private fun Float.oneDecimal(): String {
    val rounded = (this * 10).toInt() / 10f
    val whole = rounded.toInt()
    val tenth = ((rounded - whole) * 10).toInt()
    return "$whole.$tenth"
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
            onTextScale = {},
            onEditServer = {},
            onDisconnect = {},
            onNotifications = {},
            onAlertPreferences = {},
            onObserverSetup = {},
            onServices = {},
            onLicences = {},
        )
    }
}
