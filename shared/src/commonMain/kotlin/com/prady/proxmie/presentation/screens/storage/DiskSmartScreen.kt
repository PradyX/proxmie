package com.prady.proxmie.presentation.screens.storage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.storage.SmartAttribute
import com.prady.proxmie.domain.storage.SmartHealth
import com.prady.proxmie.domain.storage.SmartReport
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.viewmodel.koinViewModel

/**
 * SMART: a storage is not a disk, so this screen lists the node's physical
 * devices and reads one device at a time. A failed read keeps the failure
 * beside the picker; it never turns into an empty or healthy-looking report.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiskSmartScreen(
    node: String,
    storage: String,
    onBack: () -> Unit,
    viewModel: DiskSmartViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(node) { viewModel.loadDisks(node) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SMART") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    TextButton(onClick = { viewModel.loadDisks(node, force = true) }) {
                        Text("Refresh")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "The disks behind $storage.",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "One device at a time on $node · read-only",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Which disk?", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "$storage is a storage, not a disk: one mount can span several devices. Proxmox reads SMART on $node itself, one device per request.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    state.disksLoading.takeIf { it }?.let {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    state.disksFailure?.let { message ->
                        Text(message, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { viewModel.loadDisks(node, force = true) }) {
                            Text("Try again")
                        }
                    }
                    val disks = state.disks
                    if (disks != null && disks.isEmpty()) {
                        Text(
                            "The node reported no physical disks. Virtual machines or LXCs on this host do not appear here.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (!disks.isNullOrEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(disks, key = { it.device }) { disk ->
                                FilterChip(
                                    selected = state.selected == disk.device,
                                    onClick = { viewModel.select(disk.device) },
                                    label = { Text(disk.label) },
                                )
                            }
                        }
                        Text(
                            "Devices come from the node's own list. Choosing one reads that disk's SMART now.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            state.selected?.let { device ->
                SmartReportCard(
                    device = device,
                    report = state.report,
                    loading = state.reportLoading,
                    failure = state.reportFailure,
                    onRetry = viewModel::retry,
                )
            }
        }
    }
}

@Composable
private fun SmartReportCard(
    device: String,
    report: SmartReport?,
    loading: Boolean,
    failure: String?,
    onRetry: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (report?.health == SmartHealth.failing) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("SMART for $device", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when (report?.health) {
                        SmartHealth.passed -> "Health reported as passed"
                        SmartHealth.failing -> "Health reported as failed"
                        else -> "Health not reported"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = when (report?.health) {
                        SmartHealth.failing -> MaterialTheme.colorScheme.error
                        SmartHealth.passed -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            report?.type?.let { Text("Type $it", style = MaterialTheme.typography.bodySmall) }
            report?.checkedAt?.let {
                Text(
                    "Read ${it.toString().substringBefore('.').removeSuffix("Z").replace('T', ' ')} UTC",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            failure?.let { message ->
                Text(message, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onRetry) { Text("Try again") }
            }
            if (report == null && !loading && failure == null) {
                Text("SMART has not been read for this device yet.", style = MaterialTheme.typography.bodyMedium)
            }
            report?.let {
                if (it.attributes.isEmpty()) {
                    Text(
                        "The drive reported its health but no readable attributes.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    HorizontalDivider()
                    Text("Attributes", style = MaterialTheme.typography.titleSmall)
                    it.attributes.forEach { attribute -> SmartAttributeRow(attribute) }
                }
            }
        }
    }
}

@Composable
private fun SmartAttributeRow(attribute: SmartAttribute) {
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(attribute.name, style = MaterialTheme.typography.bodySmall)
            Text(attribute.id.toString(), style = MaterialTheme.typography.labelSmall)
        }
        Text(
            "Value ${attribute.value ?: "Unavailable"} · Worst ${attribute.worst ?: "Unavailable"} · " +
                "Threshold ${attribute.threshold ?: "Unavailable"} · Raw ${attribute.raw ?: "Unavailable"}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@FormFactorPreviews
@Composable
private fun DiskSmartPreview() {
    ProxmieTheme {
        SmartReportCard(
            device = "/dev/sda",
            report = null,
            loading = false,
            failure = null,
            onRetry = {},
        )
    }
}
