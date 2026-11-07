package com.prady.proxmie.domain.notifications

import kotlin.time.Instant

/**
 * The closed outcomes Flutter persists for an unattended check. `Skipped` is
 * deliberately absent: disabled work must not create a report.
 */
enum class AlertBackgroundReportOutcome(val wire: String) {
    Checked("checked"),
    Partial("partial"),
    SignIn("signIn"),
    Unreachable("unreachable"),
    Settings("settings"),
    Failed("failed"),
    ;

    companion object {
        fun fromWire(value: String): AlertBackgroundReportOutcome? =
            entries.firstOrNull { it.wire == value }
    }
}

/** One connection-owned result of the last background check. */
data class AlertBackgroundReport(
    val connectionId: String,
    val checkedAt: Instant,
    val outcome: AlertBackgroundReportOutcome,
)

/** Flutter's `_checkResult` copy, kept out of Compose for headless tests. */
fun AlertBackgroundReportOutcome.resultLabel(): String = when (this) {
    AlertBackgroundReportOutcome.Checked -> "Server and backup tasks checked"
    AlertBackgroundReportOutcome.Partial -> "Checked with limited backup visibility"
    AlertBackgroundReportOutcome.SignIn -> "Sign-in needed; open the connection settings"
    AlertBackgroundReportOutcome.Unreachable -> "Server unreachable from this device"
    AlertBackgroundReportOutcome.Settings ->
        "Notification settings or history need attention"
    AlertBackgroundReportOutcome.Failed -> "Check could not finish; try Check now"
}
