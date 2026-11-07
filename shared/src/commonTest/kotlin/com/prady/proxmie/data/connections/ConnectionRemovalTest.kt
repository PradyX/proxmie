package com.prady.proxmie.data.connections

import com.prady.proxmie.data.changes.CloudInitPresetStore
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.data.notifications.AlertBackgroundReportStore
import com.prady.proxmie.data.notifications.AlertDeliveryStore
import com.prady.proxmie.data.notifications.AlertStore
import com.prady.proxmie.data.notifications.NotificationPreferencesStore
import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.data.storage.RestoreJournal
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.notifications.AlertBackgroundReport
import com.prady.proxmie.domain.notifications.AlertBackgroundReportOutcome
import com.prady.proxmie.domain.notifications.AlertDeliveryPreferences
import com.prady.proxmie.domain.connections.LiveConnectionState
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.notifications.AlertState
import com.prady.proxmie.domain.notifications.NotificationPreferences
import com.prady.proxmie.domain.operations.GuestAction
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val REMOVAL_PIN =
    "5c3f4286ef69fba4947ade638a6c058a6ae8a2637cabfe01c54319aca6cd25d7"

private class RemovalMemory : PreferenceStore {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

private class RemovalDeliveryStore : AlertDeliveryStore {
    var preferences = AlertDeliveryPreferences()
    override suspend fun load(): AlertDeliveryPreferences = preferences
    override suspend fun save(preferences: AlertDeliveryPreferences) {
        this.preferences = preferences
    }
    override suspend fun remove() {
        preferences = AlertDeliveryPreferences()
    }
}

private class RemovalReports : AlertBackgroundReportStore {
    var report: AlertBackgroundReport? = null
    override suspend fun load(): AlertBackgroundReport? = report
    override suspend fun save(report: AlertBackgroundReport) {
        this.report = report
    }
    override suspend fun remove() {
        report = null
    }
}

private class RemovalConnectionStore(private var profile: SavedConnection?) : ConnectionStore {
    var removed: String? = null

    override suspend fun load(): SavedConnection? = profile

    override suspend fun credentialFor(profile: SavedConnection): ConnectionCredential =
        ApiToken(profile.tokenId, "synthetic-not-a-real-token")

    override suspend fun save(profile: SavedConnection, credential: ConnectionCredential) {
        this.profile = profile
    }

    override suspend fun saveMetadata(profile: SavedConnection) {
        this.profile = profile
    }

    override suspend fun remove(id: String) {
        removed = id
        profile = null
    }
}

private fun removalSaved() = SavedConnection(
    id = "server-" + "a".repeat(32),
    name = "Home lab",
    primary = ServerAddress.parse("https://pve.lab:8006"),
    kind = AddressKind.other,
    tokenId = "root@pve!companion",
    primaryFingerprint = REMOVAL_PIN,
    autoConnect = true,
)

class ConnectionRemovalTest {

    @Test
    fun removalDeletesLocalRecordsBeforeTheSavedProfile() = runTest {
        val memory = RemovalMemory()
        val profile = removalSaved()
        val connectionStore = RemovalConnectionStore(profile)
        val live = LiveConnectionController(ProxmoxClient(FakeProxmoxTransport()), connectionStore)
        assertTrue(live.restore())

        val alerts = AlertStore(memory)
        val preferences = NotificationPreferencesStore(memory)
        val history = OperationHistoryStore(store = memory)
        val presets = CloudInitPresetStore(store = memory)
        val delivery = RemovalDeliveryStore().apply {
            this.preferences = AlertDeliveryPreferences(
                connectionId = profile.id,
                enabled = true,
            )
        }
        val reports = RemovalReports().apply {
            report = AlertBackgroundReport(
                connectionId = profile.id,
                checkedAt = Instant.parse("2026-11-06T12:00:00Z"),
                outcome = AlertBackgroundReportOutcome.Checked,
            )
        }
        alerts.save(profile.id, AlertState())
        preferences.save(profile.id, NotificationPreferences.Default)
        history.record(
            HistoryEntry.power(
                id = "removal-history",
                at = Instant.parse("2026-11-06T12:00:00Z"),
                serverName = "Home lab",
                guestName = "web",
                action = GuestAction.shutdown,
                phase = OperationPhase.succeeded,
            ),
        )
        history.persist()

        val failure = ConnectionRemoval(
            live = live,
            alerts = alerts,
            preferences = preferences,
            delivery = delivery,
            reports = reports,
            history = history,
            restoreJournal = RestoreJournal(memory),
            presets = presets,
        ).remove()

        assertNull(failure)
        assertNull(connectionStore.load())
        assertEquals(profile.id, connectionStore.removed)
        assertTrue(AlertStore.key(profile.id) !in memory.values)
        assertTrue(NotificationPreferencesStore.key(profile.id) !in memory.values)
        assertEquals(AlertDeliveryPreferences(), delivery.preferences)
        assertNull(reports.report)
        assertTrue(history.entries.value.isEmpty())
        assertEquals(LiveConnectionState(), live.state.value)
    }
}
