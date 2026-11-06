package com.prady.proxmie.domain.widgets

import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.BackupEvidence
import com.prady.proxmie.domain.companion.BackupEvidenceReason
import com.prady.proxmie.domain.companion.BriefBackupCoverage
import com.prady.proxmie.domain.companion.BriefBackupTask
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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val CONNECTION = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val OTHER = "server-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
private const val FINGERPRINT = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val SOURCE = "https://pve.lab:8006"
private val NOW = Instant.parse("2026-11-06T12:00:00Z")
private const val GIB = 1_073_741_824L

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

private fun connected(
    name: String = "Home lab",
    autoConnect: Boolean = true,
) = LiveConnectionState(
    saved = saved(name, autoConnect),
    phase = LivePhase.connected,
    verification = verification(),
)

private fun guest(
    id: Long,
    status: GuestStatus,
    kind: GuestKind = GuestKind.vm,
    name: String = "guest-$id",
    template: Boolean = false,
    cpu: Double? = null,
    memory: Long? = null,
    maxMemory: Long? = null,
) = LiveGuest(
    connectionId = CONNECTION,
    id = id,
    kind = kind,
    node = "pve1",
    name = name,
    status = status,
    template = template,
    metrics = ResourceMetrics(cpu = cpu, memory = memory, maxMemory = maxMemory),
)

private fun inventory(
    connectionId: String = CONNECTION,
    checkedAt: Instant = NOW,
    guests: List<LiveGuest> = emptyList(),
) = LiveInventory(
    connectionId = connectionId,
    sourceUrl = SOURCE,
    checkedAt = checkedAt,
    nodes = emptyList(),
    guests = guests,
    skippedRows = 0,
)

private fun task(
    result: String,
    guestId: Long?,
    startedAt: Instant = NOW - 1.hours,
    node: String = "pve1",
    durationSeconds: Long? = 60,
) = BriefBackupTask(
    startedAt = startedAt,
    node = node,
    result = result,
    durationSeconds = durationSeconds,
    guestId = guestId,
)

private fun evidence(
    connectionId: String = CONNECTION,
    fresh: Boolean = true,
    tasks: List<BriefBackupTask> = emptyList(),
    coverage: List<BriefBackupCoverage> = listOf(BriefBackupCoverage(complete = true)),
    reason: BackupEvidenceReason? = null,
) = BackupEvidence(
    connectionId = connectionId,
    checkedAt = NOW,
    tasks = tasks,
    coverage = coverage,
    fresh = fresh,
    reason = reason,
)

private fun projection(
    inventory: LiveInventory? = inventory(),
    fresh: Boolean = true,
    backup: BackupEvidence? = null,
    live: LiveConnectionState = connected(),
) = assertNotNull(homeWidgetProjection(live, inventory, fresh, 2, backup))

class HomeWidgetsTest {

    @Test
    fun anEmptyFreshReadIsAnObservedEmptyFavoritesListAndAnUnknownBackup() {
        val snapshot = projection(inventory = inventory())

        assertEquals(LabWidgetStatus.observed, snapshot.favorites.status)
        assertEquals(NOW, snapshot.favorites.checkedAt)
        assertEquals(emptyList(), snapshot.favorites.guests)
        assertFalse(snapshot.favorites.truncated)
        val backup = assertNotNull(snapshot.backup.evidence)
        assertEquals("unknown", backup.status)
        assertEquals("unknown", backup.coverage)
        assertNull(backup.reason)
        assertNull(backup.guestId)
    }

    @Test
    fun favoritesSortByKindAndIdExcludeTemplatesAndOnlyCarryLiveUsage() {
        val snapshot = projection(
            inventory = inventory(
                guests = listOf(
                    guest(10, GuestStatus.running, cpu = 0.25, memory = 1 * GIB, maxMemory = 2 * GIB),
                    guest(2, GuestStatus.stopped, kind = GuestKind.container),
                    guest(3, GuestStatus.running, cpu = 0.5, memory = 2 * GIB, maxMemory = 4 * GIB),
                    guest(1, GuestStatus.running, template = true),
                    guest(4, GuestStatus.unknown),
                ),
            ),
        )
        val rows = assertNotNull(snapshot.favorites.guests)

        assertEquals(listOf("container-2", "vm-3", "vm-4", "vm-10"), rows.map { it.id })
        assertEquals("vm-3", rows[1].id)
        assertEquals(0.5, rows[1].cpu)
        assertEquals(2 * GIB, rows[1].memory)
        assertEquals(4 * GIB, rows[1].maxMemory)
        assertNull(rows[0].cpu)
        assertNull(rows[0].memory)
        assertEquals("stopped", rows[0].status)
    }

