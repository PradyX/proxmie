package com.prady.proxmie.presentation.screens.history

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.viewmodel.koinViewModel

/**
 * Notifications: the same receipt ledger as Flutter's notification history,
 * opened from the home bell. Review-needed and failed receipts keep their
 * warning colours; the timeline never upgrades a phase it did not re-read.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    onBack: () -> Unit,
    onPreferences: () -> Unit,
    viewModel: HistoryViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Notifications") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
                actions = {
                    TextButton(onClick = onPreferences) { Text("Preferences") }
                },
            )
        },
    ) { padding ->
        HistoryContent(
            state = state,
            onFilter = viewModel::filter,
            modifier = Modifier.padding(padding),
        )
    }
}
