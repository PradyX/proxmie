package com.prady.proxmie.data.notifications

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.notifications.Alert
import com.prady.proxmie.domain.notifications.AlertCode
import com.prady.proxmie.domain.notifications.AlertDeliveryPolicy
import com.prady.proxmie.domain.notifications.AlertDeliveryPreferences
import com.prady.proxmie.domain.notifications.AlertNotification
import com.prady.proxmie.domain.notifications.AlertNotificationDelivery
import com.prady.proxmie.domain.notifications.alertBackgroundInterval
import com.prady.proxmie.domain.notifications.toNotification
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

private val DELIVERY_CONNECTION = "server-" + "a".repeat(32)
private val OTHER_CONNECTION = "server-" + "b".repeat(32)
private val DELIVERY_AT = Instant.parse("2026-11-06T12:00:00Z")

private class GateMemoryStorage : SecureStorage {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

private class MemoryDeliveryStore(
    var preferences: AlertDeliveryPreferences = AlertDeliveryPreferences(),
) : AlertDeliveryStore {
    var saved: AlertDeliveryPreferences? = null
    var failLoad = false

    override suspend fun load(): AlertDeliveryPreferences {
        if (failLoad) throw IllegalStateException("unreadable")
        return preferences
    }

    override suspend fun save(preferences: AlertDeliveryPreferences) {
        this.preferences = preferences
        saved = preferences
    }

    override suspend fun remove() {
        preferences = AlertDeliveryPreferences()
    }
}

private class FakeNativeDelivery : AlertNotificationDelivery {
    override val supported: Boolean = true
    var granted: Boolean = true
    var permissionRequests: Int = 0
    var previews: Int = 0
    val posted = mutableListOf<AlertNotification>()

    override suspend fun permission(): Boolean = granted

    override suspend fun requestPermission(): Boolean {
        permissionRequests++
        return granted
    }

    override suspend fun post(notification: AlertNotification) {
        posted += notification
    }

