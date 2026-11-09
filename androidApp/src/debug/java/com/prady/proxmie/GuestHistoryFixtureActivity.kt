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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.history.ChangeCheckCopy
import com.prady.proxmie.domain.history.ChangeCheckVerdict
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
                                Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(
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
                                var records by remember { mutableStateOf(fixtureRecords) }
                                GuestChangeHistory(
                                    records = records,
                                    onCheck = { entry ->
                                        records = records.map {
                                            if (it.id != entry.id) return@map it
                                            when (entry.id) {
                                                "fixture-readback-mismatch" -> it.copy(
                                                    phase = OperationPhase.uncertain,
                                                    message = ChangeCheckCopy.mismatch,
                                                    checkVerdict = ChangeCheckVerdict.mismatch,
                                                )
                                                "fixture-readback-unreadable" -> it.copy(
                                                    phase = OperationPhase.uncertain,
                                                    message = ChangeCheckCopy.unreadable,
                                                    checkVerdict = ChangeCheckVerdict.unconfirmed,
                                                )
                                                else -> it.copy(
                                                    phase = OperationPhase.succeeded,
                                                    message = ChangeCheckCopy.applied,
                                                    checkVerdict = ChangeCheckVerdict.applied,
                                                )
                                            }
                                        }
                                    },
                                    onResolve = { entry ->
                                        records = records.map {
                                            if (it.id == entry.id) {
                                                it.copy(
                                                    phase = OperationPhase.resolved,
                                                    message = "Reviewed in Proxmox by you; success was not verified.",
                                                )
                                            } else {
                                                it
                                            }
                                        }
                                    },
                                )
                                Spacer(Modifier.height(16.dp))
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
        taskId = "UPID:pve1:0000ABCD:00000001:00000002:resize:101:root@pam:",
        targetNode = "pve1",
        guestKind = GuestKind.vm,
        connectionId = "fixture",
        expected = mapOf("disk" to "scsi0", "size" to "64G"),
    ),
    HistoryEntry.change(
        id = "fixture-uncertain",
        at = Instant.parse("2026-11-09T10:02:00Z"),
        serverName = "Home lab",
        guestName = "heimdall-dashboard",
        guestId = 101,
        kind = GuestChangeKind.snapshot,
        phase = OperationPhase.uncertain,
        message = "The outcome could not be confirmed. Reconnect and check again; " +
            "the action will not be resent.",
        taskId = "UPID:pve1:0000ABCD:00000001:00000003:qmsnapshot:101:root@pam:",
        targetNode = "pve1",
        guestKind = GuestKind.vm,
        connectionId = "fixture",
        expected = mapOf("snapname" to "before-upgrade"),
    ),
    HistoryEntry.change(
        id = "fixture-readback-mismatch",
        at = Instant.parse("2026-11-09T10:03:00Z"),
        serverName = "Home lab",
        guestName = "heimdall-dashboard",
        guestId = 101,
        kind = GuestChangeKind.grow,
        phase = OperationPhase.running,
        message = "Applying the new total disk size.",
        taskId = "UPID:pve1:0000ABCD:00000001:00000004:resize:101:root@pam:",
        targetNode = "pve1",
        guestKind = GuestKind.vm,
        connectionId = "fixture",
        expected = mapOf("disk" to "scsi0", "size" to "64G"),
    ),
    HistoryEntry.change(
        id = "fixture-readback-unreadable",
        at = Instant.parse("2026-11-09T10:04:00Z"),
        serverName = "Home lab",
        guestName = "heimdall-dashboard",
        guestId = 101,
        kind = GuestChangeKind.edit,
        phase = OperationPhase.running,
        message = "Applying the new configuration.",
        taskId = "UPID:pve1:0000ABCD:00000001:00000005:config:101:root@pam:",
        targetNode = "pve1",
        guestKind = GuestKind.vm,
        connectionId = "fixture",
        expected = mapOf("tags" to "prod"),
    ),
)
