package com.prady.proxmie.data.operations

import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.GuestOperation
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.testing.fixtureTaskId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant

private val TARGET = GuestTarget("conn-1", "pve1", GuestKind.vm, 100)
private val START = GuestAction.start
private val TASK = fixtureTaskId(TARGET, START)

private fun operation(taskId: String = TASK) = GuestOperation(
    id = "op-1",
    target = TARGET,
    guestName = "web",
    serverName = "Home lab",
    action = START,
    phase = OperationPhase.accepted,
    submittedAt = Instant.parse("2026-11-03T12:00:00Z"),
    fingerprint = "e".repeat(64),
    routes = listOf("https://pve.lab:8006"),
    taskId = taskId,
)

private fun currentState(
    status: String = "stopped",
    vmid: Long = 100,
    name: String? = "web",
    lock: Any? = null,
    template: Any? = null,
    ha: Any? = null,
): Map<String, Any?> = buildMap {
    put("vmid", vmid)
    put("status", status)
    if (name != null) put("name", name)
    if (lock != null) put("lock", lock)
    if (template != null) put("template", template)
    if (ha != null) put("ha", ha)
}

private fun preflight(
    power: Any? = 1,
    state: Map<String, Any?> = currentState(),
): Map<String, Any?> = mapOf(
    "permissions" to mapOf("/vms/100" to mapOf("VM.PowerMgmt" to power)),
    "current" to state,
)

class OperationParserTest {
    @Test
    fun acceptsATaskIdThatNamesThisGuestAndAction() {
        assertEquals(TASK, OperationParser.taskId(TASK, TARGET, START))
    }

    @Test
    fun rejectsTaskIdsThatDoNotMatchTheSubmission() {
        val wrongNode = TASK.replace(":pve1:", ":pve2:")
        val wrongAction = TASK.replace(":qmstart:", ":qmshutdown:")
        val wrongGuest = TASK.replace(":100:root", ":101:root")
        for (bad in listOf(
            "",
            "not-a-task",
            wrongNode,
            wrongAction,
            wrongGuest,
            TASK + ":extra",
            TASK.replace("UPID", "NOPE"),
            TASK.dropLast(1) + "root@pam",
        )) {
            assertFailsWith<ConnectionFailure> { OperationParser.taskId(bad, TARGET, START) }
                .also { assertEquals(ConnectionProblem.response, it.problem) }
        }
    }

    @Test
    fun preflightPassesWhenPermissionAndStateMatch() {
        OperationParser.preflight(preflight(), TARGET, START, "web")
        // Zero is an exact-path grant, not denial.
        OperationParser.preflight(preflight(power = 0), TARGET, START, "web")
    }

    @Test
    fun preflightRefusesWithoutPowerPermission() {
        for (power in listOf(null, 2, "1")) {
            val failure = assertFailsWith<ConnectionFailure> {
                OperationParser.preflight(
                    mapOf(
                        "permissions" to mapOf("/vms/100" to mapOf("VM.PowerMgmt" to power)),
                        "current" to currentState(),
                    ),
                    TARGET,
                    START,
                    "web",
                )
            }
            assertEquals(ConnectionProblem.permission, failure.problem)
        }
    }

    @Test
    fun preflightRefusesHaManagedGuests() {
        val failure = assertFailsWith<ConnectionFailure> {
            OperationParser.preflight(
                preflight(state = currentState(ha = mapOf("managed" to 1))),
                TARGET,
                START,
                "web",
            )
        }
        assertEquals(ConnectionProblem.unsupported, failure.problem)
    }

    @Test
    fun preflightRefusesAChangedOrLockedGuest() {
        val bad = listOf(
            currentState(status = "running"),
            currentState(lock = "backup"),
            currentState(template = 1),
            currentState(name = "other"),
            currentState(vmid = 101),
        )
        for (state in bad) {
            val failure = assertFailsWith<ConnectionFailure> {
                OperationParser.preflight(preflight(state = state), TARGET, START, "web")
            }
            assertEquals(ConnectionProblem.response, failure.problem)
        }
    }

    @Test
    fun taskStatusMapsRunningAndFinalStates() {
        val base = mapOf(
            "upid" to TASK,
            "node" to "pve1",
            "id" to 100,
            "type" to "qmstart",
        )
        assertEquals(
            OperationPhase.running,
            OperationParser.taskStatus(base + mapOf("status" to "running"), operation()),
        )
        assertEquals(
            OperationPhase.succeeded,
            OperationParser.taskStatus(
                base + mapOf("status" to "stopped", "exitstatus" to "OK"),
                operation(),
            ),
        )
        assertEquals(
            OperationPhase.failed,
            OperationParser.taskStatus(
                base + mapOf("status" to "stopped", "exitstatus" to "start failed"),
                operation(),
            ),
        )
    }

    @Test
    fun taskStatusRefusesUnknownOrForeignReceipts() {
        val base = mapOf(
            "upid" to TASK,
            "node" to "pve1",
            "id" to 100,
            "type" to "qmstart",
            "status" to "stopped",
            "exitstatus" to "OK",
        )
        for (bad in listOf(
            base + mapOf("status" to "queued"),
            base + mapOf("status" to "running", "exitstatus" to "OK"),
            base + mapOf("status" to "stopped", "exitstatus" to ""),
            base + mapOf("node" to "pve2"),
            base + mapOf("type" to "qmstop"),
            base + mapOf("upid" to "UPID:other"),
        )) {
            assertFailsWith<ConnectionFailure> { OperationParser.taskStatus(bad, operation()) }
        }
    }
}