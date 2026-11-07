package com.prady.proxmie.data.notifications

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.domain.companion.BackupEvidence
import com.prady.proxmie.domain.companion.BriefBackupCoverage
import com.prady.proxmie.domain.notifications.AlertBackgroundReport
import com.prady.proxmie.domain.notifications.AlertBackgroundReportOutcome
import com.prady.proxmie.domain.notifications.AlertDeliveryPreferences
import com.prady.proxmie.domain.notifications.resultLabel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val REPORT_CONNECTION = "server-" + "a".repeat(32)
private val REPORT_OTHER = "server-" + "b".repeat(32)
private val REPORT_AT = Instant.parse("2026-11-06T12:00:00Z")

private class ReportStorage : SecureStorage {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

private class ReportDeliveryStore(
    var preferences: AlertDeliveryPreferences = AlertDeliveryPreferences(),
) : AlertDeliveryStore {
    override suspend fun load(): AlertDeliveryPreferences = preferences
    override suspend fun save(preferences: AlertDeliveryPreferences) {
        this.preferences = preferences
    }
    override suspend fun remove() {
        preferences = AlertDeliveryPreferences()
    }
}

private class ReportMemoryStore : AlertBackgroundReportStore {
    var report: AlertBackgroundReport? = null
    override suspend fun load(): AlertBackgroundReport? = report
    override suspend fun save(report: AlertBackgroundReport) {
        this.report = report
    }
    override suspend fun remove() {
        report = null
    }
}

private fun reportEvidence(
    complete: Boolean = true,
    fresh: Boolean = true,
) = BackupEvidence(
    connectionId = REPORT_CONNECTION,
    checkedAt = REPORT_AT,
    tasks = emptyList(),
    coverage = listOf(BriefBackupCoverage(complete = complete)),
    fresh = fresh,
)

class AlertBackgroundReportStoreTest {

    @Test
    fun everyReferenceOutcomeRoundTripsWithAnOldTimestamp() = runTest {
        val storage = ReportStorage()
        val store = SecureAlertBackgroundReportStore(storage)
        val old = AlertBackgroundReport(
            connectionId = REPORT_CONNECTION,
            checkedAt = Instant.parse("2020-01-02T03:04:05Z"),
            outcome = AlertBackgroundReportOutcome.Partial,
        )

        store.save(old)

        assertEquals(old, store.load())
        assertTrue(
            storage.values.getValue(SecureAlertBackgroundReportStore.Key)
                .contains("\"schemaVersion\":1"),
        )
        AlertBackgroundReportOutcome.entries.forEach { outcome ->
            val report = old.copy(outcome = outcome)
            store.remove()
            store.save(report)
            assertEquals(report, store.load())
        }
        store.remove()
        assertNull(store.load())
    }

    @Test
    fun invalidSchemaOwnerTimestampAndOutcomeAreRejected() = runTest {
        val storage = ReportStorage()
        val store = SecureAlertBackgroundReportStore(storage)
        val key = SecureAlertBackgroundReportStore.Key
        val invalid = listOf(
            "{}",
            "{\"schemaVersion\":2,\"connectionId\":\"$REPORT_CONNECTION\",\"checkedAt\":\"2026-11-06T12:00:00Z\",\"outcome\":\"checked\"}",
            "{\"schemaVersion\":1,\"connectionId\":\"server-zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz\",\"checkedAt\":\"2026-11-06T12:00:00Z\",\"outcome\":\"checked\"}",
            "{\"schemaVersion\":1,\"connectionId\":\"$REPORT_CONNECTION\",\"checkedAt\":\"not-a-time\",\"outcome\":\"checked\"}",
            "{\"schemaVersion\":1,\"connectionId\":\"$REPORT_CONNECTION\",\"checkedAt\":\"2026-11-06T12:00:00Z\",\"outcome\":\"skipped\"}",
        )
        invalid.forEach { raw ->
            storage.values[key] = raw
            assertFailsWith<IllegalArgumentException>(raw) { store.load() }
        }
    }

    @Test
    fun savePreservesACorruptOrFutureRecordForRecovery() = runTest {
        val storage = ReportStorage()
        val store = SecureAlertBackgroundReportStore(storage)
        val corrupt = "{\"schemaVersion\":99,\"private\":\"keep\"}"
        storage.values[SecureAlertBackgroundReportStore.Key] = corrupt

        assertFailsWith<IllegalArgumentException> {
            store.save(
                AlertBackgroundReport(
                    connectionId = REPORT_CONNECTION,
                    checkedAt = REPORT_AT,
                    outcome = AlertBackgroundReportOutcome.Checked,
                ),
            )
        }
        assertEquals(corrupt, storage.values[SecureAlertBackgroundReportStore.Key])
    }

