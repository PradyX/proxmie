package com.prady.proxmie.presentation.screens.about

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.prady.proxmie.domain.about.AppBuild
import com.prady.proxmie.domain.about.LicenceCatalog
import com.prady.proxmie.domain.about.LicenceEntry
import com.prady.proxmie.domain.about.currentAppBuild
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.theme.ProxmieMark
import com.prady.proxmie.presentation.theme.ProxmieTheme

/**
 * The licence browser, matching Flutter's LicensePage: the application header
 * and its version, then one row per package. The full notice is a pushed
 * detail screen, just as Flutter opens a package's licence page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicenceScreen(
    onBack: () -> Unit,
    onOpenLicence: (String) -> Unit,
    build: AppBuild = currentAppBuild,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Licences") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        LicenceList(
            build = build,
            onOpenLicence = onOpenLicence,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun LicenceList(
    build: AppBuild,
    onOpenLicence: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { ApplicationHeader(build) }
        item {
            Text(
                "Open-source licences",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        items(LicenceCatalog.entries, key = { it.id }) { entry ->
            LicenceNoticeRow(entry = entry, onClick = { onOpenLicence(entry.id) })
        }
    }
}

@Composable
private fun ApplicationHeader(build: AppBuild) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ProxmieMark(size = 56.dp)
            Text(
                "Proxmie",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(build.versionLine, style = MaterialTheme.typography.bodyLarge)
            Text(
                build.packageVersionLine,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text("Built with Compose Multiplatform", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "Your Proxmox companion. A calmer way to stay close to your lab.",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Text(
                "Your server connection and token stay in secure storage on this device. " +
                    "No hosted account is needed.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun LicenceNoticeRow(entry: LicenceEntry, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(entry.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    entry.terms,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "1 licence",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                "View",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicenceDetailScreen(id: String, onBack: () -> Unit) {
    val entry = LicenceCatalog.byId(id)
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(entry?.title ?: "Licence")
                        if (entry != null) {
                            Text("1 licence", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        if (entry == null) {
            Box(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("This licence is not available.")
            }
        } else {
            LicenceDetailContent(entry = entry, modifier = Modifier.padding(padding))
        }
    }
}

@Composable
fun LicenceDetailContent(entry: LicenceEntry, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(entry.terms, style = MaterialTheme.typography.titleMedium)
        entry.source?.let { source ->
            Text(
                "Source: $source",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            "Licence text",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
        SelectionContainer {
            Text(entry.body, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@FormFactorPreviews
@Composable
private fun LicenceListPreview() {
    ProxmieTheme {
        LicenceList(build = currentAppBuild, onOpenLicence = {})
    }
}

@FormFactorPreviews
@Composable
private fun LicenceDetailPreview() {
    ProxmieTheme {
        LicenceDetailContent(entry = LicenceCatalog.entries.first())
    }
}
