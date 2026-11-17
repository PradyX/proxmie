package com.prady.proxmie.presentation.screens.scripts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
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
import com.prady.proxmie.presentation.theme.ControlShape
import com.prady.proxmie.presentation.theme.ProxmieTheme
import com.prady.proxmie.presentation.theme.homeDesign
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Instant

/**
 * Scripts: the public Community Scripts catalog, composed like Flutter's
 * `/scripts` page. A card opens the script's own detail route; staging and the
 * installer live there, not in a dialog over the grid.
 */
@Composable
fun ScriptsCatalogScreen(
    onOpenScript: (String) -> Unit,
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
        onScript = { onOpenScript(it.slug) },
        onRefresh = viewModel::refresh,
        icons = icons,
    )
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
    val design = homeDesign()
    val pageInset = if (compact) 20.dp else 36.dp
    val catalog = state.catalog
    val visible = state.visible
    val filtered = state.query.isNotBlank() ||
        state.category != null ||
        state.target != null

    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 1000.dp
        val fontScale = LocalDensity.current.fontScale
        val contentWidth = (maxWidth - pageInset * 2).coerceAtLeast(0.dp)
        val gridWidth = if (wide) {
            (contentWidth - 220.dp).coerceAtLeast(0.dp)
        } else {
            contentWidth
        }
        val columns = ((gridWidth + 16.dp) / (270.dp * fontScale + 16.dp))
            .toInt()
            .coerceIn(1, 2)
        var limit by remember(
            state.query,
            state.category,
            state.target,
            state.favoritesOnly,
        ) { mutableStateOf(24) }

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = pageInset,
                    end = pageInset,
                    top = 24.dp,
                    bottom = 36.dp,
                ),
        ) {
            ScriptsPageHeading(state = state, onRefresh = onRefresh, inline = wide)

            state.failure?.let { message ->
                CatalogNotice(
                    title = if (catalog == null) "Catalog unavailable" else "Showing the saved catalog",
                    message = message +
                        (state.retryAt?.let { " Refresh available after ${catalogClock(it)} UTC." } ?: ""),
                    modifier = Modifier.padding(bottom = 16.dp),
                )
            }
            state.cacheWarning?.let { message ->
                CatalogNotice("Local cache", message, Modifier.padding(bottom = 16.dp))
            }
            state.favoritesError?.let { message ->
                CatalogNotice("Favorites", message, Modifier.padding(bottom = 16.dp))
            }

            if (catalog == null && !state.loading) {
                CompanionPanel {
                    Text("The catalog has not been read yet.", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    Text("Reading the public Community Scripts catalog.")
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(onClick = onRefresh) { Text("Try again") }
                }
                return@Column
            }

            if (catalog == null) {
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
                return@Column
            }

            CatalogToolbar(
                state = state,
                onQuery = onQuery,
                onCategory = onCategory,
                onTarget = onTarget,
                onFavoritesOnly = onFavoritesOnly,
                inline = wide,
            )

            if (!wide) {
                CategoryDropdown(
                    categories = catalog.categories.map { it.id to it.name },
                    selected = state.category,
                    onSelected = onCategory,
                    modifier = Modifier.padding(bottom = 20.dp),
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.Top,
            ) {
                if (wide) {
                    CategoriesSidebar(
                        categories = catalog.categories.map { it.id to it.name },
                        selected = state.category,
                        onSelected = onCategory,
                        modifier = Modifier.width(200.dp),
                    )
                }

                Column(Modifier.weight(1f)) {
                    Text(
                        buildString {
                            append(visible.size)
                            if (filtered) append(" of ${catalog.scripts.size}")
                            append(if (visible.size == 1) " script" else " scripts")
                            if (state.favoritesOnly) append(" in your favorites")
                        },
                        style = design.mono.copy(fontSize = 10.5.sp),
                        modifier = Modifier.padding(bottom = 12.dp),
                    )

                    if (visible.isEmpty()) {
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
                    } else {
                        ScriptMasonry(
                            scripts = visible.take(limit),
                            columns = columns,
                            favorites = state.favorites,
                            canFavorite = state.favoritesReady && !state.favoritesSaving,
                            onFavorite = onFavorite,
                            onScript = onScript,
                            icons = icons,
                        )
                        if (visible.size > limit) {
                            Spacer(Modifier.height(16.dp))
                            OutlinedButton(onClick = { limit += 24 }) {
                                Text("Show more (${visible.size - limit} remaining)")
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
            Text(
                "Catalog by Community Scripts.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun CategoriesSidebar(
    categories: List<Pair<String, String>>,
    selected: String?,
    onSelected: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text("Categories", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CategorySidebarItem(
                label = "All categories",
                selected = selected == null,
                onClick = { onSelected(null) },
            )
            categories.forEach { (id, name) ->
                CategorySidebarItem(
                    label = name,
                    selected = selected == id,
                    onClick = { onSelected(id) },
                )
            }
        }
    }
}

@Composable
private fun CategorySidebarItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Flutter's MasonryGridView: each card goes into the shortest column after it
 * is measured, so different description/tag heights stagger naturally.
 */
@Composable
private fun ScriptMasonry(
    scripts: List<CommunityScript>,
    columns: Int,
    favorites: Set<String>,
    canFavorite: Boolean,
    onFavorite: (String) -> Unit,
    onScript: (CommunityScript) -> Unit,
    icons: CatalogIconRepository?,
) {
    val gap = 16.dp
    Layout(
        content = {
            scripts.forEach { script ->
                ScriptCatalogCard(
                    script = script,
                    favorite = favorites.contains(script.slug),
                    canFavorite = canFavorite,
                    onFavorite = { onFavorite(script.slug) },
                    onClick = { onScript(script) },
                    icons = icons,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val columnWidth = ((constraints.maxWidth - gapPx * (columns - 1)) / columns)
            .coerceAtLeast(0)
        val placeables = measurables.map { measurable ->
            measurable.measure(Constraints.fixedWidth(columnWidth))
        }
        val columnHeights = IntArray(columns)
        val positions = ArrayList<Pair<Int, Int>>(placeables.size)
        placeables.forEach { placeable ->
            val column = columnHeights.indices.minBy { columnHeights[it] }
            positions += column to columnHeights[column]
            columnHeights[column] += placeable.height + gapPx
        }
        val contentHeight = if (placeables.isEmpty()) {
            0
        } else {
            (columnHeights.maxOrNull() ?: 0) - gapPx
        }
        layout(constraints.maxWidth, contentHeight) {
            placeables.forEachIndexed { index, placeable ->
                val (column, y) = positions[index]
                placeable.placeRelative(column * (columnWidth + gapPx), y)
            }
        }
    }
}

/**
 * The page heading and its single action. A wide window keeps the catalog's
 * status and Refresh on the title band instead of stacking them beneath the
 * subtitle, so the section opens on one line of hierarchy.
 */
@Composable
private fun ScriptsPageHeading(
    state: ScriptsCatalogUiState,
    onRefresh: () -> Unit,
    inline: Boolean,
) {
    val design = homeDesign()
    val status = state.catalog?.let { catalog ->
        "${catalog.scripts.size} scripts · checked ${catalogCheckedAt(catalog.fetchedAt)}"
    }
    val subtitle =
        "Find apps and tools for your homelab. Open an app to see its requirements and installation options."
    Column(Modifier.padding(bottom = 22.dp)) {
        if (inline) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Community Scripts", style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    status?.let {
                        Text(
                            it,
                            style = design.mono.copy(fontSize = 11.sp),
                            color = design.inkMuted,
                            maxLines = 1,
                        )
                    }
                    RefreshCatalogButton(loading = state.loading, onRefresh = onRefresh)
                }
            }
        } else {
            Text("Community Scripts", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(18.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RefreshCatalogButton(loading = state.loading, onRefresh = onRefresh)
                status?.let {
                    Text(
                        it,
                        style = design.mono.copy(fontSize = 11.sp),
                        color = design.inkMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun RefreshCatalogButton(loading: Boolean, onRefresh: () -> Unit) {
    OutlinedButton(
        onClick = onRefresh,
        enabled = !loading,
        shape = ControlShape,
        modifier = Modifier.height(36.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        } else {
            RefreshGlyph(MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            if (loading) "Refreshing" else "Refresh",
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/**
 * Search and target filters as one control band: a wide window puts them on a
 * single row, so the filters no longer cost a second full-width row and a
 * 36dp gap of their own.
 */
@Composable
private fun CatalogToolbar(
    state: ScriptsCatalogUiState,
    onQuery: (String) -> Unit,
    onCategory: (String?) -> Unit,
    onTarget: (ScriptTarget?) -> Unit,
    onFavoritesOnly: (Boolean) -> Unit,
    inline: Boolean,
) {
    val filtersActive = state.query.isNotBlank() ||
        state.category != null ||
        state.target != null ||
        state.favoritesOnly
    val clear: (() -> Unit)? = if (filtersActive) {
        {
            onQuery("")
            onCategory(null)
            onTarget(null)
            onFavoritesOnly(false)
        }
    } else {
        null
    }
    Column(Modifier.padding(bottom = 24.dp)) {
        if (inline) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CatalogSearchField(
                    value = state.query,
                    onValueChange = onQuery,
                    modifier = Modifier.width(300.dp),
                )
                ScriptTargetFilters(
                    selected = state.target,
                    favoritesOnly = state.favoritesOnly,
                    onTarget = onTarget,
                    onFavoritesOnly = onFavoritesOnly,
                    onClear = clear,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            CatalogSearchField(
                value = state.query,
                onValueChange = onQuery,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            ScriptTargetFilters(
                selected = state.target,
                favoritesOnly = state.favoritesOnly,
                onTarget = onTarget,
                onFavoritesOnly = onFavoritesOnly,
                onClear = clear,
            )
        }
    }
}

/** The catalog's search control, in the app's control shape and fill. */
@Composable
private fun CatalogSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = homeDesign()
    val shape = RoundedCornerShape(if (design.isRack) 3.dp else 8.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .height(40.dp)
            .clip(shape)
            .background(design.tileMuted)
            .border(1.dp, design.hairline, shape)
            .semantics { contentDescription = "Find an app or tool" },
        singleLine = true,
        textStyle = design.body.copy(fontSize = 13.sp),
        cursorBrush = SolidColor(design.signal),
        decorationBox = { innerTextField ->
            Row(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SearchGlyph(design.inkMuted)
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(
                            "Find an app or tool",
                            style = design.body.copy(fontSize = 13.sp, color = design.inkMuted),
                            maxLines = 1,
                        )
                    }
                    innerTextField()
                }
                if (value.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) { onValueChange("") }
                            .semantics { contentDescription = "Clear search" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "×",
                            style = design.body.copy(fontSize = 15.sp),
                            color = design.inkMuted,
                        )
                    }
                }
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScriptTargetFilters(
    selected: ScriptTarget?,
    favoritesOnly: Boolean,
    onTarget: (ScriptTarget?) -> Unit,
    onFavoritesOnly: (Boolean) -> Unit,
    onClear: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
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
        onClear?.let { clear ->
            TextButton(
                onClick = clear,
                modifier = Modifier.height(34.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
            ) {
                Text("Clear", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

private enum class CatalogChipIcon { Check, Star }

/** One filter pill: filled with the accent when it is the active filter. */
@Composable
private fun CatalogFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: CatalogChipIcon?,
) {
    val design = homeDesign()
    val shape = design.controlShape
    val fill = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val ink = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else design.inkMuted
    Row(
        Modifier
            .height(34.dp)
            .clip(shape)
            .background(fill)
            .border(1.dp, if (selected) Color.Transparent else design.hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (icon) {
            CatalogChipIcon.Check -> {
                Canvas(Modifier.size(14.dp)) {
                    val stroke = 1.8.dp.toPx()
                    drawLine(
                        ink,
                        Offset(size.width * .18f, size.height * .52f),
                        Offset(size.width * .42f, size.height * .75f),
                        stroke,
                        StrokeCap.Round,
                    )
                    drawLine(
                        ink,
                        Offset(size.width * .42f, size.height * .75f),
                        Offset(size.width * .84f, size.height * .25f),
                        stroke,
                        StrokeCap.Round,
                    )
                }
                Spacer(Modifier.width(7.dp))
            }
            CatalogChipIcon.Star -> {
                Text(
                    if (selected) "★" else "☆",
                    style = MaterialTheme.typography.labelLarge,
                    color = ink,
                )
                Spacer(Modifier.width(6.dp))
            }
            null -> Unit
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = ink)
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
            shape = RoundedCornerShape(8.dp),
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
