package com.prady.proxmie.presentation.screens.about

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.prady.proxmie.domain.about.AppBuild
import com.prady.proxmie.domain.about.LicenceCatalog
import com.prady.proxmie.domain.about.LicenceEntry
import com.prady.proxmie.domain.about.currentAppBuild
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.theme.ProxmieTheme

/**
 * The licence browser, matching Flutter's LicensePage: the application header
 * and its version, then one row per package. Flutter's `showLicensePage` opens
 * the package notice as a dialog over this page, so that is what we do here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicenceScreen(
    onBack: () -> Unit,
    build: AppBuild = currentAppBuild,
) {
    var selected by remember { mutableStateOf<LicenceEntry?>(null) }
    PushedPage(
        title = "Licenses",
        onBack = onBack,
        showBack = false,
        titleLeading = {
            TextButton(
                onClick = onBack,
                contentPadding = PaddingValues(horizontal = 0.dp),
            ) { Text("←", style = MaterialTheme.typography.titleLarge) }
        },
    ) { padding ->
        LicenceList(
            build = build,
            onOpenLicence = { id -> selected = LicenceCatalog.byId(id) },
            modifier = Modifier.padding(padding),
        )
    }
    selected?.let { entry ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(entry.title) },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                ) {
                    LicenceDetailContent(entry = entry)
                }
            },
            confirmButton = {
                TextButton(onClick = { selected = null }) { Text("Close") }
            },
        )
    }
}

@Composable
fun LicenceList(
    build: AppBuild,
    onOpenLicence: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Card(
            modifier = Modifier.widthIn(max = 612.dp).fillMaxWidth().fillMaxHeight(),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        ) {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { ApplicationHeader(build) }
                item {
                    Text(
                        "Open-source licenses",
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
    }
}

@Composable
private fun ApplicationHeader(build: AppBuild) {
    Column(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "Proxmie",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            "Powered by Compose Multiplatform",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LicenceNoticeRow(entry: LicenceEntry, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            entry.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            "1 license.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun LicenceDetailContent(entry: LicenceEntry, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth(),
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
