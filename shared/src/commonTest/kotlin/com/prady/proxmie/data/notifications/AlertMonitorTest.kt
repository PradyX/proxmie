package com.prady.proxmie.data.notifications

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.prady.proxmie.cache.AppDatabase
import com.prady.proxmie.core.common.DispatcherProvider
import com.prady.proxmie.core.database.ApiCache
import com.prady.proxmie.core.database.CacheStore
import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.data.inventory.InventoryReadCoordinator
import com.prady.proxmie.data.inventory.InventoryRepository
import com.prady.proxmie.data.inventory.ResourceParser
import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.notifications.AlertCode
import com.prady.proxmie.domain.notifications.AlertNotification
import com.prady.proxmie.domain.notifications.AlertNotificationDelivery
import com.prady.proxmie.domain.notifications.HealthPolicy
import com.prady.proxmie.domain.notifications.NotificationCategory
import com.prady.proxmie.domain.notifications.NotificationPreferences
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val NOW = Instant.parse("2026-11-05T12:00:00Z")

private fun tickingClock(): () -> Instant {
    var at = NOW
    return {
        at.also { at += 1.seconds }
    }
}

private class TestMemoryStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

private class TestPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

private object TestDispatchers : DispatcherProvider {
    override val main = Dispatchers.Unconfined
    override val io = Dispatchers.Unconfined
    override val default = Dispatchers.Unconfined
    override val unconfined = Dispatchers.Unconfined
}

private class RecordingDelivery : AlertNotificationDelivery {
    val posted = mutableListOf<AlertNotification>()
    override fun post(notification: AlertNotification) {
        posted += notification
    }
}

private fun inventoryPayload() = buildJsonArray {
    add(
        buildJsonObject {
            put("id", "node/pve1")
            put("type", "node")
            put("node", "pve1")
            put("status", "online")
            put("maxcpu", 4)
        },
    )
    add(
        buildJsonObject {
            put("id", "storage/pve1/local")
            put("type", "storage")
            put("node", "pve1")
            put("storage", "local")
            put("status", "available")
            put("disk", 95)
            put("maxdisk", 100)
        },
    )
}

private fun preferences(
    muted: Set<NotificationCategory> = emptySet(),
    quietHours: Boolean = false,
) = NotificationPreferences(
    mutedCategories = muted,
    quietHours = quietHours,
    quietStartMinutes = 12 * 60,
    quietEndMinutes = 13 * 60,
    health = HealthPolicy(
        storagePressure = true,
        storagePercent = 90,
        samples = 2,
    ),
)

@OptIn(ExperimentalCoroutinesApi::class)
class AlertMonitorTest {

