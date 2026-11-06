package com.prady.proxmie.domain.widgets

import com.prady.proxmie.domain.companion.BackupEvidence
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.connections.LiveConnectionState
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Flutter's `labSnapshotGuestLimit`; the widget record never grows past it. */
const val HomeWidgetGuestLimit = 150

/** One bounded, display-only guest row for the favorites widget. */
data class WidgetGuest(
    val id: String,
    val kind: String,
    val name: String,
    val status: String,
    val cpu: Double?,
    val memory: Long?,
    val maxMemory: Long?,
)

/** Flutter's favorites projection: the owned connection plus its guest rows. */
data class FavoritesWidgetSnapshot(
    val connectionId: String,
    val name: String,
    val status: LabWidgetStatus,
    val checkedAt: Instant?,
    val guests: List<WidgetGuest>?,
    val truncated: Boolean,
)

/** Flutter's observed-backup projection used by the backup widget. */
data class BackupWidgetEvidence(
    val status: String,
    val reason: String?,
    val coverage: String,
    val checkedAt: Instant?,
    val guestId: String?,
    val guestName: String?,
    val node: String?,
    val startedAt: Instant?,
    val endedAt: Instant?,
    val durationSeconds: Long?,
)

data class BackupWidgetSnapshot(
    val connectionId: String,
    val name: String,
    val status: LabWidgetStatus,
    val checkedAt: Instant?,
    val evidence: BackupWidgetEvidence?,
)

/**
 * One foreground widget projection, matching Flutter's single schema-3
 * snapshot. All three widgets read the same connection identity and check
 * time, so they can never disagree about which server or read they describe.
 */
data class HomeWidgetProjection(
    val lab: LabWidgetSnapshot,
    val favorites: FavoritesWidgetSnapshot,
    val backup: BackupWidgetSnapshot,
)

/**
 * Builds all three widget projections from the same live read. Favorites and
 * backup keep their last-known rows when the inventory is stale for the same
 * connection; a foreign connection or blocked sign-in carries no rows at all.
 */
fun homeWidgetProjection(
    live: LiveConnectionState,
    inventory: LiveInventory?,
    inventoryFresh: Boolean,
    attention: Int?,
    backup: BackupEvidence?,
): HomeWidgetProjection? {
    val lab = labWidgetSnapshot(live, inventory, inventoryFresh, attention) ?: return null
    val saved = live.saved ?: return null
    val matching = inventory != null && lab.checkedAt != null
    val allGuests = if (matching) {
        inventory!!.guests
            .filter { !it.template }
            .sortedWith(compareBy({ it.kind.name }, { it.id }))
    } else {
        emptyList()
    }
    return HomeWidgetProjection(
        lab = lab,
        favorites = FavoritesWidgetSnapshot(
            connectionId = saved.id,
            name = lab.name,
            status = lab.status,
            checkedAt = lab.checkedAt,
            guests = if (matching) allGuests.take(HomeWidgetGuestLimit).map { it.widgetGuest() } else null,
            truncated = matching && allGuests.size > HomeWidgetGuestLimit,
        ),
        backup = BackupWidgetSnapshot(
            connectionId = saved.id,
            name = lab.name,
            status = lab.status,
            checkedAt = lab.checkedAt,
            evidence = if (matching) backupEvidence(backup, inventory!!) else null,
        ),
    )
}

/** Schema-3 wire form read by every Android provider. */
fun HomeWidgetProjection.encode(): String = buildJsonObject {
    put("schema", 3)
    put("connectionId", lab.connectionId)
    put("name", lab.name)
    put("status", lab.status.widgetWireName)
    putNullableNumber("checkedAt", lab.checkedAt?.toEpochMilliseconds())
    putNullableNumber("running", lab.running)
    putNullableNumber("stopped", lab.stopped)
    putNullableNumber("unknown", lab.unknown)
    putNullableNumber("attention", lab.attention)
    put("partial", lab.partial)
    val rows = favorites.guests
    if (rows == null) {
        put("guests", JsonNull)
    } else {
        putJsonArray("guests") {
            rows.forEach { guest ->
                addJsonObject {
                    put("id", guest.id)
                    put("kind", guest.kind)
                    put("name", guest.name)
                    put("status", guest.status)
                    putNullableNumber("cpu", guest.cpu)
                    putNullableNumber("memory", guest.memory)
                    putNullableNumber("maxMemory", guest.maxMemory)
                }
            }
        }
    }
    put("guestsTruncated", favorites.truncated)
    val observed = backup.evidence
    if (observed == null) {
        put("backup", JsonNull)
    } else {
        putJsonObject("backup") {
            put("status", observed.status)
            put("reason", observed.reason)
            put("coverage", observed.coverage)
            putNullableNumber("checkedAt", observed.checkedAt?.toEpochMilliseconds())
            put("guestId", observed.guestId)
            put("guestName", observed.guestName)
            put("node", observed.node)
            putNullableNumber("startedAt", observed.startedAt?.toEpochMilliseconds())
            putNullableNumber("endedAt", observed.endedAt?.toEpochMilliseconds())
            putNullableNumber("durationSeconds", observed.durationSeconds)
        }
    }
}.toString()

