package com.prady.proxmie.presentation.screens.notifications

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.notifications.AlertDeliveryController
import com.prady.proxmie.data.notifications.AlertDeliveryState
import com.prady.proxmie.data.notifications.lastCheckFor
import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.inventory.InventoryReadCoordinator
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.notifications.AlertDeliveryPreferences
import com.prady.proxmie.domain.notifications.HealthPolicy
import com.prady.proxmie.domain.notifications.resultLabel
import com.prady.proxmie.domain.notifications.NotificationCategory
import com.prady.proxmie.domain.notifications.NotificationPreferences
import com.prady.proxmie.domain.notifications.NotificationSeverity
import com.prady.proxmie.domain.companion.shortLabel
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.launch
import kotlin.time.Instant

/**
 * Per-connection alert choices. This is the local half of Flutter's
 * notification preferences: categories, severity, health thresholds, breaks,
 * quiet hours and retention are stored and evaluated by the app-wide monitor.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationPreferencesScreen(
    onBack: () -> Unit,
    viewModel: NotificationPreferencesViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
    deliveryController: AlertDeliveryController = koinInject(),
    inventory: InventoryReadCoordinator = koinInject(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val delivery by deliveryController.state.collectAsStateWithLifecycle()
    val connection by live.state.collectAsStateWithLifecycle()
    val latest by inventory.latest.collectAsStateWithLifecycle()
    val guests = latest?.inventory
        ?.takeIf { it.connectionId == connection.saved?.id }
        ?.guests
        ?.filter { !it.template }
        .orEmpty()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(connection.saved) { viewModel.bind(connection.saved) }

    Box(Modifier.fillMaxSize()) {
        PushedPage(title = "Alert preferences", onBack = onBack) { padding ->
            NotificationPreferencesContent(
                state = state,
                delivery = delivery,
                guests = guests,
                onUpdate = viewModel::update,
                onSystemAlerts = { enabled -> scope.launch { deliveryController.setEnabled(enabled) } },
                onBackgroundMonitoring = { enabled ->
                    scope.launch { deliveryController.setBackgroundEnabled(enabled) }
                },
                onBackgroundInterval = { minutes ->
                    scope.launch { deliveryController.setBackgroundInterval(minutes) }
                },
                onPreview = { scope.launch { deliveryController.preview() } },
                onRefreshPermission = { scope.launch { deliveryController.refreshPermission() } },
                onOpenSettings = { scope.launch { deliveryController.openSettings() } },
                onRefreshCheckStatus = { scope.launch { deliveryController.refreshCheckStatus() } },
                onCheckNow = {
                    scope.launch {
                        deliveryController.checkNow()
                        snackbarHostState.showSnackbar(
                            deliveryController.state.value.problem
                                ?: "Background check requested. Android will run it when " +
                                "network access is available; refresh the status to see the result.",
                        )
                    }
                },
                modifier = Modifier.padding(padding),
            )
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
fun NotificationPreferencesContent(
    state: NotificationPreferencesUiState,
    delivery: AlertDeliveryState = AlertDeliveryState(),
    guests: List<LiveGuest> = emptyList(),
    onUpdate: (NotificationPreferences) -> Unit,
    onSystemAlerts: (Boolean) -> Unit = {},
    onBackgroundMonitoring: (Boolean) -> Unit = {},
    onBackgroundInterval: (Int) -> Unit = {},
    onPreview: () -> Unit = {},
    onRefreshPermission: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onRefreshCheckStatus: () -> Unit = {},
    onCheckNow: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val saved = state.saved
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "A quieter companion.",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "Keep the history. Choose what deserves an alert.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (saved == null) {
            PreferencesCard("Connect your server first") {
                Text(
                    "Alert preferences belong to the saved server on this device.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            return@Column
        }

        if (state.loading) {
            PreferencesCard("Preferences for ${saved.name}") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Spacer(Modifier.width(12.dp))
                    Text("Reading this server's preferences…", style = MaterialTheme.typography.bodyMedium)
                }
            }
            return@Column
        }

        if (!state.ready) {
            PreferencesCard("Preferences for ${saved.name}") {
                Text(
                    state.problem ?: "The preferences could not be read from this device.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            return@Column
        }

        PreferencesCard("Preferences for ${saved.name}") {
            Text(
                "Saved on this device. Alerts are evaluated by the app-wide monitor " +
                    "using the rules below. System delivery is a separate opt-in and " +
                    "never replays existing history. Operation receipts remain separate " +
                    "in History.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.problem?.let { problem ->
                Text(
                    problem,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        SystemAlertDeliveryCard(
            saved = saved,
            delivery = delivery,
            onSystemAlerts = onSystemAlerts,
            onBackgroundMonitoring = onBackgroundMonitoring,
            onBackgroundInterval = onBackgroundInterval,
            onPreview = onPreview,
            onRefreshPermission = onRefreshPermission,
            onOpenSettings = onOpenSettings,
            onRefreshCheckStatus = onRefreshCheckStatus,
            onCheckNow = onCheckNow,
        )

        val preferences = state.preferences
        val now = remember { nowInstant() }

        PreferencesCard("Categories and severity") {
            NotificationCategory.entries.forEach { category ->
                PreferenceSwitch(
                    title = category.label,
                    subtitle = "Keep history even when alerts are muted.",
                    checked = category !in preferences.mutedCategories,
                    onCheckedChange = { enabled ->
                        onUpdate(
                            preferences.copy(
                                mutedCategories = if (enabled) {
                                    preferences.mutedCategories - category
                                } else {
                                    preferences.mutedCategories + category
                                },
                            ),
                        )
                    },
                )
            }
            Spacer(Modifier.height(4.dp))
            PreferenceSwitch(
                title = "Backup results",
                subtitle = "Allow successful backup task results through the severity floor.",
                checked = preferences.backupResults,
                onCheckedChange = { onUpdate(preferences.copy(backupResults = it)) },
            )
            Spacer(Modifier.height(8.dp))
            Text("Minimum alert severity", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NotificationSeverity.entries.forEach { severity ->
                    FilterChip(
                        selected = preferences.minimumSeverity == severity,
                        onClick = { onUpdate(preferences.copy(minimumSeverity = severity)) },
                        label = { Text(severity.label) },
                    )
                }
            }
        }

        PreferencesCard("Backup and health monitoring") {
            Text(
                "Opt-in thresholds are evaluated against fresh cluster reads. Storage " +
                    "availability and pressure, VM/LXC state changes and backup-age " +
                    "expectations only describe what a fresh read observed. Missing or " +
                    "stale data is unknown, never a recovery.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PreferenceSwitch(
                title = "Alert on storage pressure",
                subtitle = "Warn when a visible storage mount crosses the selected usage.",
                checked = preferences.health.storagePressure,
                onCheckedChange = {
                    onUpdate(
                        preferences.copy(
                            health = preferences.health.copy(storagePressure = it),
                        ),
                    )
                },
            )
            if (preferences.health.storagePressure) {
                ChoiceRow(
                    label = "Storage used",
                    options = HealthPolicy.PercentOptions,
                    selected = preferences.health.storagePercent,
                    labelFor = { "$it%" },
                    onSelect = {
                        onUpdate(preferences.copy(health = preferences.health.copy(storagePercent = it)))
                    },
                )
            }
            PreferenceSwitch(
                title = "Alert on CPU and memory pressure",
                subtitle = "Use available metrics from online nodes and running VMs/LXCs.",
                checked = preferences.health.resourcePressure,
                onCheckedChange = {
                    onUpdate(
                        preferences.copy(
                            health = preferences.health.copy(resourcePressure = it),
                        ),
                    )
                },
            )
            if (preferences.health.resourcePressure) {
                ChoiceRow(
                    label = "CPU used",
                    options = HealthPolicy.PercentOptions,
                    selected = preferences.health.cpuPercent,
                    labelFor = { "$it%" },
                    onSelect = {
                        onUpdate(preferences.copy(health = preferences.health.copy(cpuPercent = it)))
                    },
                )
                ChoiceRow(
                    label = "Memory used",
                    options = HealthPolicy.PercentOptions,
                    selected = preferences.health.memoryPercent,
                    labelFor = { "$it%" },
                    onSelect = {
                        onUpdate(preferences.copy(health = preferences.health.copy(memoryPercent = it)))
                    },
                )
            }
            ChoiceRow(
                label = "Consecutive fresh observations",
                options = HealthPolicy.SampleOptions,
                selected = preferences.health.samples,
                labelFor = { "$it reads" },
                onSelect = {
                    onUpdate(preferences.copy(health = preferences.health.copy(samples = it)))
                },
            )
            ChoiceRow(
                label = "Repeat alert cooldown",
                options = HealthPolicy.CooldownOptions,
                selected = preferences.health.cooldownMinutes,
                labelFor = { "$it min" },
                onSelect = {
                    onUpdate(preferences.copy(health = preferences.health.copy(cooldownMinutes = it)))
                },
            )
            Text(
                "Pressure recovers below 10 percentage points under the threshold. Missing or " +
                    "stale metrics cannot report recovery.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(8.dp))
            Text("VM/LXC state changes", style = MaterialTheme.typography.titleSmall)
            Text(
                "Choose the VMs/LXCs whose running/stopped changes you want to observe. " +
                    "No cause is inferred.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (guests.isEmpty()) {
                Text(
                    "Open Home and refresh to select visible VMs/LXCs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                guests.forEach { guest ->
                    PreferenceSwitch(
                        title = "${guest.kind.shortLabel} ${guest.id} · ${guest.name}",
                        subtitle = if (guest.status.name == "running") {
                            "Running on ${guest.node}"
                        } else {
                            "${guest.status.name.replaceFirstChar { it.uppercase() }} on ${guest.node}"
                        },
                        checked = guest.routeId in preferences.health.stateGuests,
                        onCheckedChange = { enabled ->
                            val next = if (enabled) {
                                preferences.health.stateGuests + guest.routeId
                            } else {
                                preferences.health.stateGuests - guest.routeId
                            }
                            if (next.size <= HealthPolicy.MaxGuests) {
                                onUpdate(
                                    preferences.copy(
                                        health = preferences.health.copy(stateGuests = next),
                                    ),
                                )
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Text("Backup-age expectations", style = MaterialTheme.typography.titleSmall)
            Text(
                "Select protected VMs/LXCs and an expected interval. Guidance uses " +
                    "successful tasks naming a guest ID. Multi-VM jobs, limited " +
                    "permissions, missing result times or incomplete archives leave " +
                    "coverage unknown. Success does not prove restorability.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ChoiceRow(
                label = "Expected successful task interval",
                options = HealthPolicy.BackupAgeOptions,
                selected = preferences.health.backupAgeDays,
                labelFor = { days -> "$days ${if (days == 1) "day" else "days"}" },
                onSelect = {
                    onUpdate(preferences.copy(health = preferences.health.copy(backupAgeDays = it)))
                },
            )
            if (guests.isEmpty()) {
                Text(
                    "Open Home and refresh to select visible VMs/LXCs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                guests.forEach { guest ->
                    PreferenceSwitch(
                        title = "${guest.kind.shortLabel} ${guest.id} · ${guest.name}",
                        subtitle = "Expect a successful task naming this guest.",
                        checked = guest.routeId in preferences.health.protectedGuests,
                        onCheckedChange = { enabled ->
                            val next = if (enabled) {
                                preferences.health.protectedGuests + guest.routeId
                            } else {
                                preferences.health.protectedGuests - guest.routeId
                            }
                            if (next.size <= HealthPolicy.MaxGuests) {
                                onUpdate(
                                    preferences.copy(
                                        health = preferences.health.copy(protectedGuests = next),
                                    ),
                                )
                            }
                        },
                    )
                }
            }
            if (
                preferences.health.stateGuests.isNotEmpty() ||
                preferences.health.protectedGuests.isNotEmpty()
            ) {
                TextButton(
                    onClick = {
                        onUpdate(
                            preferences.copy(
                                health = preferences.health.copy(
                                    stateGuests = emptySet(),
                                    protectedGuests = emptySet(),
                                ),
                            ),
                        )
                    },
                ) { Text("Clear VM/LXC selections") }
            }
        }

        PreferencesCard("Take a break") {
            val snoozed = preferences.snoozedUntil?.takeIf { it > now }
            Text(
                snoozed?.let { "Snoozed until ${utcClockLabel(it)}." } ?: "Alerts are not snoozed.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onUpdate(preferences.copy(snoozedUntil = nowInstant() + 15.minutes)) },
                ) { Text("Snooze 15 minutes") }
                OutlinedButton(
                    onClick = { onUpdate(preferences.copy(snoozedUntil = nowInstant() + 1.hours)) },
                ) { Text("Snooze 1 hour") }
            }
            TextButton(
                onClick = { onUpdate(preferences.copy(snoozedUntil = null)) },
                enabled = preferences.snoozedUntil != null,
            ) { Text("End snooze") }

            Spacer(Modifier.height(12.dp))
            val maintenance = preferences.maintenanceUntil?.takeIf { it > now }
            Text(
                maintenance?.let { "Maintenance until ${utcClockLabel(it)}." }
                    ?: "No maintenance window.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        onUpdate(preferences.copy(maintenanceUntil = nowInstant() + 1.hours))
                    },
                ) { Text("Maintenance for 1 hour") }
            }
            TextButton(
                onClick = { onUpdate(preferences.copy(maintenanceUntil = null)) },
                enabled = preferences.maintenanceUntil != null,
            ) { Text("End maintenance") }
        }

        var editingStart by remember { mutableStateOf<Boolean?>(null) }

        PreferencesCard("Quiet hours") {
            PreferenceSwitch(
                title = "Use quiet hours",
                subtitle = "Use this device's local time, including overnight ranges.",
                checked = preferences.quietHours,
                onCheckedChange = { onUpdate(preferences.copy(quietHours = it)) },
            )
            if (preferences.quietHours) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { editingStart = true }) {
                        Text("From ${clockLabel(preferences.quietStartMinutes)}")
                    }
                    OutlinedButton(onClick = { editingStart = false }) {
                        Text("Until ${clockLabel(preferences.quietEndMinutes)}")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            PreferenceSwitch(
                title = "Let critical alerts interrupt breaks",
                subtitle = "Bypass snooze, maintenance and quiet hours. Muted categories still stay muted.",
                checked = preferences.criticalBypass,
                onCheckedChange = { onUpdate(preferences.copy(criticalBypass = it)) },
            )
        }

        editingStart?.let { start ->
            val current = if (start) preferences.quietStartMinutes else preferences.quietEndMinutes
            val other = if (start) preferences.quietEndMinutes else preferences.quietStartMinutes
            TimeEntryDialog(
                title = if (start) "Quiet hours start" else "Quiet hours end",
                initialMinutes = current,
                disallowedMinutes = other,
                onDismiss = { editingStart = null },
                onSet = { selected ->
                    onUpdate(
                        if (start) {
                            preferences.copy(quietStartMinutes = selected)
                        } else {
                            preferences.copy(quietEndMinutes = selected)
                        },
                    )
                    editingStart = null
                },
            )
        }

        PreferencesCard("History retention") {
            Text(
                "Keep up to 200 alert events on this device. Resolved alerts older than " +
                    "this window are removed; active conditions stay visible. Power-operation " +
                    "receipts remain separate and are not removed by this setting.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NotificationPreferences.RetentionOptions.forEach { days ->
                    FilterChip(
                        selected = preferences.retentionDays == days,
                        onClick = { onUpdate(preferences.copy(retentionDays = days)) },
                        label = { Text("$days days") },
                    )
                }
            }
        }
    }
}

@Composable
private fun SystemAlertDeliveryCard(
    saved: com.prady.proxmie.domain.connections.SavedConnection,
    delivery: AlertDeliveryState,
    onSystemAlerts: (Boolean) -> Unit,
    onBackgroundMonitoring: (Boolean) -> Unit,
    onBackgroundInterval: (Int) -> Unit,
    onPreview: () -> Unit,
    onRefreshPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onRefreshCheckStatus: () -> Unit,
    onCheckNow: () -> Unit,
) {
    val preferences = delivery.preferences
    val capabilities = delivery.capabilities
    PreferencesCard("System notifications") {
        Text(
            "Receive system alerts for new observed events. Enable background " +
                "monitoring below to check while the app is closed. Existing history " +
                "is not replayed; server names and resource details stay inside Proxmie.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Text("Server: ${saved.name}", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("System alerts", modifier = Modifier.weight(1f))
            Switch(
                checked = preferences.enabled,
                onCheckedChange = onSystemAlerts,
                enabled = delivery.ready &&
                    delivery.supported &&
                    (preferences.enabled || (!delivery.busy && saved.autoConnect)),
            )
        }
        Text(
            when {
                !delivery.supported -> "Unavailable on this platform."
                !delivery.ready -> "System alert settings are unavailable."
                delivery.busy -> "Saving your choice…"
                !preferences.enabled -> "Off. Your inbox still works."
                !delivery.permission ->
                    "Permission denied or disabled by the OS. Events stay in your inbox."
                else -> "On for new events. Background checks, quiet hours, severity " +
                    "and category rules determine when alerts arrive."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (!delivery.permission && preferences.enabled) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        delivery.problem?.let { problem ->
            Text(
                problem,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                onClick = onPreview,
                enabled = delivery.ready && delivery.supported && !delivery.busy,
            ) { Text("Send local preview") }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onRefreshPermission,
                    enabled = delivery.ready && delivery.supported,
                ) { Text("Check OS permission") }
                if (capabilities.periodicWorker && !delivery.permission) {
                    TextButton(onClick = onOpenSettings, enabled = delivery.ready) {
                        Text("Notification settings")
                    }
                }
            }
        }
        Text(
            "The preview asks for notification permission when needed. It sends a " +
                "local test only and does not contact Proxmox or turn monitoring on.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (capabilities.whileRunningMonitor) {
                    "Monitoring while Proxmie is running"
                } else {
                    "Background monitoring"
                },
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = preferences.backgroundEnabled,
                onCheckedChange = onBackgroundMonitoring,
                enabled = delivery.ready &&
                    capabilities.backgroundReads &&
                    !delivery.busy &&
                    (preferences.backgroundEnabled || saved.autoConnect),
            )
        }
        if (capabilities.backgroundReads && preferences.backgroundEnabled) {
            Spacer(Modifier.height(8.dp))
            Text("Check interval:", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AlertDeliveryPreferences.IntervalOptions.forEach { minutes ->
                    FilterChip(
                        selected = preferences.backgroundIntervalMinutes == minutes,
                        onClick = { onBackgroundInterval(minutes) },
                        enabled = !delivery.busy,
                        label = { Text("$minutes min") },
                    )
                }
            }
        }
        Text(
            backgroundStatus(saved, delivery),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (capabilities.periodicWorker) {
            Spacer(Modifier.height(8.dp))
            Text(
                when {
                    delivery.checkStatusError ->
                        "The last check status could not be read. Refresh the status to try again."
                    delivery.lastCheckFor(saved.id) != null -> {
                        val report = delivery.lastCheckFor(saved.id)!!
                        "Last background check: ${checkTimeLabel(report.checkedAt)} " +
                            "· ${report.outcome.resultLabel()}"
                    }
                    else -> "No background check has been recorded yet."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (delivery.checkStatusError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = onCheckNow,
                    enabled = delivery.ready &&
                        !delivery.busy &&
                        preferences.backgroundEnabled,
                ) { Text("Check now") }
                TextButton(onClick = onRefreshCheckStatus) {
                    Text("Refresh check status")
                }
            }
        }
        Text(
            when {
                !capabilities.backgroundReads ->
                    "Background monitoring is unavailable on this platform. Foreground " +
                        "monitoring and your inbox remain available."
                capabilities.periodicWorker ->
                    "Android schedules checks through WorkManager; battery limits affect " +
                        "timing. Open the app if sign-in needs a second factor."
                else ->
                    "Checks run only while Proxmie is running. Quitting the app stops " +
                        "checks. Open the app if sign-in needs a second factor."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun checkTimeLabel(instant: Instant): String =
    instant.toString().replace('T', ' ').removeSuffix("Z") + " UTC"

private fun backgroundStatus(
    saved: com.prady.proxmie.domain.connections.SavedConnection,
    delivery: AlertDeliveryState,
): String {
    val capabilities = delivery.capabilities
    if (!capabilities.backgroundReads) return "Status: Unavailable"
    if (!delivery.preferences.backgroundEnabled) return "Status: Off"
    if (!saved.autoConnect) return "Status: Sign-in needed"
    if (!delivery.permission && delivery.preferences.enabled) {
        return if (capabilities.periodicWorker) {
            "Monitoring enabled; Android notification permission is blocked."
        } else {
            "Monitoring enabled; system notification permission is blocked."
        }
    }
    if (capabilities.periodicWorker && !delivery.backgroundScheduled) {
        return "Status: Background scheduling needs attention. Try enabling monitoring again."
    }
    return if (capabilities.periodicWorker) {
        "Status: Scheduled by Android"
    } else {
        "Status: While Proxmie is running"
    }
}

@Composable
private fun PreferencesCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun PreferenceSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ChoiceRow(
    label: String,
    options: List<Int>,
    selected: Int,
    labelFor: (Int) -> String,
    onSelect: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                FilterChip(
                    selected = selected == option,
                    onClick = { onSelect(option) },
                    label = { Text(labelFor(option)) },
                )
            }
        }
    }
}

@Composable
private fun TimeEntryDialog(
    title: String,
    initialMinutes: Int,
    disallowedMinutes: Int,
    onDismiss: () -> Unit,
    onSet: (Int) -> Unit,
) {
    var hourText by remember(initialMinutes) {
        mutableStateOf((initialMinutes / 60).toString().padStart(2, '0'))
    }
    var minuteText by remember(initialMinutes) {
        mutableStateOf((initialMinutes % 60).toString().padStart(2, '0'))
    }
    val hour = hourText.toIntOrNull()
    val minute = minuteText.toIntOrNull()
    val parsed = if (
        hour != null && hour in 0..23 && minute != null && minute in 0..59
    ) {
        hour * 60 + minute
    } else {
        null
    }
    val valid = parsed != null && parsed != disallowedMinutes
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Use a 24-hour clock.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = hourText,
                        onValueChange = { value ->
                            if (value.length <= 2 && value.all(Char::isDigit)) hourText = value
                        },
                        label = { Text("Hour") },
                        singleLine = true,
                        modifier = Modifier.width(96.dp),
                    )
                    OutlinedTextField(
                        value = minuteText,
                        onValueChange = { value ->
                            if (value.length <= 2 && value.all(Char::isDigit)) minuteText = value
                        },
                        label = { Text("Minute") },
                        singleLine = true,
                        modifier = Modifier.width(96.dp),
                    )
                }
                if (hour != null && minute != null && parsed == disallowedMinutes) {
                    Text(
                        "Choose different start and end times.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (!valid) {
                    Text(
                        "Enter a time between 00:00 and 23:59.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { parsed?.let(onSet) },
                enabled = valid,
            ) { Text("Set") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

private fun clockLabel(minutes: Int): String {
    val safe = minutes.coerceIn(0, NotificationPreferences.LastMinuteOfDay)
    return "${(safe / 60).toString().padStart(2, '0')}:${(safe % 60).toString().padStart(2, '0')}"
}

/** Alerts are stored as instants; this build has no local-time formatter. */
private fun utcClockLabel(instant: Instant): String {
    val text = instant.toString()
    val time = text.substringAfter('T', "").take(5)
    return if (time.length == 5) "$time UTC" else "a later time"
}

@FormFactorPreviews
@Composable
private fun NotificationPreferencesContentPreview() {
    ProxmieTheme {
        NotificationPreferencesContent(
            state = NotificationPreferencesUiState(
                saved = SavedConnection(
                    id = "server-${"a".repeat(32)}",
                    name = "Home lab",
                    primary = ServerAddress.parse("https://192.168.1.10:8006"),
                    kind = AddressKind.other,
                    tokenId = "root@pam!proxmie",
                    primaryFingerprint = "b".repeat(64),
                ),
                ready = true,
            ),
            onUpdate = {},
        )
    }
}
