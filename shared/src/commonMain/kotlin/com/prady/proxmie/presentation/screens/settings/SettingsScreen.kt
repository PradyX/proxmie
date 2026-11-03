package com.prady.proxmie.presentation.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.appearance.Accent
import com.prady.proxmie.domain.appearance.AppearancePreferences
import com.prady.proxmie.domain.appearance.SurfaceStyle
import com.prady.proxmie.domain.appearance.ThemeMode
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.viewmodel.koinViewModel

/**
 * Settings + appearance: theme mode, the 32-accent collection, surface style,
 * contrast and glass sliders, and text scaling to 200%. Every control writes
 * through the appearance repository, so the preview and the app theme read one
 * normalised record.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            )
        },
    ) { padding ->
        SettingsContent(
            state = state,
            onMode = viewModel::setMode,
            onAccent = viewModel::setAccent,
            onSurface = viewModel::setSurface,
            onContrast = viewModel::setContrast,
            onGlass = viewModel::setGlassOpacity,
            onTextScale = viewModel::setTextScale,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
fun SettingsContent(
    state: AppearancePreferences,
    onMode: (ThemeMode) -> Unit,
    onAccent: (Accent) -> Unit,
    onSurface: (SurfaceStyle) -> Unit,
    onContrast: (Float) -> Unit,
    onGlass: (Float) -> Unit,
    onTextScale: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Appearance", style = MaterialTheme.typography.titleMedium)
                Text("Theme", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        OutlinedButton(
                            onClick = { onMode(mode) },
                            enabled = state.mode != mode,
                        ) { Text(mode.name.replaceFirstChar { it.uppercase() }) }
                    }
                }
                Text("Surface", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SurfaceStyle.entries.forEach { surface ->
                        OutlinedButton(
                            onClick = { onSurface(surface) },
                            enabled = state.surface != surface,
                        ) { Text(surface.name.replaceFirstChar { it.uppercase() }) }
                    }
                }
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
            onMode = {},
            onAccent = {},
            onSurface = {},
            onContrast = {},
            onGlass = {},
            onTextScale = {},
        )
    }
}
