package com.prady.proxmie.domain.widgets

import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.connections.LivePhase
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.ResourceMetrics
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val OTHER = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
private const val FINGERPRINT = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val SOURCE = "https://pve.lab:8006"
private val NOW = Instant.parse("2026-11-06T12:00:00Z")

private fun saved(name: String = "Home lab", autoConnect: Boolean = true) = SavedConnection(
    id = CONNECTION,
    name = name,
    primary = ServerAddress.parse(SOURCE),
    kind = AddressKind.local,
    tokenId = "root@pam!proxmie",
    primaryFingerprint = FINGERPRINT,
    autoConnect = autoConnect,
)

private fun verification(activeUrl: String = SOURCE) = ConnectionVerification(
    version = "9.1.2",
    release = "9.1",
    permissions = mapOf("/" to setOf("Sys.Audit")),
    checkedAt = NOW,
    activeUrl = activeUrl,
    certificate = CertificateDetails(
        fingerprint = FINGERPRINT,
        subject = "Synthetic test endpoint",
        issuer = "Synthetic test issuer",
        validFrom = NOW - 1.days,
        validUntil = NOW + 1.days,
    ),
)

private fun guest(id: Long, status: GuestStatus, template: Boolean = false) = LiveGuest(
    connectionId = CONNECTION,
    id = id,
    kind = GuestKind.vm,
    node = "pve1",
    name = "guest-$id",
    status = status,
    template = template,
    metrics = ResourceMetrics(),
)

private fun inventory(
    connectionId: String = CONNECTION,
    sourceUrl: String = SOURCE,
    checkedAt: Instant = NOW,
    guests: List<LiveGuest> = listOf(
        guest(1, GuestStatus.running),
        guest(2, GuestStatus.running),
        guest(3, GuestStatus.stopped),
        guest(4, GuestStatus.unknown),
        // Templates are never part of the visible counts.
        guest(5, GuestStatus.running, template = true),
    ),
    skippedRows: Int = 0,
) = LiveInventory(
    connectionId = connectionId,
    sourceUrl = sourceUrl,
    checkedAt = checkedAt,
    nodes = emptyList(),
    guests = guests,
    skippedRows = skippedRows,
)

class LabWidgetTest {

    @Test
    fun withoutASavedConnectionThereIsNoWidgetProjection() {
        assertNull(labWidgetSnapshot(LiveConnectionState(), inventory(), true, 2))
    }

    @Test
    fun aVerifiedForegroundReadPublishesCountsAttentionAndTime() {
        val snapshot = labWidgetSnapshot(
            live = LiveConnectionState(
                saved = saved(),
                phase = LivePhase.connected,
                verification = verification(),
            ),
            inventory = inventory(),
            inventoryFresh = true,
            attention = 3,
        )

        assertEquals(LabWidgetStatus.observed, snapshot?.status)
        assertEquals(CONNECTION, snapshot?.connectionId)
        assertEquals("Home lab", snapshot?.name)
        assertEquals(NOW, snapshot?.checkedAt)
        assertEquals(2, snapshot?.running)
        assertEquals(1, snapshot?.stopped)
        assertEquals(1, snapshot?.unknown)
        assertEquals(3, snapshot?.attention)
        assertFalse(snapshot?.partial == true)
        assertFalse(snapshot?.isPlaceholder == true)
    }

    @Test
    fun aStaleReadKeepsLastKnownCountsButNeverClaimsAttention() {
        val snapshot = labWidgetSnapshot(
            live = LiveConnectionState(
                saved = saved(),
                phase = LivePhase.connected,
                verification = verification(),
            ),
            inventory = inventory(),
            inventoryFresh = false,
            attention = 3,
        )

        assertEquals(LabWidgetStatus.lastKnown, snapshot?.status)
        assertEquals(NOW, snapshot?.checkedAt)
        assertEquals(2, snapshot?.running)
        assertNull(snapshot?.attention)
        assertFalse(snapshot?.isPlaceholder == true)
    }

    @Test
    fun aRouteSwitchIsLastKnownAndNotAnObservedClaim() {
        val snapshot = labWidgetSnapshot(
            live = LiveConnectionState(
                saved = saved(),
                phase = LivePhase.connected,
                verification = verification(activeUrl = "https://backup.lab:8006"),
            ),
            inventory = inventory(),
            inventoryFresh = true,
            attention = 1,
        )

        assertEquals(LabWidgetStatus.lastKnown, snapshot?.status)
        assertEquals(2, snapshot?.running)
        assertNull(snapshot?.attention)
    }

