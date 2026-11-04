package com.prady.proxmie.data.storage

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.storage.RestoreKind
import com.prady.proxmie.domain.storage.RestoreRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant

private const val TASK = "UPID:pve:0000ABCD:00000001:00000002:qmrestore:100:root@pam:"
private val NOW = Instant.parse("2026-11-04T12:00:00Z")

private fun record(
    kind: RestoreKind = RestoreKind.vm,
    vmid: Long = 100,
    phase: OperationPhase = OperationPhase.accepted,
    taskId: String? = TASK,
) = RestoreRecord(
    id = "restore-" + "a".repeat(32),
    connectionId = "server-" + "b".repeat(32),
    serverName = "Home lab",
    node = "pve",
    kind = kind,
    volume = "local:backup/vzdump-qemu-100.vma.zst",
    vmid = vmid,
    storage = "local-lvm",
    overwrite = false,
    phase = phase,
    submittedAt = NOW,
    fingerprint = "c".repeat(64),
    routes = listOf("https://pve.example:8006"),
    taskId = taskId,
)

class RestoreParserTest {

    @Test
    fun aTaskMustBelongToTheExactNodeKindAndId() {
        assertEquals(TASK, RestoreParser.taskId(TASK, "pve", RestoreKind.vm, 100))
        assertFailsWith<ConnectionFailure> {
            RestoreParser.taskId(TASK, "pve2", RestoreKind.vm, 100)
        }
        assertFailsWith<ConnectionFailure> {
            RestoreParser.taskId(TASK, "pve", RestoreKind.container, 100)
        }
        assertFailsWith<ConnectionFailure> {
            RestoreParser.taskId(TASK, "pve", RestoreKind.vm, 101)
        }
        assertFailsWith<ConnectionFailure> {
            RestoreParser.taskId(TASK.replace("qmrestore", "vzrestore"), "pve", RestoreKind.vm, 100)
        }
        assertFailsWith<ConnectionFailure> {
            RestoreParser.taskId("UPID:pve:0000ABCD:00000001:00000002:qmrestore:100:root@pam:/x", "pve", RestoreKind.vm, 100)
        }
    }

    @Test
    fun statusMustNameTheSameTaskAndUseDocumentedValues() {
        val vm = record()
        assertEquals(
            OperationPhase.running,
            RestoreParser.taskStatus(
                mapOf("upid" to TASK, "node" to "pve", "type" to "qmrestore", "status" to "running"),
                vm,
            ),
        )
        assertEquals(
            OperationPhase.succeeded,
            RestoreParser.taskStatus(
                mapOf(
                    "upid" to TASK,
                    "node" to "pve",
                    "type" to "qmrestore",
                    "status" to "stopped",
                    "exitstatus" to "OK",
                ),
                vm,
            ),
        )
        assertEquals(
            OperationPhase.failed,
            RestoreParser.taskStatus(
                mapOf(
                    "upid" to TASK,
                    "node" to "pve",
                    "type" to "qmrestore",
                    "status" to "stopped",
                    "exitstatus" to "restore failed",
                ),
                vm,
            ),
        )
    }

    @Test
    fun aMismatchedOrIncompleteStatusIsRefused() {
        val vm = record()
        val valid = mapOf(
            "upid" to TASK,
            "node" to "pve",
            "type" to "qmrestore",
            "status" to "stopped",
            "exitstatus" to "OK",
        )
        assertFailsWith<ConnectionFailure> {
            RestoreParser.taskStatus(valid + mapOf("node" to "pve2"), vm)
        }
        assertFailsWith<ConnectionFailure> {
            RestoreParser.taskStatus(valid + mapOf("type" to "vzrestore"), vm)
        }
        assertFailsWith<ConnectionFailure> {
            RestoreParser.taskStatus(valid + mapOf("exitstatus" to ""), vm)
        }
        assertFailsWith<ConnectionFailure> {
            RestoreParser.taskStatus(valid + mapOf("status" to "running"), vm)
        }
    }
}
