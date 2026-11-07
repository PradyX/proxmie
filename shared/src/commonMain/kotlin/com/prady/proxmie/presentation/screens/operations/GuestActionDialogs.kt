package com.prady.proxmie.presentation.screens.operations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.prady.proxmie.domain.operations.GuestOperation
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.operations.PreparedGuestAction
import com.prady.proxmie.domain.operations.consequence
import com.prady.proxmie.domain.operations.label

/** The one confirmation both the node roster and guest detail show. */
@Composable
internal fun GuestActionConfirmationDialog(
    prepared: PreparedGuestAction,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${prepared.action.label} ${prepared.guestName}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(prepared.action.consequence)
                Text(
                    "${prepared.serverName} · ${prepared.target.node} · " +
                        "${prepared.target.apiKind} ${prepared.target.id}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    prepared.verification.activeUrl,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) { Text(prepared.action.label) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/** The receipt keeps the server's outcome visible instead of guessing. */
@Composable
internal fun GuestOperationReceipt(operation: GuestOperation, onDismiss: () -> Unit) {
    val settled = operation.phase in setOf(
        OperationPhase.succeeded,
        OperationPhase.failed,
        OperationPhase.rejected,
        OperationPhase.resolved,
    )
    Card(
        colors = CardDefaults.cardColors(
            containerColor = when (operation.phase) {
                OperationPhase.succeeded -> MaterialTheme.colorScheme.secondaryContainer
                OperationPhase.failed, OperationPhase.rejected ->
                    MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!settled) {
                    CircularProgressIndicator(
                        modifier = Modifier.widthIn(min = 16.dp, max = 16.dp).height(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.widthIn(min = 8.dp))
                }
                Text(
                    "${operation.action.label} · ${operation.phase.name}",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Text(
                when (operation.phase) {
                    OperationPhase.submitting -> "Sending this to the server once."
                    OperationPhase.accepted -> "The server accepted it and is working on it."
                    OperationPhase.running -> "Still running on the server."
                    OperationPhase.succeeded -> "Finished. The server reported success."
                    OperationPhase.failed ->
                        "The server reported that this did not finish cleanly."
                    OperationPhase.rejected ->
                        "The server did not accept this action. Nothing was changed."
                    OperationPhase.uncertain ->
                        "I lost contact after sending this. Check the guest in Proxmox " +
                            "before retrying: it may already have been applied."
                    OperationPhase.resolved -> "This action was resolved."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            operation.message?.let { message ->
                Text(message, style = MaterialTheme.typography.bodySmall)
            }
            if (settled || operation.phase == OperationPhase.uncertain) {
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        }
    }
}