    @Test
    fun savingRejectsAForeignOwnerShape() = runTest {
        val store = SecureAlertBackgroundReportStore(ReportStorage())
        assertFailsWith<IllegalArgumentException> {
            store.save(
                AlertBackgroundReport(
                    connectionId = "server-not-hex",
                    checkedAt = REPORT_AT,
                    outcome = AlertBackgroundReportOutcome.Checked,
                ),
            )
        }
    }

    @Test
    fun resultLabelsMatchTheReferenceCopy() {
        assertEquals("Server and backup tasks checked", AlertBackgroundReportOutcome.Checked.resultLabel())
        assertEquals("Checked with limited backup visibility", AlertBackgroundReportOutcome.Partial.resultLabel())
        assertEquals("Sign-in needed; open the connection settings", AlertBackgroundReportOutcome.SignIn.resultLabel())
        assertEquals("Server unreachable from this device", AlertBackgroundReportOutcome.Unreachable.resultLabel())
        assertEquals(
            "Notification settings or history need attention",
            AlertBackgroundReportOutcome.Settings.resultLabel(),
        )
        assertEquals("Check could not finish; try Check now", AlertBackgroundReportOutcome.Failed.resultLabel())
    }
}

class BackgroundCheckReportTest {

    @Test
    fun disabledOrChangedServerDoesNotOverwriteTheLastReport() = runTest {
        val reports = ReportMemoryStore()
        val delivery = ReportDeliveryStore(
            AlertDeliveryPreferences(
                connectionId = REPORT_CONNECTION,
                enabled = true,
                backgroundEnabled = false,
            ),
        )

        persistBackgroundReport(delivery, reports, REPORT_CONNECTION, AlertBackgroundOutcome.Checked, REPORT_AT)
        assertNull(reports.report)

        delivery.preferences = delivery.preferences.copy(
            connectionId = REPORT_OTHER,
            backgroundEnabled = true,
        )
        persistBackgroundReport(delivery, reports, REPORT_CONNECTION, AlertBackgroundOutcome.Partial, REPORT_AT)
        assertNull(reports.report)

        delivery.preferences = delivery.preferences.copy(connectionId = REPORT_CONNECTION)
        persistBackgroundReport(delivery, reports, REPORT_CONNECTION, AlertBackgroundOutcome.Partial, REPORT_AT)
        val saved = assertNotNull(reports.report)
        assertEquals(REPORT_CONNECTION, saved.connectionId)
        assertEquals(REPORT_AT, saved.checkedAt)
        assertEquals(AlertBackgroundReportOutcome.Partial, saved.outcome)
    }

    @Test
    fun skippedWorkNeverWritesAReport() = runTest {
        val reports = ReportMemoryStore()
        val delivery = ReportDeliveryStore(
            AlertDeliveryPreferences(
                connectionId = REPORT_CONNECTION,
                enabled = true,
                backgroundEnabled = true,
            ),
        )

        persistBackgroundReport(delivery, reports, REPORT_CONNECTION, AlertBackgroundOutcome.Skipped, REPORT_AT)

        assertNull(reports.report)
    }

    @Test
    fun checkedNeedsFreshInventoryAndCompleteBackupVisibility() {
        assertEquals(
            AlertBackgroundOutcome.Checked,
            backgroundCheckOutcome(
                AlertMonitorState(
                    inventoryFresh = true,
                    backup = reportEvidence(),
                ),
            ),
        )
        assertEquals(
            AlertBackgroundOutcome.Partial,
            backgroundCheckOutcome(
                AlertMonitorState(
                    inventoryFresh = true,
                    backup = reportEvidence(complete = false),
                ),
            ),
        )
        assertEquals(
            AlertBackgroundOutcome.Partial,
            backgroundCheckOutcome(
                AlertMonitorState(
                    inventoryFresh = true,
                    backup = reportEvidence(fresh = false),
                ),
            ),
        )
        assertEquals(
            AlertBackgroundOutcome.Partial,
            backgroundCheckOutcome(AlertMonitorState(inventoryFresh = true)),
        )
    }

    @Test
    fun unreachableAndSettingsTakePrecedenceOverBackupCoverage() {
        assertEquals(
            AlertBackgroundOutcome.Unreachable,
            backgroundCheckOutcome(AlertMonitorState(inventoryFresh = false, backup = reportEvidence())),
        )
        assertEquals(
            AlertBackgroundOutcome.Settings,
            backgroundCheckOutcome(
                AlertMonitorState(
                    inventoryFresh = true,
                    backup = reportEvidence(),
                    problem = "The alert history could not be saved on this device.",
                ),
            ),
        )
    }
}