    private suspend fun connected(transport: FakeProxmoxTransport): LiveConnectionController {
        val live = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(TestMemoryStorage(), Json),
        )
        assertTrue(
            live.connectAndSave(
                name = "Home lab",
                primary = ServerAddress.parse("https://pve.lab:8006"),
                kind = AddressKind.local,
                localBackup = null,
                credential = ApiToken("root@pve!companion", "synthetic-not-a-real-token"),
                approvedFingerprint = null,
            ),
        )
        return live
    }

    private fun cache(): ApiCache {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        return ApiCache(CacheStore(AppDatabase(driver)), Json, TestDispatchers) { 1_700_000_000_000L }
    }

    private fun monitor(
        live: LiveConnectionController,
        transport: FakeProxmoxTransport,
        memory: TestPreferences,
        history: OperationHistoryStore,
        delivery: AlertNotificationDelivery,
        scope: kotlinx.coroutines.CoroutineScope,
        inventoryClock: () -> Instant = { NOW },
    ) = AlertMonitor(
        live = live,
        inventory = InventoryReadCoordinator(
            InventoryRepository(
                transport,
                ResourceParser(),
                cache(),
                clock = inventoryClock,
            ),
            clock = { inventoryClock().toEpochMilliseconds() },
        ),
        preferencesStore = NotificationPreferencesStore(memory),
        alertStore = AlertStore(memory),
        historyStore = history,
        delivery = delivery,
        dispatchers = TestDispatchers,
        now = { NOW },
        minuteOfDay = { 12 * 60 },
        pollInterval = 1.hours,
        inventoryTtl = kotlin.time.Duration.ZERO,
        scope = scope,
    )

    @Test
    fun backgroundObservationPersistsAnAlertAndDoesNotPostItAgainAfterRestart() = runTest {
        val transport = FakeProxmoxTransport(inventoryPayload())
        val live = connected(transport)
        val saved = assertNotNull(live.state.value.saved)
        val memory = TestPreferences()
        NotificationPreferencesStore(memory).save(saved.id, preferences())
        val history = OperationHistoryStore()
        val delivery = RecordingDelivery()
        val first = monitor(
            live,
            transport,
            memory,
            history,
            delivery,
            this,
            inventoryClock = tickingClock(),
        )

        first.start()
        runCurrent()
        first.observeOnce()
        runCurrent()

        assertEquals(1, first.state.value.alerts.size)
        assertEquals(AlertCode.StoragePressure, first.state.value.alerts.single().code)
        assertEquals(1, delivery.posted.size)
        assertEquals(saved.id, delivery.posted.single().connectionId)
        assertEquals(AlertNotification.ChannelId, delivery.posted.single().channelId)
        assertTrue(first.isRunning)
        first.stop()
        assertFalse(first.isRunning)

        val reopenedDelivery = RecordingDelivery()
        val reopened = monitor(live, transport, memory, history, reopenedDelivery, this)
        reopened.start()
        runCurrent()

        assertEquals(1, reopened.state.value.alerts.size)
        assertTrue(reopenedDelivery.posted.isEmpty(), "the persisted occurrence must not re-fire")
        reopened.stop()
    }

    @Test
    fun aVisibleNotificationsSurfaceSuppressesTheOsPostButKeepsTheLedger() = runTest {
        val transport = FakeProxmoxTransport(inventoryPayload())
        val live = connected(transport)
        val saved = assertNotNull(live.state.value.saved)
        val memory = TestPreferences()
        NotificationPreferencesStore(memory).save(saved.id, preferences())
        val delivery = RecordingDelivery()
        val monitor = monitor(
            live,
            transport,
            memory,
            OperationHistoryStore(),
            delivery,
            this,
            inventoryClock = tickingClock(),
        )

        monitor.setVisible(true)
        monitor.start()
        runCurrent()
        monitor.observeOnce()
        runCurrent()

        assertEquals(1, monitor.state.value.alerts.size)
        assertTrue(delivery.posted.isEmpty())
        monitor.stop()

        val reopenedDelivery = RecordingDelivery()
        val reopened = monitor(live, transport, memory, OperationHistoryStore(), reopenedDelivery, this)
        reopened.start()
        runCurrent()
        assertTrue(reopenedDelivery.posted.isEmpty(), "a foreground-seen alert must not post on close")
        reopened.stop()
    }

    @Test
    fun suppressionAndPreferenceReloadFollowTheSameEvaluatorDecision() = runTest {
        val transport = FakeProxmoxTransport(inventoryPayload())
        val live = connected(transport)
        val saved = assertNotNull(live.state.value.saved)
        val memory = TestPreferences()
        val preferenceStore = NotificationPreferencesStore(memory)
        preferenceStore.save(saved.id, preferences(muted = setOf(NotificationCategory.Resources)))
        val delivery = RecordingDelivery()
        val monitor = monitor(
            live,
            transport,
            memory,
            OperationHistoryStore(),
            delivery,
            this,
            inventoryClock = tickingClock(),
        )

        monitor.start()
        runCurrent()
        monitor.observeOnce()
        runCurrent()
        assertTrue(monitor.state.value.alerts.isEmpty())
        assertTrue(delivery.posted.isEmpty())

        // Quiet hours suppress a warning too, and neither state nor delivery changes.
        preferenceStore.save(saved.id, preferences(quietHours = true))
        monitor.reloadPreferences()
        runCurrent()
        assertTrue(monitor.state.value.alerts.isEmpty())
        assertTrue(delivery.posted.isEmpty())

        preferenceStore.save(saved.id, preferences())
        monitor.reloadPreferences()
        runCurrent()
        assertEquals(1, monitor.state.value.alerts.size)
        assertEquals(1, delivery.posted.size)
        monitor.stop()
    }

    @Test
    fun stoppingCancelsObservationAndAnUnconnectedAppNeverReadsTheServer() = runTest {
        val transport = FakeProxmoxTransport(inventoryPayload())
        val unconnected = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(TestMemoryStorage(), Json),
        )
        val idle = monitor(
            unconnected,
            transport,
            TestPreferences(),
            OperationHistoryStore(),
            RecordingDelivery(),
            this,
        )
        idle.start()
        runCurrent()
        assertEquals(0, transport.resourcesCalls)
        idle.stop()

        val live = connected(transport)
        val saved = assertNotNull(live.state.value.saved)
        val memory = TestPreferences()
        NotificationPreferencesStore(memory).save(saved.id, preferences())
        val connectedMonitor = monitor(
            live,
            transport,
            memory,
            OperationHistoryStore(),
            RecordingDelivery(),
            this,
        )
        connectedMonitor.start()
        runCurrent()
        val reads = transport.resourcesCalls
        connectedMonitor.stop()
        advanceTimeBy(2.minutes)
        runCurrent()
        assertEquals(reads, transport.resourcesCalls)
        assertFalse(connectedMonitor.isRunning)
    }
}
