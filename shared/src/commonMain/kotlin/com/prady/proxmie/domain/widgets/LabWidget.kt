package com.prady.proxmie.domain.widgets

import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.connections.LivePhase
import com.prady.proxmie.domain.inventory.LiveInventory
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Instant

/**
 * The Android home-screen widget's display projection, 1:1 with Flutter's
 * schema-1 lab snapshot (`lab_snapshot.dart`). It carries only what the widget
 * renders: the owned connection, its display name, a freshness state, the
 * VM/LXC counts, the attention count and the check time. No credentials,
 * transport handles or raw failures cross this boundary.
 *
 * The state rules mirror Flutter: a blocked sign-in is `unavailable`, a
 * verified foreground read is `observed`, and anything else is `lastKnown`.
 * Missing evidence is never turned into zero counts.
 */
enum class LabWidgetStatus {
    observed,
    lastKnown,
    unavailable,
}

data class LabWidgetSnapshot(
    val connectionId: String,
    val name: String,
    val status: LabWidgetStatus,
    val checkedAt: Instant?,
    val running: Int?,
    val stopped: Int?,
    val unknown: Int?,
    val partial: Boolean,
    val attention: Int?,
) {
    /**
     * A fresh session that has not read the server yet must not replace the
     * persisted last-known widget record with an empty placeholder. Flutter's
     * `labSnapshotIsPlaceholder` skips this exact shape.
     */
    val isPlaceholder: Boolean
        get() = status == LabWidgetStatus.lastKnown && checkedAt == null
}

/**
 * Builds the widget projection from the same live connection and shared
 * inventory read the app already owns. [attention] is the app's current active
 * alert count; it is only claimed when the inventory was verified.
 */
fun labWidgetSnapshot(
    live: LiveConnectionState,
    inventory: LiveInventory?,
    inventoryFresh: Boolean,
    attention: Int?,
): LabWidgetSnapshot? {
    val saved = live.saved ?: return null
    val problem = live.failure?.problem
    val blocked = !saved.autoConnect || (problem != null && problem in BlockingProblems)
    val matching = !blocked && inventory?.connectionId == saved.id
    val verified = matching &&
        live.phase == LivePhase.connected &&
        live.verification?.activeUrl == inventory?.sourceUrl &&
        inventoryFresh
    return LabWidgetSnapshot(
        connectionId = saved.id,
        name = saved.name.displayText(),
        status = when {
            blocked -> LabWidgetStatus.unavailable
            verified -> LabWidgetStatus.observed
            else -> LabWidgetStatus.lastKnown
        },
        checkedAt = inventory?.checkedAt?.takeIf { matching },
        running = inventory?.running?.takeIf { matching },
        stopped = inventory?.stopped?.takeIf { matching },
        unknown = inventory?.unknown?.takeIf { matching },
        partial = matching && inventory?.partial == true,
        attention = attention?.takeIf { verified },
    )
}

/** Schema-1 wire form read by the Android provider. Values are already bounded. */
fun LabWidgetSnapshot.encode(): String = buildJsonObject {
    put("schema", 1)
    put("connectionId", connectionId)
    put("name", name)
    put("status", status.wire)
    putNumber("checkedAt", checkedAt?.toEpochMilliseconds())
    putNumber("running", running)
    putNumber("stopped", stopped)
    putNumber("unknown", unknown)
    putNumber("attention", attention)
    put("partial", partial)
}.toString()

private val LabWidgetStatus.wire: String
    get() = when (this) {
        LabWidgetStatus.observed -> "observed"
        LabWidgetStatus.lastKnown -> "lastKnown"
        LabWidgetStatus.unavailable -> "unavailable"
    }

private fun kotlinx.serialization.json.JsonObjectBuilder.putNumber(key: String, value: Number?) {
    if (value == null) put(key, JsonNull) else put(key, value)
}

/** Strips control characters and caps the name, like Flutter's `_displayName`. */
private fun String.displayText(): String {
    val clean = filter { it.code >= 0x20 && it.code != 0x7f }
    return clean.take(80)
}

private val BlockingProblems = setOf(
    ConnectionProblem.authentication,
    ConnectionProblem.permission,
    ConnectionProblem.certificate,
    ConnectionProblem.certificateChanged,
)

/**
 * Platform seam for the widget record. Android renders its AppWidgets from
 * this; desktop and iOS have no widget host in this port and use the no-op.
 */
interface LabWidgetPublisher {
    fun publish(snapshot: LabWidgetSnapshot?)
}

object NoopLabWidgetPublisher : LabWidgetPublisher {
    override fun publish(snapshot: LabWidgetSnapshot?) = Unit
}

expect fun platformLabWidgetPublisher(): LabWidgetPublisher
