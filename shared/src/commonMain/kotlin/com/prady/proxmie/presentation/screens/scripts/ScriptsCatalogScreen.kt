package com.prady.proxmie.presentation.screens.scripts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.scripts.CommunityScript
import com.prady.proxmie.domain.scripts.InstallPlan
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.viewmodel.koinViewModel

/**
 * Scripts: the public Community Scripts catalog. A script can be staged to the
 * exact validated command, which the dialog shows and can copy. Proxmie never
 * runs it here — it needs a node shell, and pretending otherwise would hide
 * where the command is going.
 */
@Composable
fun ScriptsCatalogScreen(
    viewModel: ScriptsCatalogViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    ScriptsCatalogContent(
        state = state,
        onQuery = viewModel::setQuery,
        onCategory = viewModel::setCategory,
        onScript = { viewModel.stage(it.slug) },
        onRefresh = viewModel::refresh,
    )

    state.plan?.let { plan ->
        InstallPlanDialog(plan = plan, onDismiss = viewModel::dismissPlan)
    }
}

@Composable
fun ScriptsCatalogContent(
    state: ScriptsCatalogUiState,
    onQuery: (String) -> Unit,
    onCategory: (String?) -> Unit,
    onScript: (CommunityScript) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Community Scripts",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRefresh) { Text("Refresh") }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = state.query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Search scripts") },
            placeholder = { Text("Name, slug or description") },
        )
        val categories = state.catalog?.categories.orEmpty()
        if (categories.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(vertical = 8.dp),
            ) {
                item {
                    FilterChip(
                        selected = state.category == null,
                        onClick = { onCategory(null) },
                        label = { Text("All") },
                    )
                }
                items(categories, key = { it.id }) { category ->
                    FilterChip(
                        selected = state.category == category.id,
                        onClick = {
                            onCategory(if (state.category == category.id) null else category.id)
                        },
                        label = { Text(category.name) },
                    )
                }
            }
        } else {
            Spacer(Modifier.height(8.dp))
        }
        if (state.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        state.failure?.let { message ->
            Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("The catalog is not available", style = MaterialTheme.typography.titleSmall)
                    Text(message, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onRefresh) { Text("Try again") }
                }
            }
        }
        val catalog = state.catalog
        if (catalog == null && !state.loading) {
            Text(
                "The catalog has not been read yet.",
                style = MaterialTheme.typography.bodyMedium,
            )
            return@Column
        }
        if (catalog != null) {
            Text(
                "${state.visible.size} of ${catalog.scripts.size} scripts",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        if (state.visible.isEmpty()) {
            Text("No script matches this search.", style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        LazyColumn(Modifier.weight(1f)) {
            items(state.visible, key = { it.slug }) { script ->
                ScriptRow(script, onClick = { onScript(script) })
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun ScriptRow(script: CommunityScript, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp),
    ) {
        Text(script.name, style = MaterialTheme.typography.bodyLarge)
        Text(
            script.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (script.categories.isNotEmpty()) {
            Text(
                script.categories.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun InstallPlanDialog(plan: InstallPlan, onDismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(plan.script.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(plan.script.description, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Run this in the node's shell. Proxmie validates the source and builds the command; it does not execute it for you.",
                    style = MaterialTheme.typography.bodySmall,
                )
                SelectionContainer {
                    Text(
                        plan.command,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Text(
                    plan.sourceUrl,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    clipboard.setText(AnnotatedString(plan.command))
                    onDismiss()
                },
            ) { Text("Copy command") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@FormFactorPreviews
@Composable
private fun ScriptsCatalogPreview() {
    ProxmieTheme {
        ScriptsCatalogContent(
            state = ScriptsCatalogUiState(),
            onQuery = {},
            onCategory = {},
            onScript = {},
            onRefresh = {},
        )
    }
}