    @Test
    fun foreignOrUnreadEvidenceIsAPlaceholderRatherThanZero() {
        val foreign = labWidgetSnapshot(
            live = LiveConnectionState(saved = saved(), phase = LivePhase.connected),
            inventory = inventory(connectionId = OTHER),
            inventoryFresh = true,
            attention = 4,
        )
        assertEquals(LabWidgetStatus.lastKnown, foreign?.status)
        assertNull(foreign?.checkedAt)
        assertNull(foreign?.running)
        assertNull(foreign?.stopped)
        assertNull(foreign?.unknown)
        assertNull(foreign?.attention)
        assertFalse(foreign?.partial == true)
        assertTrue(foreign?.isPlaceholder == true)

        val unread = labWidgetSnapshot(
            live = LiveConnectionState(saved = saved(), phase = LivePhase.restoring),
            inventory = null,
            inventoryFresh = false,
            attention = 4,
        )
        assertEquals(LabWidgetStatus.lastKnown, unread?.status)
        assertNull(unread?.running)
        assertTrue(unread?.isPlaceholder == true)
    }

    @Test
    fun aBlockedConnectionIsUnavailableEvenWithLastEvidence() {
        val signedOut = labWidgetSnapshot(
            live = LiveConnectionState(
                saved = saved(),
                phase = LivePhase.failed,
                failure = ConnectionFailure(ConnectionProblem.authentication, "Synthetic"),
            ),
            inventory = inventory(),
            inventoryFresh = true,
            attention = 3,
        )
        assertEquals(LabWidgetStatus.unavailable, signedOut?.status)
        assertNull(signedOut?.checkedAt)
        assertNull(signedOut?.running)
        assertNull(signedOut?.attention)
        assertFalse(signedOut?.isPlaceholder == true)

        val manual = labWidgetSnapshot(
            live = LiveConnectionState(saved = saved(autoConnect = false)),
            inventory = null,
            inventoryFresh = false,
            attention = 0,
        )
        assertEquals(LabWidgetStatus.unavailable, manual?.status)
    }

    @Test
    fun aPartialReadIsFlaggedOnTheWidget() {
        val snapshot = assertNotNull(
            labWidgetSnapshot(
                live = LiveConnectionState(
                    saved = saved(),
                    phase = LivePhase.connected,
                    verification = verification(),
                ),
                inventory = inventory(skippedRows = 1),
                inventoryFresh = true,
                attention = 0,
            ),
        )

        assertTrue(snapshot.partial)
        assertEquals(0, snapshot.attention)
    }

    @Test
    fun namesAreBoundedAndControlCharactersAreStripped() {
        val snapshot = labWidgetSnapshot(
            live = LiveConnectionState(saved = saved(name = "Home\nlab"), phase = LivePhase.connected),
            inventory = inventory(),
            inventoryFresh = true,
            attention = 0,
        )

        assertEquals("Homelab", snapshot?.name)
    }

    @Test
    fun theWireFormCarriesSchemaFieldsAndExplicitNulls() {
        val snapshot = labWidgetSnapshot(
            live = LiveConnectionState(
                saved = saved(),
                phase = LivePhase.connected,
                verification = verification(),
            ),
            inventory = inventory(),
            inventoryFresh = true,
            attention = 3,
        )!!
        val encoded = Json.parseToJsonElement(snapshot.encode()).jsonObject
        assertEquals(1, encoded["schema"]!!.jsonPrimitive.int)
        assertEquals(CONNECTION, encoded["connectionId"]!!.jsonPrimitive.content)
        assertEquals("Home lab", encoded["name"]!!.jsonPrimitive.content)
        assertEquals("observed", encoded["status"]!!.jsonPrimitive.content)
        assertEquals(2, encoded["running"]!!.jsonPrimitive.int)
        assertEquals(3, encoded["attention"]!!.jsonPrimitive.int)
        assertEquals(false, encoded["partial"]!!.jsonPrimitive.content.toBoolean())

        val placeholder = labWidgetSnapshot(
            live = LiveConnectionState(saved = saved()),
            inventory = null,
            inventoryFresh = false,
            attention = 0,
        )!!
        val empty = Json.parseToJsonElement(placeholder.encode()).jsonObject
        assertEquals(JsonNull, empty["checkedAt"])
        assertEquals(JsonNull, empty["running"])
        assertEquals(JsonNull, empty["attention"])
        assertEquals("lastKnown", empty["status"]!!.jsonPrimitive.content)
    }
}
