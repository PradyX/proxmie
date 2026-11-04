package com.prady.proxmie.data.changes

import com.prady.proxmie.domain.changes.TrackedTaskState
import com.prady.proxmie.domain.connections.ConnectionFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val TASK = "UPID:pve:0000ABCD:00000001:00000002:vzcreate:200:root@pam:"

private fun status(
    status: String? = "running",
    exit: String? = null,
    task: String = TASK,
    node: String = "pve",
    type: String = "vzcreate",
    id: Any = 200,
): Map<String, Any?> = buildMap {
    put("upid", task)
    put("node", node)
    put("type", type)
    put("id", id)
    put("status", status)
    if (exit != null) put("exitstatus", exit)
}

class TaskFollowParserTest {
    @Test
    fun aRunningTaskIsNotReportedAsDone() {
        assertEquals(
            TrackedTaskState.running,
            TaskFollowParser.status(status(), TASK, "pve", "vzcreate", 200),
        )
    }

    @Test
    fun aDefiniteStoppedOutcomeIsMappedWithoutGuessing() {
        assertEquals(
            TrackedTaskState.succeeded,
            TaskFollowParser.status(status("stopped", "OK"), TASK, "pve", "vzcreate", 200),
        )
        assertEquals(
            TrackedTaskState.failed,
            TaskFollowParser.status(
                status("stopped", "unable to create container"),
                TASK,
                "pve",
                "vzcreate",
                200,
            ),
        )
    }

    @Test
    fun aStoppedTaskWithoutAnOutcomeStaysUnreported() {
        assertEquals(
            TrackedTaskState.unreported,
            TaskFollowParser.status(status("stopped"), TASK, "pve", "vzcreate", 200),
        )
        assertEquals(
            TrackedTaskState.unreported,
            TaskFollowParser.status(status("stopped", ""), TASK, "pve", "vzcreate", 200),
        )
    }

    @Test
    fun aContradictoryOrMalformedStatusIsAnError() {
        assertFailsWith<ConnectionFailure> {
            TaskFollowParser.status(status("running", "OK"), TASK, "pve", "vzcreate", 200)
        }
        assertFailsWith<ConnectionFailure> {
            TaskFollowParser.status(status("unknown", "OK"), TASK, "pve", "vzcreate", 200)
        }
        assertFailsWith<ConnectionFailure> {
            TaskFollowParser.status(status(), TASK, "other", "vzcreate", 200)
        }
    }

    @Test
    fun aReceiptMustMatchThisGuestAndTaskType() {
        assertEquals(
            TASK,
            TaskFollowParser.receipt(TASK, "pve", "vzcreate", 200),
        )
        assertFailsWith<ConnectionFailure> {
            TaskFollowParser.receipt(TASK, "other", "vzcreate", 200)
        }
        assertFailsWith<ConnectionFailure> {
            TaskFollowParser.receipt(TASK, "pve", "qmcreate", 200)
        }
        assertFailsWith<ConnectionFailure> {
            TaskFollowParser.receipt(TASK, "pve", "vzcreate", 201)
        }
        assertFailsWith<ConnectionFailure> {
            TaskFollowParser.receipt(TASK + "\n", "pve", "vzcreate", 200)
        }
    }
}
