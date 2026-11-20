package com.prady.proxmie.domain.history

import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.changes.GuestConfiguration
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.operations.GuestTarget
import kotlin.test.Test
import kotlin.test.assertEquals

private val DIGEST = "a".repeat(40)
private val VM = GuestTarget("conn-1", "pve1", GuestKind.vm, 100)

private fun configuration(pending: List<Any?>): GuestConfiguration =
    GuestConfiguration.parse(
        VM,
        mapOf(
            "configuration" to mapOf(
                "digest" to DIGEST,
                "name" to "web",
                "memory" to 4096,
                "tags" to "prod",
            ),
            "pending" to pending,
            "current" to mapOf("vmid" to 100, "status" to "running", "name" to "web"),
            "permissions" to mapOf("/vms/100" to mapOf("VM.Config.Memory" to 1)),
        ),
    )

class ChangeCheckVerdictTest {

    /**
     * A running guest holds a write it cannot take yet in `pending` until its
     * next start. That is the reviewed change being applied, not a mismatch.
     */
    @Test
    fun aChangeWaitingForTheNextStartIsApplied() {
        val read = configuration(pending = listOf(mapOf("key" to "memory", "pending" to 4096)))
        assertEquals(
            ChangeCheckVerdict.applied,
            readbackVerdict(
                GuestChangeKind.edit,
                mapOf("digest" to DIGEST, "memory" to 4096),
                read,
            ),
        )
    }

    @Test
    fun aPendingValueThatContradictsTheReviewIsAMismatch() {
        val read = configuration(pending = listOf(mapOf("key" to "memory", "pending" to 2048)))
        assertEquals(
            ChangeCheckVerdict.mismatch,
            readbackVerdict(
                GuestChangeKind.edit,
                mapOf("digest" to DIGEST, "memory" to 4096),
                read,
            ),
        )
    }
}
