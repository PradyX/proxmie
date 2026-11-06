package com.prady.proxmie.domain.companion

import kotlinx.serialization.Serializable
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * A user-authored maintenance window: device-local for one saved connection,
 * honest about its own expiry, and a note rather than server-side state.
 * Parsing is 1:1 with Flutter's `MaintenanceWindow.parse`: a blank or oversized
 * title, an expiry that is not in the future, a start at or after the expiry,
 * more than ten steps and a step over 120 characters are all refused instead
 * of guessed.
 */
enum class MaintenanceStatus { Scheduled, Active, Expired }

@Serializable
data class StoredMaintenanceStep(
    val id: String,
    val text: String,
    val done: Boolean = false,
)

@Serializable
data class StoredMaintenanceWindow(
    val id: String,
    val title: String,
    val note: String? = null,
    /** Epoch milliseconds, so the document has no platform time dependency. */
    val startsAt: Long? = null,
    val expiresAt: Long,
    val steps: List<StoredMaintenanceStep> = emptyList(),
)

data class MaintenanceStep(
    val id: String,
    val text: String,
    val done: Boolean = false,
) {
    fun toggled(): MaintenanceStep = copy(done = !done)
}

data class MaintenanceWindow(
    val id: String,
    val title: String,
    val note: String?,
    /** Null means the window is active immediately, as in Flutter. */
    val startsAt: Instant?,
    val expiresAt: Instant,
    val steps: List<MaintenanceStep> = emptyList(),
) {
    fun statusAt(now: Instant): MaintenanceStatus = when {
        now >= expiresAt -> MaintenanceStatus.Expired
        startsAt != null && now < startsAt -> MaintenanceStatus.Scheduled
        else -> MaintenanceStatus.Active
    }

    val doneSteps: Int get() = steps.count { it.done }

    fun withSteps(steps: List<MaintenanceStep>): MaintenanceWindow = copy(steps = steps)

    fun toStored(): StoredMaintenanceWindow = StoredMaintenanceWindow(
        id = id,
        title = title,
        note = note,
        startsAt = startsAt?.toEpochMilliseconds(),
        expiresAt = expiresAt.toEpochMilliseconds(),
        steps = steps.map { StoredMaintenanceStep(it.id, it.text, it.done) },
    )

    companion object {
        const val MaxWindows = 5
        const val MaxSteps = 10
        const val MaxTitle = 80
        const val MaxNote = 400
        const val MaxStepText = 120
        const val MaxIdLength = 40

        /**
         * Validates exactly what the user typed. [now] gates a new expiry; a
         * loaded window keeps its stored dates even when it has expired.
         */
        fun parse(
            id: String,
            title: String,
            note: String?,
            startsAt: Instant?,
            expiresAt: Instant,
            now: Instant,
            steps: List<String>,
        ): MaintenanceWindow? {
            if (id.isEmpty() || id.length > MaxIdLength) return null
            val cleanTitle = cleanText(title, MaxTitle) ?: return null
            if (expiresAt <= now) return null
            if (startsAt != null && startsAt >= expiresAt) return null
            val cleanNote = note?.let { cleanText(it, MaxNote) ?: return null }
            val parsedSteps = mutableListOf<MaintenanceStep>()
            for (raw in steps) {
                if (raw.isBlank()) continue
                val clean = cleanText(raw, MaxStepText) ?: return null
                parsedSteps += MaintenanceStep(newStepId(), clean)
                if (parsedSteps.size > MaxSteps) return null
            }
            return MaintenanceWindow(
                id = id,
                title = cleanTitle,
                note = cleanNote,
                startsAt = startsAt,
                expiresAt = expiresAt,
                steps = parsedSteps,
            )
        }

        /** Rebuilds a stored window, keeping its id and dates. */
        fun fromStored(stored: StoredMaintenanceWindow): MaintenanceWindow? {
            if (stored.id.isEmpty() || stored.id.length > MaxIdLength) return null
            val title = cleanText(stored.title, MaxTitle) ?: return null
            val note = stored.note?.let { cleanText(it, MaxNote) ?: return null }
            if (stored.steps.size > MaxSteps) return null
            val expires = Instant.fromEpochMilliseconds(stored.expiresAt)
            val starts = stored.startsAt?.let { Instant.fromEpochMilliseconds(it) }
            if (starts != null && starts >= expires) return null
            val steps = stored.steps.map { step ->
                if (step.id.isEmpty() || step.id.length > MaxIdLength) return null
                val text = cleanText(step.text, MaxStepText) ?: return null
                MaintenanceStep(step.id, text, step.done)
            }
            return MaintenanceWindow(
                id = stored.id,
                title = title,
                note = note,
                startsAt = starts,
                expiresAt = expires,
                steps = steps,
            )
        }

        fun newId(now: Instant): String =
            "m" + now.toEpochMilliseconds().toString(36) + "-" +
                Random.nextInt(0, 1 shl 30).toString(36)

        private fun newStepId(): String =
            "s" + Random.nextInt(0, 1 shl 30).toString(36)

        internal fun cleanText(value: String, max: Int): String? {
            val clean = value.replace(CONTROL, " ").trim()
            if (clean.isEmpty() || clean.length > max) return null
            return clean
        }

        private val CONTROL = Regex("[\\u0000-\\u001f\\u007f]")
    }
}

/**
 * The compact expiry sentence Home shows. Times are UTC because the shared
 * layer has no platform time-zone formatter; Flutter shows a local clock.
 */
fun maintenanceExpiryLabel(window: MaintenanceWindow, now: Instant): String {
    val clock = utcClock(window.expiresAt)
    return when (window.statusAt(now)) {
        MaintenanceStatus.Expired ->
            "Expired ${spanText(now - window.expiresAt)} ago (was due $clock UTC)"
        MaintenanceStatus.Scheduled -> {
            val start = window.startsAt ?: window.expiresAt
            "Starts in ${spanText(start - now)}, expires in " +
                "${spanText(window.expiresAt - now)} (at $clock UTC)"
        }
        MaintenanceStatus.Active ->
            "Expires in ${spanText(window.expiresAt - now)} (at $clock UTC)"
    }
}

private fun spanText(duration: Duration): String {
    val days = duration.inWholeDays
    val hours = duration.inWholeHours % 24
    val minutes = duration.inWholeMinutes % 60
    return when {
        days > 0 -> "$days d $hours h"
        hours > 0 -> "$hours h $minutes min"
        else -> "$minutes min"
    }
}

private fun utcClock(instant: Instant): String {
    val text = instant.toString()
    val start = text.indexOf('T')
    if (start < 0 || text.length < start + 6) return text
    return text.substring(start + 1, start + 6)
}
