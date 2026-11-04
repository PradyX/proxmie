package com.prady.proxmie.presentation.screens.storage

import androidx.compose.runtime.Composable

/** Editing one existing server-owned backup job. */
@Composable
fun BackupDetailScreen(
    id: String,
    onBack: () -> Unit,
) {
    BackupJobEditorScreen(jobId = id, onBack = onBack)
}

/** Creating a new cluster backup schedule. */
@Composable
fun BackupCreateScreen(onBack: () -> Unit) {
    BackupJobEditorScreen(jobId = null, onBack = onBack)
}