    override suspend fun preview() {
        previews++
    }
}

private fun deliveryAlert(connectionId: String = DELIVERY_CONNECTION) = Alert(
    id = "storage:pve1:local@1",
    key = "storage:pve1:local",
    code = AlertCode.StoragePressure,
    subject = "local on pve1",
    detail = "local is 95% full.",
    at = DELIVERY_AT,
).toNotification(connectionId)

private suspend fun connectedLive(storage: SecureStorage = GateMemoryStorage()): LiveConnectionController {
    val live = LiveConnectionController(
        ProxmoxClient(FakeProxmoxTransport()),
        SecureConnectionStore(storage, Json),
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

class AlertDeliveryPreferencesTest {

    @Test
    fun theRecordRoundTripsTheReferenceFieldsAndDefaults() {
        val preferences = AlertDeliveryPreferences(
            connectionId = DELIVERY_CONNECTION,
            enabled = true,
            backgroundEnabled = true,
            backgroundIntervalMinutes = 15,
            backgroundGeneration = 4,
        )

        assertEquals(preferences, AlertDeliveryPreferences.decode(preferences.encode()))
        assertEquals(
            AlertDeliveryPreferences(),
            AlertDeliveryPreferences.decode(AlertDeliveryPreferences().encode()),
        )
    }

    @Test
    fun schemaOneLoadsWithBackgroundOffAndRejectsOwnerlessDelivery() {
        val old = """{"schemaVersion":1,"connectionId":"$DELIVERY_CONNECTION","enabled":true}"""
        val decoded = AlertDeliveryPreferences.decode(old)

        assertTrue(decoded.enabled)
        assertFalse(decoded.backgroundEnabled)
        assertEquals(30, decoded.backgroundIntervalMinutes)

        for (raw in listOf(
            "{}",
            "{",
            """{"schemaVersion":3,"enabled":false}""",
            """{"schemaVersion":2,"enabled":true,"connectionId":null}""",
            """{"schemaVersion":2,"enabled":true,"connectionId":"$DELIVERY_CONNECTION","backgroundEnabled":true,"backgroundIntervalMinutes":20}""",
            """{"schemaVersion":2,"enabled":true,"connectionId":"$DELIVERY_CONNECTION","backgroundEnabled":true,"backgroundGeneration":-1}""",
            """{"schemaVersion":2,"enabled":true,"connectionId":"server-zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"}""",
        )) {
            assertFailsWith<IllegalArgumentException>(raw) {
                AlertDeliveryPreferences.decode(raw)
            }
        }
    }

    @Test
    fun theSecureStoreVerifiesWritesAndDeletesTheRecord() = runTest {
        val storage = GateMemoryStorage()
        val store = SecureAlertDeliveryStore(storage)
        val preferences = AlertDeliveryPreferences(
            connectionId = DELIVERY_CONNECTION,
            enabled = true,
            backgroundEnabled = true,
        )

        assertEquals(AlertDeliveryPreferences(), store.load())
        store.save(preferences)
        assertEquals(preferences, store.load())
        store.remove()
        assertEquals(AlertDeliveryPreferences(), store.load())

        storage.values[SecureAlertDeliveryStore.Key] = "{not-json"
        val failure = runCatching { store.load() }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun schedulingUsesTheReferenceFifteenThirtySixtyBuckets() {
        assertEquals(15, alertBackgroundInterval(5))
        assertEquals(15, alertBackgroundInterval(15))
        assertEquals(30, alertBackgroundInterval(16))
        assertEquals(30, alertBackgroundInterval(30))
        assertEquals(60, alertBackgroundInterval(31))
        assertEquals(60, alertBackgroundInterval(120))
    }
}

class AlertDeliveryPolicyTest {

    private val notification = deliveryAlert()

    @Test
    fun systemAlertsOffAndPermissionDenialBothSuppressPosting() {
        val enabled = AlertDeliveryPreferences(connectionId = DELIVERY_CONNECTION, enabled = true)

        assertFalse(
            AlertDeliveryPolicy.admits(
                notification = notification,
                preferences = enabled.copy(enabled = false),
                permission = true,
                currentConnectionId = DELIVERY_CONNECTION,
                visible = false,
                headless = false,
            ),
        )
        assertFalse(
            AlertDeliveryPolicy.admits(
                notification = notification,
                preferences = enabled,
                permission = false,
                currentConnectionId = DELIVERY_CONNECTION,
                visible = false,
                headless = false,
            ),
        )
    }

    @Test
    fun aBackgroundEventRequiresBackgroundMonitoringAndTheSameSavedServer() {
        val enabled = AlertDeliveryPreferences(connectionId = DELIVERY_CONNECTION, enabled = true)

        assertFalse(
            AlertDeliveryPolicy.admits(
                notification = notification,
                preferences = enabled,
                permission = true,
                currentConnectionId = DELIVERY_CONNECTION,
                visible = false,
                headless = true,
            ),
        )
        assertTrue(
            AlertDeliveryPolicy.admits(
                notification = notification,
                preferences = enabled.copy(backgroundEnabled = true),
                permission = true,
                currentConnectionId = DELIVERY_CONNECTION,
                visible = false,
                headless = true,
            ),
        )
        assertFalse(
            AlertDeliveryPolicy.admits(
                notification = notification,
                preferences = enabled.copy(backgroundEnabled = true),
                permission = true,
                currentConnectionId = OTHER_CONNECTION,
                visible = false,
                headless = true,
            ),
        )
    }

    @Test
    fun aVisibleInboxSuppressesTheForegroundOsPost() {
        assertTrue(
            AlertDeliveryPolicy.admits(
                notification = notification,
                preferences = AlertDeliveryPreferences(
                    connectionId = DELIVERY_CONNECTION,
                    enabled = true,
                ),
                permission = true,
                currentConnectionId = DELIVERY_CONNECTION,
                visible = false,
                headless = false,
            ),
        )
        assertFalse(
            AlertDeliveryPolicy.admits(
                notification = notification,
                preferences = AlertDeliveryPreferences(
                    connectionId = DELIVERY_CONNECTION,
                    enabled = true,
                ),
                permission = true,
                currentConnectionId = DELIVERY_CONNECTION,
                visible = true,
                headless = false,
            ),
        )
    }
}

class PreferenceGatedDeliveryTest {

    @Test
    fun offAndForeignServerChoicesSuppressTheNativePost() = runTest {
        val native = FakeNativeDelivery()
        val store = MemoryDeliveryStore()
        val live = connectedLive()
        val gate = PreferenceGatedAlertNotificationDelivery(native, store, live, headless = false)

        gate.post(deliveryAlert())
        assertTrue(native.posted.isEmpty())

        store.preferences = AlertDeliveryPreferences(
            connectionId = OTHER_CONNECTION,
            enabled = true,
        )
        gate.post(deliveryAlert())
        assertTrue(native.posted.isEmpty())
    }

    @Test
    fun permissionDenialPreservesTheChoiceButSuppressesThePost() = runTest {
        val native = FakeNativeDelivery().apply { granted = false }
        val store = MemoryDeliveryStore(
            AlertDeliveryPreferences(connectionId = DELIVERY_CONNECTION, enabled = true),
        )
        val live = connectedLive()
        val gate = PreferenceGatedAlertNotificationDelivery(native, store, live, headless = false)

        gate.post(deliveryAlert())

        assertTrue(native.posted.isEmpty())
        assertTrue(store.preferences.enabled)
        assertEquals(DELIVERY_CONNECTION, store.preferences.connectionId)
    }

    @Test
    fun backgroundOffSuppressesAQueuedEventUntilMonitoringIsEnabled() = runTest {
        val native = FakeNativeDelivery()
        val live = connectedLive()
        val owner = live.state.value.saved!!.id
        val store = MemoryDeliveryStore(
            AlertDeliveryPreferences(connectionId = owner, enabled = true),
        )
        val gate = PreferenceGatedAlertNotificationDelivery(native, store, live, headless = true)

        gate.post(deliveryAlert(owner))
        assertTrue(native.posted.isEmpty())

        store.preferences = store.preferences.copy(backgroundEnabled = true)
        gate.post(deliveryAlert(owner))

        assertEquals(1, native.posted.size)
        assertEquals("proxmie.health", native.posted.single().channelId)
        assertEquals("Proxmie · Health", native.posted.single().title)
        assertEquals(
            "A new observed event is in your inbox. Open Proxmie to review it.",
            native.posted.single().body,
        )
        assertEquals(owner, native.posted.single().tag)
    }
}
