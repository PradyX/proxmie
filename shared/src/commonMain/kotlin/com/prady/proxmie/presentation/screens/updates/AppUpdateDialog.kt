package com.prady.proxmie.presentation.screens.updates

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.prady.proxmie.domain.updates.AppUpdateCheck
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.theme.ProxmieTheme

/**
 * The compact update prompt: a quiet card, one version/store line, the store's
 * own release notes when it reports any, and a single filled action. Nothing
 * here claims a version the store has not confirmed.
 */
@Composable
fun AppUpdateDialog(
    update: AppUpdateCheck.Available,
    onLater: () -> Unit,
    onUpdate: () -> Unit,
) {
    Dialog(onDismissRequest = onLater) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 0.dp,
            modifier = Modifier.widthIn(max = 420.dp),
        ) {
            Column(Modifier.padding(24.dp)) {
                Text(
                    "Update available",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Proxmie · ${update.storeLabel}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(Modifier.height(18.dp))
                if (update.notes.isEmpty()) {
                    Text(
                        "A newer version is ready on ${update.storeLabel}. Your saved " +
                            "servers and settings stay in place.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    update.notes.forEach { note ->
                        UpdateNote(note)
                    }
                }
                update.daysAvailable?.takeIf { it > 0 }?.let { days ->
                    Spacer(Modifier.height(12.dp))
                    Text(
                        if (days == 1) {
                            "Available on ${update.storeLabel} for a day."
                        } else {
                            "Available on ${update.storeLabel} for $days days."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.height(22.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onLater,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    ) { Text("Not now") }
                    Button(
                        onClick = onUpdate,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        Text("Update", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateNote(note: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .semantics(mergeDescendants = true) {},
    ) {
        Box(
            Modifier
                .padding(top = 8.dp)
                .size(5.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Text(note, style = MaterialTheme.typography.bodyMedium)
    }
}

@FormFactorPreviews
@Composable
private fun AppUpdateDialogPreview() {
    ProxmieTheme {
        Box(Modifier.heightIn(min = 320.dp)) {
            AppUpdateDialog(
                update = AppUpdateCheck.Available(
                    storeLabel = "Google Play",
                    availableVersionCode = 151,
                    daysAvailable = 2,
                ),
                onLater = {},
                onUpdate = {},
            )
        }
    }
}