    @Test
    fun aStaleReadKeepsRowsButMarksTheProjectionLastKnown() {
        val snapshot = projection(inventory = inventory(guests = listOf(guest(7, GuestStatus.running))), fresh = false)

        assertEquals(LabWidgetStatus.lastKnown, snapshot.favorites.status)
        assertEquals(NOW, snapshot.favorites.checkedAt)
        assertEquals(listOf("vm-7"), snapshot.favorites.guests?.map { it.id })
        assertEquals(LabWidgetStatus.lastKnown, snapshot.backup.status)
    }

    @Test
    fun favoriteRowsAreBoundedToTheSnapshotGuestLimitAndFlagTruncation() {
        val guests = (1L..151L).map { guest(it, GuestStatus.stopped) }
        val snapshot = projection(inventory = inventory(guests = guests))

        assertEquals(HomeWidgetGuestLimit, snapshot.favorites.guests?.size)
        assertTrue(snapshot.favorites.truncated)
        assertEquals("vm-150", snapshot.favorites.guests?.last()?.id)
    }

    @Test
    fun foreignInventoryCarriesNoRowsForEitherWidget() {
        val snapshot = projection(inventory = inventory(connectionId = OTHER, guests = listOf(guest(1, GuestStatus.running))))

        assertEquals(LabWidgetStatus.lastKnown, snapshot.favorites.status)
        assertNull(snapshot.favorites.checkedAt)
        assertNull(snapshot.favorites.guests)
        assertFalse(snapshot.favorites.truncated)
        assertNull(snapshot.backup.evidence)
    }

    @Test
    fun aBlockedSignInIsUnavailableAndCarriesNoRows() {
        val blocked = LiveConnectionState(
            saved = saved(),
            phase = LivePhase.failed,
            failure = ConnectionFailure(ConnectionProblem.authentication, "Synthetic"),
        )
        val snapshot = projection(
            inventory = inventory(guests = listOf(guest(1, GuestStatus.running))),
            live = blocked,
        )

        assertEquals(LabWidgetStatus.unavailable, snapshot.favorites.status)
        assertNull(snapshot.favorites.guests)
        assertNull(snapshot.backup.evidence)
    }

    @Test
    fun aRunningBackupWinsAndResolvesTheGuestNameFromInventory() {
        val snapshot = projection(
            inventory = inventory(
                guests = listOf(
                    guest(5, GuestStatus.running, name = "db"),
                    guest(7, GuestStatus.stopped, name = "web"),
                ),
            ),
            backup = evidence(
                tasks = listOf(
                    task("running", guestId = 5, startedAt = NOW - 10.minutes, node = "pve2", durationSeconds = 300),
                    task("succeeded", guestId = 7, startedAt = NOW - 2.hours),
                ),
            ),
        )
        val backup = assertNotNull(snapshot.backup.evidence)

        assertEquals("running", backup.status)
        assertEquals("vm-5", backup.guestId)
        assertEquals("db", backup.guestName)
        assertEquals("pve2", backup.node)
        assertEquals(NOW - 10.minutes, backup.startedAt)
        assertEquals(NOW - 10.minutes + 300.seconds, backup.endedAt)
        assertEquals(300L, backup.durationSeconds)
        assertEquals("complete", backup.coverage)
        assertNull(backup.reason)
        assertEquals(NOW, backup.checkedAt)
    }

    @Test
    fun warningResultsAndPartialCoverageAreKeptVerbatim() {
        val snapshot = projection(
            inventory = inventory(guests = listOf(guest(7, GuestStatus.stopped, name = "web"))),
            backup = evidence(
                tasks = listOf(task("warning", guestId = 7, startedAt = NOW - 1.hours)),
                coverage = listOf(BriefBackupCoverage(complete = false)),
            ),
        )
        val backup = assertNotNull(snapshot.backup.evidence)

        assertEquals("warning", backup.status)
        assertEquals("partial", backup.coverage)
        assertEquals("web", backup.guestName)
    }

