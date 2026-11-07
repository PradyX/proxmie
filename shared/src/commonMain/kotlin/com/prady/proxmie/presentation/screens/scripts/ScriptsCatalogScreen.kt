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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.scripts.CatalogIconRepository
import com.prady.proxmie.domain.scripts.CommunityScript
import com.prady.proxmie.domain.scripts.InstallPlan
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.components.ScriptIconBadge
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Instant

/**
 * Scripts: the public Community Scripts catalog. A script can be staged to the
 * exact validated command, which the dialog shows and can copy. Proxmie never
 * runs it here — it needs a node shell, and pretending otherwise would hide
 * where the command is going.
 */
@Composable
fun ScriptsCatalogScreen(
    viewModel: ScriptsCatalogViewModel = koinViewModel(),
    icons: CatalogIconRepository = koinInject(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    ScriptsCatalogContent(
        state = state,
        onQuery = viewModel::setQuery,
        onCategory = viewModel::setCategory,
        onFavoritesOnly = viewModel::setFavoritesOnly,
        onFavorite = viewModel::toggleFavorite,
        onScript = { viewModel.stage(it.slug) },
        onRefresh = viewModel::refresh,
        icons = icons,
    )

    state.plan?.let { plan ->
        InstallPlanDialog(
            plan = plan,
            favorite = state.favorites.contains(plan.script.slug),
            favoritesReady = state.favoritesReady,
            favoritesSaving = state.favoritesSaving,
            favoritesError = state.favoritesError,
            onToggleFavorite = { viewModel.toggleFavorite(plan.script.slug) },
            onDismiss = viewModel::dismissPlan,
            icons = icons,
        )
    }
}

@Composable
fun ScriptsCatalogContent(
    state: ScriptsCatalogUiState,
    onQuery: (String) -> Unit,
    onCategory: (String?) -> Unit,
    onFavoritesOnly: (Boolean) -> Unit,
    onFavorite: (String) -> Unit,
    onScript: (CommunityScript) -> Unit,
    onRefresh: () -> Unit,
    icons: CatalogIconRepository? = null,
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
            TextButton(onClick = onRefresh, enabled = !state.loading) { Text("Refresh") }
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
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 8.dp),
        ) {
            item {
                FilterChip(
                    selected = state.favoritesOnly,
                    onClick = { onFavoritesOnly(!state.favoritesOnly) },
                    label = { Text("Favorites") },
                )
            }
            if (categories.isNotEmpty()) {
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
        }
        if (state.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        state.failure?.let { message ->
            Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        if (state.catalog == null) "Catalog unavailable" else "Showing the saved catalog",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(message, style = MaterialTheme.typography.bodySmall)
                    state.retryAt?.let { retry ->
                        Text(
                            "Refresh available after ${catalogClock(retry)} UTC.",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    TextButton(onClick = onRefresh, enabled = !state.loading) { Text("Try again") }
                }
            }
        }
        state.cacheWarning?.let { message ->
            Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Local cache", style = MaterialTheme.typography.titleSmall)
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        state.favoritesError?.let { message ->
            Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Favorites", style = MaterialTheme.typography.titleSmall)
                    Text(message, style = MaterialTheme.typography.bodySmall)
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
                "${state.visible.size} of ${catalog.scripts.size} scripts" +
                    if (state.favoritesOnly) " in your favorites" else "",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            Text(
                "Checked ${catalogCheckedAt(catalog.fetchedAt)} UTC",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        if (state.visible.isEmpty()) {
            Text(
                if (state.favoritesOnly) "No matching favorites" else "No matching scripts",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                "Try another search, category or target type.",
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(
                onClick = {
                    onQuery("")
                    onCategory(null)
                    onFavoritesOnly(false)
                },
            ) { Text("Clear filters") }
            return@Column
        }
        LazyColumn(Modifier.weight(1f)) {
            items(state.visible, key = { it.slug }) { script ->
                ScriptRow(
                    script = script,
                    favorite = state.favorites.contains(script.slug),
                    canFavorite = state.favoritesReady && !state.favoritesSaving,
                    onFavorite = { onFavorite(script.slug) },
                    onClick = { onScript(script) },
                    icons = icons,
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun ScriptRow(
    script: CommunityScript,
    favorite: Boolean,
    canFavorite: Boolean,
    onFavorite: () -> Unit,
    onClick: () -> Unit,
    icons: CatalogIconRepository?,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ScriptIconBadge(script = script, icons = icons, size = 44.dp)
        Spacer(Modifier.width(10.dp))
        Column(
            Modifier.weight(1f).clickable(onClick = onClick).padding(vertical = 10.dp),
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
        IconButton(
            onClick = onFavorite,
            enabled = canFavorite,
            modifier = Modifier.semantics {
                contentDescription = if (favorite) {
                    "Remove ${script.name} from favorites"
                } else {
                    "Favorite ${script.name}"
                }
            },
        ) {
            Text(
                if (favorite) "★" else "☆",
                style = MaterialTheme.typography.titleMedium,
                color = if (favorite) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

private fun catalogClock(instant: Instant): String =
    instant.toString().substringAfter('T').take(8)

private fun catalogCheckedAt(instant: Instant): String =
    instant.toString().replace('T', ' ').take(16)

@Composable
private fun InstallPlanDialog(
    plan: InstallPlan,
    favorite: Boolean,
    favoritesReady: Boolean,
    favoritesSaving: Boolean,
    favoritesError: String?,
    onToggleFavorite: () -> Unit,
    onDismiss: () -> Unit,
    icons: CatalogIconRepository? = null,
) {
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScriptIconBadge(script = plan.script, icons = icons, size = 56.dp)
                Spacer(Modifier.width(12.dp))
                Text(plan.script.name)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(plan.script.description, style = MaterialTheme.typography.bodyMedium)
                if (plan.script.iconUrl != null) {
                    Text(
                        "App icon: From selfh.st/icons, linked by Community Scripts. CC BY 4.0; displayed unchanged. App trademarks belong to their owners.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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
                OutlinedButton(
                    onClick = onToggleFavorite,
                    enabled = favoritesReady && !favoritesSaving,
                ) {
                    Text(if (favorite) "★ Remove favorite" else "☆ Save favorite")
                }
                favoritesError?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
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
            onFavoritesOnly = {},
            onFavorite = {},
            onScript = {},
            onRefresh = {},
        )
    }
}
