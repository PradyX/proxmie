package com.prady.proxmie.presentation.screens.scripts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.scripts.CatalogIconRepository
import com.prady.proxmie.domain.scripts.CommunityScript
import com.prady.proxmie.domain.scripts.InstallPlan
import com.prady.proxmie.domain.scripts.ScriptTarget
import com.prady.proxmie.domain.scripts.UpstreamScriptStatus
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.adaptive.LocalWindowWidthClass
import com.prady.proxmie.presentation.adaptive.WindowWidthClass
import com.prady.proxmie.presentation.components.CompanionPanel
import com.prady.proxmie.presentation.components.ScriptIconBadge
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Instant

/**
 * Scripts: the public Community Scripts catalog, composed like Flutter's
 * `/scripts` page. A script can be staged to the exact validated command, which
 * the dialog shows and can copy. Proxmie never runs it here.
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
        onTarget = viewModel::setTarget,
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
    onTarget: (ScriptTarget?) -> Unit,
    onFavoritesOnly: (Boolean) -> Unit,
    onFavorite: (String) -> Unit,
    onScript: (CommunityScript) -> Unit,
    onRefresh: () -> Unit,
    icons: CatalogIconRepository? = null,
    modifier: Modifier = Modifier,
) {
    val compact = LocalWindowWidthClass.current == WindowWidthClass.Compact
    val pageInset = if (compact) 20.dp else 36.dp
    val catalog = state.catalog

    LazyVerticalGrid(
        columns = GridCells.Fixed(if (compact) 1 else 2),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = pageInset,
            end = pageInset,
            top = 36.dp,
            bottom = 36.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            ScriptsPageHeading(state = state, onRefresh = onRefresh)
        }

        state.failure?.let { message ->
            item(span = { GridItemSpan(maxLineSpan) }) {
                CatalogNotice(
                    title = if (catalog == null) "Catalog unavailable" else "Showing the saved catalog",
                    message = message +
                        (state.retryAt?.let { " Refresh available after ${catalogClock(it)} UTC." } ?: ""),
                    modifier = Modifier.padding(bottom = 16.dp),
                )
            }
        }
        state.cacheWarning?.let { message ->
            item(span = { GridItemSpan(maxLineSpan) }) {
                CatalogNotice("Local cache", message, Modifier.padding(bottom = 16.dp))
            }
        }
        state.favoritesError?.let { message ->
            item(span = { GridItemSpan(maxLineSpan) }) {
                CatalogNotice("Favorites", message, Modifier.padding(bottom = 16.dp))
            }
        }

        if (catalog == null && !state.loading) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                CompanionPanel {
                    Text("The catalog has not been read yet.", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    Text("Reading the public Community Scripts catalog.")
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(onClick = onRefresh) { Text("Try again") }
                }
            }
            return@LazyVerticalGrid
        }

        if (catalog == null) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                CompanionPanel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("Loading the catalog", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(4.dp))
                            Text("Reading the public Community Scripts catalog.")
                        }
                    }
                }
            }
            return@LazyVerticalGrid
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            OutlinedTextField(
                value = state.query,
                onValueChange = onQuery,
                modifier = Modifier.fillMaxWidth().padding(bottom = 25.dp),
                singleLine = true,
                label = { Text("Find an app or tool") },
                leadingIcon = { SearchGlyph(MaterialTheme.colorScheme.onSurfaceVariant) },
                trailingIcon = if (state.query.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = { onQuery("") },
                            modifier = Modifier.semantics { contentDescription = "Clear search" },
                        ) {
                            Text("×", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                } else {
                    null
                },
            )
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            ScriptTargetFilters(
                selected = state.target,
                favoritesOnly = state.favoritesOnly,
                onTarget = onTarget,
                onFavoritesOnly = onFavoritesOnly,
            )
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            CategoryDropdown(
                categories = catalog.categories.map { it.id to it.name },
                selected = state.category,
                onSelected = onCategory,
                modifier = Modifier.padding(bottom = 20.dp),
            )
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                "${state.visible.size} ${if (state.visible.size == 1) "script" else "scripts"}" +
                    if (state.favoritesOnly) " in your favorites" else "",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }

        if (state.visible.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                CompanionPanel {
                    Text(
                        if (state.favoritesOnly) "No matching favorites" else "No matching scripts",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Try another search, category or target type.")
                    Spacer(Modifier.height(12.dp))
                    TextButton(
                        onClick = {
                            onQuery("")
                            onCategory(null)
                            onTarget(null)
                            onFavoritesOnly(false)
                        },
                    ) { Text("Clear filters") }
                }
            }
        } else {
            items(state.visible, key = { it.slug }) { script ->
                ScriptCatalogCard(
                    script = script,
                    favorite = state.favorites.contains(script.slug),
                    canFavorite = state.favoritesReady && !state.favoritesSaving,
                    onFavorite = { onFavorite(script.slug) },
                    onClick = { onScript(script) },
                    icons = icons,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                "Catalog by Community Scripts.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun ScriptsPageHeading(state: ScriptsCatalogUiState, onRefresh: () -> Unit) {
    Column(Modifier.padding(bottom = 30.dp)) {
        Text("Community Scripts", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(18.dp))
        Text(
            "Find apps and tools for your homelab. Open an app to see its requirements and installation options.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                onClick = onRefresh,
                enabled = !state.loading,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                if (state.loading) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    RefreshGlyph(MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.width(8.dp))
                Text(if (state.loading) "Refreshing" else "Refresh catalog")
            }
            state.catalog?.let { catalog ->
                Spacer(Modifier.width(12.dp))
                Text(
                    "${catalog.scripts.size} scripts · Checked ${catalogCheckedAt(catalog.fetchedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScriptTargetFilters(
    selected: ScriptTarget?,
    favoritesOnly: Boolean,
    onTarget: (ScriptTarget?) -> Unit,
    onFavoritesOnly: (Boolean) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(bottom = 36.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CatalogFilterChip(
            label = "All types",
            selected = selected == null,
            onClick = { onTarget(null) },
            icon = if (selected == null) CatalogChipIcon.Check else null,
        )
        ScriptTarget.entries.filter { it != ScriptTarget.unknown }.forEach { target ->
            CatalogFilterChip(
                label = target.label,
                selected = selected == target,
                onClick = { onTarget(if (selected == target) null else target) },
                icon = if (selected == target) CatalogChipIcon.Check else null,
            )
        }
        CatalogFilterChip(
            label = "Favorites",
            selected = favoritesOnly,
            onClick = { onFavoritesOnly(!favoritesOnly) },
            icon = CatalogChipIcon.Star,
        )
    }
}

private enum class CatalogChipIcon { Check, Star }

@Composable
private fun CatalogFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: CatalogChipIcon?,
) {
    val shape = RoundedCornerShape(8.dp)
    val checkColor = MaterialTheme.colorScheme.onSurface
    Row(
        Modifier
            .height(34.dp)
            .clip(shape)
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = .12f)
                else Color.Transparent,
            )
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant,
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (icon) {
            CatalogChipIcon.Check -> {
                Canvas(Modifier.size(18.dp)) {
                    val stroke = 1.8.dp.toPx()
                    drawLine(
                        checkColor,
                        Offset(size.width * .18f, size.height * .52f),
                        Offset(size.width * .42f, size.height * .75f),
                        stroke,
                        StrokeCap.Round,
                    )
                    drawLine(
                        checkColor,
                        Offset(size.width * .42f, size.height * .75f),
                        Offset(size.width * .84f, size.height * .25f),
                        stroke,
                        StrokeCap.Round,
                    )
                }
                Spacer(Modifier.width(8.dp))
            }
            CatalogChipIcon.Star -> {
                Text(
                    "☆",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(8.dp))
            }
            null -> Unit
        }
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun CategoryDropdown(
    categories: List<Pair<String, String>>,
    selected: String?,
    onSelected: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = categories.firstOrNull { it.first == selected }?.second ?: "All categories"
    Box(modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = selectedName,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text("Category") },
            trailingIcon = { Text("▾", style = MaterialTheme.typography.titleMedium) },
            modifier = Modifier.fillMaxWidth(),
        )
        Box(
            Modifier
                .matchParentSize()
                .clickable { expanded = true }
                .semantics { contentDescription = "Category, $selectedName" },
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            offset = DpOffset(0.dp, 56.dp),
            modifier = Modifier.width(340.dp),
        ) {
            DropdownMenuItem(
                text = { Text("All categories") },
                onClick = {
                    expanded = false
                    onSelected(null)
                },
            )
            categories.forEach { (id, name) ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        expanded = false
                        onSelected(id)
                    },
                )
            }
        }
    }
}

@Composable
private fun ScriptCatalogCard(
    script: CommunityScript,
    favorite: Boolean,
    canFavorite: Boolean,
    onFavorite: () -> Unit,
    onClick: () -> Unit,
    icons: CatalogIconRepository?,
    modifier: Modifier = Modifier,
) {
    CompanionPanel(modifier = modifier) {
        Row(verticalAlignment = Alignment.Top) {
            ScriptIconBadge(script = script, icons = icons, size = 44.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                script.name,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).padding(top = 2.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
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
                    style = MaterialTheme.typography.titleLarge,
                    color = if (favorite) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            script.description.ifEmpty { "No description supplied." },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(16.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            CatalogTag(script.target.label)
            if (script.status != UpstreamScriptStatus.listed) {
                CatalogTag(script.status.label)
            }
            if (script.sourceUrl != null && script.target != ScriptTarget.unknown) {
                CatalogTag("Installation available")
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            platformLabel(script),
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(14.dp))
        OutlinedButton(
            onClick = onClick,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text("→", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.width(8.dp))
            Text("View details")
        }
    }
}

@Composable
private fun CatalogTag(label: String) {
    Row(
        Modifier
            .clip(RoundedCornerShape(100.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(5.dp)
                .clip(RoundedCornerShape(100.dp))
                .background(MaterialTheme.colorScheme.onSecondaryContainer),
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
private fun CatalogNotice(title: String, message: String, modifier: Modifier = Modifier) {
    CompanionPanel(modifier = modifier) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        Text(message)
    }
}

private fun platformLabel(script: CommunityScript): String {
    val otherHosts = script.executesOn.filter { it in setOf("pbs", "pdm", "pmg") }
    if (otherHosts.isNotEmpty() && "pve" !in script.executesOn) {
        return otherHosts.joinToString(" / ") { it.uppercase() }
    }
    if (script.platforms.isEmpty()) return "Platform unknown"
    return script.platforms.joinToString(" / ") {
        when (it) {
            "pve" -> "Proxmox VE"
            "incus" -> "Incus"
            else -> it.uppercase()
        }
    }
}

@Composable
private fun RefreshGlyph(tint: Color) {
    Canvas(Modifier.size(18.dp)) {
        val stroke = 1.6.dp.toPx()
        drawArc(
            color = tint,
            startAngle = -55f,
            sweepAngle = 285f,
            useCenter = false,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(
            tint,
            Offset(size.width * .78f, size.height * .06f),
            Offset(size.width * .8f, size.height * .32f),
            stroke,
            StrokeCap.Round,
        )
        drawLine(
            tint,
            Offset(size.width * .78f, size.height * .06f),
            Offset(size.width * .54f, size.height * .2f),
            stroke,
            StrokeCap.Round,
        )
    }
}

@Composable
private fun SearchGlyph(tint: Color) {
    Canvas(Modifier.size(18.dp)) {
        val stroke = 1.5.dp.toPx()
        drawCircle(
            color = tint,
            radius = size.minDimension * .3f,
            center = Offset(size.width * .42f, size.height * .42f),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = tint,
            start = Offset(size.width * .64f, size.height * .64f),
            end = Offset(size.width * .9f, size.height * .9f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

private fun catalogClock(instant: Instant): String =
    instant.toString().substringAfter('T').take(8)

private fun catalogCheckedAt(instant: Instant): String =
    run {
        val text = instant.toString()
        val months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        val month = text.substring(5, 7).toIntOrNull()?.let { months.getOrNull(it - 1) } ?: ""
        val day = text.substring(8, 10).trimStart('0')
        "$day $month, ${text.substring(11, 16)}"
    }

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
            onTarget = {},
            onFavoritesOnly = {},
            onFavorite = {},
            onScript = {},
            onRefresh = {},
        )
    }
}