    @Test
    fun aFailedRefreshKeepsTheLastTaskButSaysItWasUnreachable() {
        val snapshot = projection(
            inventory = inventory(guests = listOf(guest(7, GuestStatus.stopped))),
            backup = evidence(
                fresh = false,
                tasks = listOf(task("succeeded", guestId = 7)),
                reason = BackupEvidenceReason.unreachable,
            ),
        )
        val backup = assertNotNull(snapshot.backup.evidence)

        assertEquals("succeeded", backup.status)
        assertEquals("unreachable", backup.reason)
        assertEquals("complete", backup.coverage)
        assertEquals("vm-7", backup.guestId)
    }

    @Test
    fun foreignBackupEvidenceIsNeverShownAsThisConnectionsResult() {
        val snapshot = projection(
            inventory = inventory(),
            backup = evidence(connectionId = OTHER, tasks = listOf(task("succeeded", guestId = 7))),
        )
        val backup = assertNotNull(snapshot.backup.evidence)

        assertEquals("unknown", backup.status)
        assertEquals("unknown", backup.coverage)
        assertNull(backup.guestId)
        assertNull(backup.checkedAt)
    }

    @Test
    fun aPermissionDeniedBackupReadEmitsThePermissionState() {
        val snapshot = projection(
            inventory = inventory(),
            backup = evidence(
                fresh = false,
                tasks = emptyList(),
                coverage = emptyList(),
                reason = BackupEvidenceReason.permission,
            ),
        )
        val backup = assertNotNull(snapshot.backup.evidence)

        assertEquals("unavailable", backup.status)
        assertEquals("permission", backup.reason)
        assertEquals("unknown", backup.coverage)
        assertNull(backup.guestId)
        assertNull(backup.startedAt)
        val encoded = Json.parseToJsonElement(snapshot.encode()).jsonObject["backup"]!!.jsonObject
        assertEquals("unavailable", encoded["status"]!!.jsonPrimitive.content)
        assertEquals("permission", encoded["reason"]!!.jsonPrimitive.content)
    }

    @Test
    fun anUnreachableBackupReadStaysUnreachable() {
        val snapshot = projection(
            inventory = inventory(),
            backup = evidence(
                fresh = false,
                tasks = emptyList(),
                coverage = emptyList(),
                reason = BackupEvidenceReason.unreachable,
            ),
        )
        val backup = assertNotNull(snapshot.backup.evidence)

        assertEquals("unavailable", backup.status)
        assertEquals("unreachable", backup.reason)
        assertEquals("unknown", backup.coverage)
    }

    @Test
    fun schemaThreeCarriesFavoritesBackupAndExplicitRetentionNulls() {
        val snapshot = projection(
            inventory = inventory(guests = listOf(guest(5, GuestStatus.running, name = "db", cpu = 0.5))),
            backup = evidence(tasks = listOf(task("running", guestId = 5))),
        )
        val encoded = Json.parseToJsonElement(snapshot.encode()).jsonObject

        assertEquals(3, encoded["schema"]!!.jsonPrimitive.int)
        assertEquals(CONNECTION, encoded["connectionId"]!!.jsonPrimitive.content)
        assertEquals("observed", encoded["status"]!!.jsonPrimitive.content)
        assertEquals(1, encoded["guests"]!!.jsonArray.size)
        assertEquals("vm-5", encoded["guests"]!!.jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals(0.5, encoded["guests"]!!.jsonArray[0].jsonObject["cpu"]!!.jsonPrimitive.content.toDouble())
        assertEquals(false, encoded["guestsTruncated"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("running", encoded["backup"]!!.jsonObject["status"]!!.jsonPrimitive.content)
        assertEquals("vm-5", encoded["backup"]!!.jsonObject["guestId"]!!.jsonPrimitive.content)

        val retained = projection(
            inventory = inventory(connectionId = OTHER),
            backup = evidence(tasks = listOf(task("running", guestId = 5))),
        )
        val empty = Json.parseToJsonElement(retained.encode()).jsonObject
        assertEquals(JsonNull, empty["guests"])
        assertEquals(JsonNull, empty["backup"])
    }
}
