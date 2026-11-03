package com.prady.proxmie.presentation.screens.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.domain.model.UserSession
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.theme.ProxmieTheme
import org.koin.compose.viewmodel.koinViewModel

// No vector-icon artifact ships with Compose Multiplatform, so feature cards
// use a tonal letter avatar — zero dependencies, identical on both platforms.
private data class TemplateFeature(
    val title: String,
    val description: String,
)

private val TemplateFeatures = listOf(
    TemplateFeature("Clean MVVM", "Presentation → domain ← data"),
    TemplateFeature("Koin", "Shared DI, Android + iOS"),
    TemplateFeature("Compose M3", "Material 3, adaptive by default"),
    TemplateFeature("Coroutines", "Flow + StateFlow, testable dispatchers"),
    TemplateFeature("Ktor", "Result<T> + UiText error mapping"),
    TemplateFeature("Room + DataStore", "Offline cache + session Flow"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onSignOut: () -> Unit,
    viewModel: HomeViewModel = koinViewModel(),
) {
    val session by viewModel.session.collectAsStateWithLifecycle()

    HomeContent(
        session = session,
        onSignOut = {
            viewModel.signOut()
            onSignOut()
        },
    )
}

/**
 * Responsive home: collapsing M3 top bar + adaptive card grid whose column
 * count follows the available width (phones 2, tablets 4+, desktop more).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeContent(
    session: UserSession?,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("App Base") },
                actions = {
                    TextButton(onClick = onSignOut) { Text("Sign out") }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { inner ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 160.dp),
            state = rememberLazyGridState(),
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(TemplateFeatures) { feature ->
                ElevatedCard {
                    Column(Modifier.padding(16.dp)) {
                        FeatureAvatar(letter = feature.title.first().toString())
                        Spacer(Modifier.height(8.dp))
                        Text(feature.title, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            feature.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureAvatar(letter: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            letter,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

@FormFactorPreviews
@Composable
private fun HomeContentPreview() {
    ProxmieTheme {
        HomeContent(session = UserSession("demo-token"), onSignOut = {})
    }
}
