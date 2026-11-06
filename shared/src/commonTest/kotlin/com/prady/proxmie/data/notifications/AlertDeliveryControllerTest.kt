package com.prady.proxmie.data.notifications

import com.prady.proxmie.core.common.DispatcherProvider
import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.notifications.AlertBackgroundScheduler
import com.prady.proxmie.domain.notifications.AlertDeliveryPreferences
import com.prady.proxmie.domain.notifications.AlertNotification
import com.prady.proxmie.domain.notifications.AlertNotificationDelivery
import com.prady.proxmie.domain.notifications.AlertPlatformCapabilities
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class ControllerStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) {
        values[key] = value
    }
    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

private class ControllerDeliveryStore : AlertDeliveryStore {
    var preferences = AlertDeliveryPreferences()
    override suspend fun load(): AlertDeliveryPreferences = preferences
    override suspend fun save(preferences: AlertDeliveryPreferences) {
        this.preferences = preferences
    }
    override suspend fun remove() {
        preferences = AlertDeliveryPreferences()
    }
}

private class ControllerNative : AlertNotificationDelivery {
    override val supported: Boolean = true
    var granted: Boolean = true
    var permissionRequests: Int = 0
    var cancellations: Int = 0
    override suspend fun permission(): Boolean = granted
    override suspend fun requestPermission(): Boolean {
        permissionRequests++
        return granted
    }
    override suspend fun post(notification: AlertNotification) = Unit
    override suspend fun preview() = Unit
    override suspend fun cancelAll() {
        cancellations++
    }
}

private class ControllerScheduler : AlertBackgroundScheduler {
    override val supported: Boolean = true
    val scheduled = mutableListOf<Int>()
    var checks: Int = 0
    var cancellations: Int = 0
    override suspend fun schedule(minutes: Int) {
        scheduled += minutes
    }
    override suspend fun checkNow() {
        checks++
    }
    override suspend fun cancel() {
        cancellations++
    }
}

private object ControllerDispatchers : DispatcherProvider {
    override val main = Dispatchers.Unconfined
    override val io = Dispatchers.Unconfined
    override val default = Dispatchers.Unconfined
    override val unconfined = Dispatchers.Unconfined
}

private suspend fun controllerLive(): LiveConnectionController {
    val live = LiveConnectionController(
        ProxmoxClient(FakeProxmoxTransport()),
        SecureConnectionStore(ControllerStorage(), Json),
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

private fun controllerCapabilities() = AlertPlatformCapabilities(
    systemAlerts = true,
    periodicWorker = true,
    whileRunningMonitor = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
class AlertDeliveryControllerTest {

    @Test
    fun enablingBackgroundAlsoEnablesAlertsRequestsPermissionAndSchedules() = runTest {
        val store = ControllerDeliveryStore()
        val native = ControllerNative()
        val scheduler = ControllerScheduler()
        val live = controllerLive()
        val controller = AlertDeliveryController(
            store = store,
            native = native,
            live = live,
            scheduler = scheduler,
            capabilities = controllerCapabilities(),
            dispatchers = ControllerDispatchers,
            scope = this,
        )
        controller.start()
        advanceUntilIdle()

        controller.setBackgroundEnabled(true)
        advanceUntilIdle()

        val owner = live.state.value.saved!!.id
        assertTrue(store.preferences.enabled)
        assertTrue(store.preferences.backgroundEnabled)
        assertEquals(owner, store.preferences.connectionId)
        assertEquals(1, native.permissionRequests)
        assertEquals(listOf(30), scheduler.scheduled)
        assertTrue(controller.state.value.backgroundScheduled)
        controller.stop()
    }

    @Test
    fun permissionDenialKeepsTheChoiceOnAndOnlySuppressesSystemPosts() = runTest {
        val store = ControllerDeliveryStore()
        val native = ControllerNative().apply { granted = false }
        val scheduler = ControllerScheduler()
        val live = controllerLive()
        val controller = AlertDeliveryController(
            store = store,
            native = native,
            live = live,
            scheduler = scheduler,
            capabilities = controllerCapabilities(),
            dispatchers = ControllerDispatchers,
            scope = this,
        )
        controller.start()
        advanceUntilIdle()

        controller.setEnabled(true)
        advanceUntilIdle()

        assertTrue(store.preferences.enabled)
        assertTrue(controller.state.value.preferences.enabled)
        assertFalse(controller.state.value.permission)
        assertEquals(live.state.value.saved!!.id, store.preferences.connectionId)
        controller.stop()
    }

    @Test
    fun disconnectingTurnsDeliveryAndMonitoringOffAndCancelsWork() = runTest {
        val store = ControllerDeliveryStore()
        val native = ControllerNative()
        val scheduler = ControllerScheduler()
        val live = controllerLive()
        val controller = AlertDeliveryController(
            store = store,
            native = native,
            live = live,
            scheduler = scheduler,
            capabilities = controllerCapabilities(),
            dispatchers = ControllerDispatchers,
            scope = this,
        )
        controller.start()
        advanceUntilIdle()
        controller.setBackgroundEnabled(true)
        advanceUntilIdle()
        assertTrue(scheduler.scheduled.isNotEmpty())

        live.disconnect()
        advanceUntilIdle()

        assertFalse(store.preferences.enabled)
        assertFalse(store.preferences.backgroundEnabled)
        assertTrue(native.cancellations >= 1)
        assertTrue(scheduler.cancellations >= 1)
        assertFalse(controller.state.value.backgroundScheduled)
        controller.stop()
    }
}
