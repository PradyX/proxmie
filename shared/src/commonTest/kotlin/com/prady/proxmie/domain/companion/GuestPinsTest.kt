package com.prady.proxmie.domain.companion

import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.ResourceMetrics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val OTHER = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

private fun guest(
    id: Long,
    status: GuestStatus = GuestStatus.running,
    connectionId: String = CONNECTION,
) = LiveGuest(
    connectionId = connectionId,
    id = id,
    kind = GuestKind.vm,
    node = "pve1",
    name = "guest-$id",
    status = status,
    template = false,
    metrics = ResourceMetrics(),
)

class GuestPinKeyTest {

    @Test
    fun aKeyRoundTripsFluttersServerRouteShape() {
        val key = GuestPinKey(CONNECTION, "vm-100")
        assertEquals("$CONNECTION/vm-100", key.key)
        assertEquals(key, GuestPinKey.parse(key.key))
    }

    @Test
    fun malformedKeysAreRejected() {
        assertNull(GuestPinKey.parse(""))
        assertNull(GuestPinKey.parse("vm-100"))
        assertNull(GuestPinKey.parse("$CONNECTION/vm-100/extra"))
        assertNull(GuestPinKey.parse("server-short/vm-100"))
        assertNull(GuestPinKey.parse("$CONNECTION/"))
        assertNull(
            GuestPinKey.parse(
                "$CONNECTION/" + "r".repeat(GuestPinKey.MaxRouteLength + 1),
            ),
        )
        assertNull(GuestPinKey.parse("other-" + "a".repeat(32) + "/vm-100"))
    }
}

class ResolvePinsTest {

    @Test
    fun pinsResolveAgainstTheInventoryAndStaleOnesStayVisible() {
        val pins = setOf(
            GuestPinKey(CONNECTION, "vm-100").key,
            GuestPinKey(CONNECTION, "vm-101").key,
            GuestPinKey(CONNECTION, "vm-999").key,
            GuestPinKey(OTHER, "vm-200").key,
            "garbage",
        )
        val resolved = resolvePins(pins, CONNECTION, listOf(guest(101), guest(100)))

        assertEquals(listOf(100L, 101L), resolved.guests.map { it.id })
        assertEquals(listOf("vm-999"), resolved.stale.map { it.routeId })
        assertEquals(2, resolved.running)
    }

    @Test
    fun withoutAConnectionNothingResolves() {
        val resolved = resolvePins(
            setOf(GuestPinKey(CONNECTION, "vm-100").key),
            null,
            listOf(guest(100)),
        )
        assertTrue(resolved.guests.isEmpty())
        assertTrue(resolved.stale.isEmpty())
        assertEquals(0, resolved.running)
    }

    @Test
    fun aStoppedPinIsNotCountedAsRunning() {
        val resolved = resolvePins(
            setOf(GuestPinKey(CONNECTION, "vm-100").key),
            CONNECTION,
            listOf(guest(100, status = GuestStatus.stopped)),
        )
        assertEquals(1, resolved.guests.size)
        assertEquals(0, resolved.running)
    }
}