/**
 * Port of Flutter's `_backupProjection`: a running task wins, otherwise the
 * newest finished task. Coverage is the evidence's own claim; a failed refresh
 * keeps the last task but says the read was unreachable. Foreign evidence is
 * dropped rather than shown as this connection's.
 */
private fun backupEvidence(evidence: BackupEvidence?, inventory: LiveInventory): BackupWidgetEvidence {
    val owned = evidence?.takeIf { it.connectionId == inventory.connectionId }
    if (owned == null) return BackupWidgetEvidence(
        status = "unknown",
        reason = null,
        coverage = "unknown",
        checkedAt = null,
        guestId = null,
        guestName = null,
        node = null,
        startedAt = null,
        endedAt = null,
        durationSeconds = null,
    )
    val current = owned.tasks
        .filter { it.result == "running" }
        .maxByOrNull { it.startedAt }
    val latest = owned.tasks
        .filter { it.result != "running" }
        .maxByOrNull { task ->
            task.durationSeconds?.let { task.startedAt + it.seconds } ?: task.startedAt
        }
    val chosen = current ?: latest
    val guest = chosen?.guestId?.let { id -> inventory.guests.firstOrNull { it.id == id } }
    val coverage = when {
        owned.coverage.isEmpty() -> "unknown"
        owned.coverage.all { it.complete } -> "complete"
        else -> "partial"
    }
    val reason = owned.reason?.wire ?: if (!owned.fresh) "unreachable" else null
    return BackupWidgetEvidence(
        status = chosen?.result ?: if (owned.reason != null) "unavailable" else "unknown",
        reason = reason,
        coverage = coverage,
        checkedAt = owned.checkedAt,
        guestId = guest?.routeId,
        guestName = guest?.name?.widgetText(80),
        node = chosen?.node?.widgetText(64),
        startedAt = chosen?.startedAt,
        endedAt = chosen?.durationSeconds?.let { chosen.startedAt + it.seconds },
        durationSeconds = chosen?.durationSeconds,
    )
}

private fun LiveGuest.widgetGuest(): WidgetGuest {
    val running = status == GuestStatus.running
    return WidgetGuest(
        id = routeId,
        kind = kind.name,
        name = name.widgetText(80),
        status = status.name,
        cpu = metrics.cpu?.takeIf { running && it.isFinite() }?.coerceIn(0.0, 1.0),
        memory = metrics.memory.takeIf { running },
        maxMemory = metrics.maxMemory.takeIf { running },
    )
}

private fun String.widgetText(max: Int): String {
    val clean = filter { it.code >= 0x20 && it.code != 0x7f }
    return clean.take(max)
}

private val LabWidgetStatus.widgetWireName: String
    get() = when (this) {
        LabWidgetStatus.observed -> "observed"
        LabWidgetStatus.lastKnown -> "lastKnown"
        LabWidgetStatus.unavailable -> "unavailable"
    }

private fun kotlinx.serialization.json.JsonObjectBuilder.putNullableNumber(
    key: String,
    value: Number?,
) {
    if (value == null) put(key, JsonNull) else put(key, value)
}

/**
 * Platform seam for the widget record. Android renders its AppWidgets from
 * this; desktop and iOS have no widget host in this port and use the no-op.
 */
interface HomeWidgetPublisher {
    fun publish(projection: HomeWidgetProjection?)
}

object NoopHomeWidgetPublisher : HomeWidgetPublisher {
    override fun publish(projection: HomeWidgetProjection?) = Unit
}

expect fun platformHomeWidgetPublisher(): HomeWidgetPublisher
