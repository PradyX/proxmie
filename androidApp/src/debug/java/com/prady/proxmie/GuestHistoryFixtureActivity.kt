package com.prady.proxmie

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.presentation.screens.operations.GuestChangeHistory
import com.prady.proxmie.presentation.theme.ProxmieTheme
import kotlin.time.Instant

/**
 * Debug-only proof surface. It renders the production history block with
 * in-memory records; it never reads or writes the operation ledger.
 */
class GuestHistoryFixtureActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ProxmieTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Box(
                        Modifier.fillMaxSize().padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            modifier = Modifier
                                .widthIn(max = 760.dp)
                                .fillMaxWidth()
                                .height(504.dp),
                            shape = RoundedCornerShape(28.dp),
                            tonalElevation = 6.dp,
                        ) {
                            Column(
                                Modifier.padding(
                                    start = 20.dp,
                                    top = 8.dp,
                                    end = 20.dp,
                                    bottom = 18.dp,
                                ),
                            ) {
                                Text(
                                    "Configuration",
                                    style = MaterialTheme.typography.titleLarge,
                                )
                                Spacer(Modifier.height(16.dp))
                                GuestChangeHistory(records = fixtureRecords)
                                Spacer(Modifier.weight(1f))
                                Text(
                                    "Proxmie does not change guest permissions, hookscripts or " +
                                        "hardware this build cannot validate.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private val fixtureRecords = listOf(
    HistoryEntry.change(
        id = "fixture-applied",
        at = Instant.parse("2026-11-09T10:00:00Z"),
        serverName = "Home lab",
        guestName = "heimdall-dashboard",
        guestId = 101,
        kind = GuestChangeKind.edit,
        phase = OperationPhase.succeeded,
    ),
    HistoryEntry.change(
        id = "fixture-running",
        at = Instant.parse("2026-11-09T10:01:00Z"),
        serverName = "Home lab",
        guestName = "heimdall-dashboard",
        guestId = 101,
        kind = GuestChangeKind.grow,
        phase = OperationPhase.running,
        message = "Applying the new total disk size.",
    ),
)
