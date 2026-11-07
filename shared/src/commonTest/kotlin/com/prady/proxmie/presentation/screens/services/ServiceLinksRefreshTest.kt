package com.prady.proxmie.presentation.screens.services

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.data.services.ServiceLinkStore
import com.prady.proxmie.data.services.ServiceProbe
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

private class LinksMemoryPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()

    override suspend fun read(key: String): String? = values[key]

    override suspend fun write(key: String, value: String) {
        values[key] = value
    }

    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

private class LinksMemoryStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()

    override suspend fun read(key: String): String? = values[key]

    override suspend fun write(key: String, value: String) {
        values[key] = value
    }

    override suspend fun delete(key: String) {
        values.remove(key)
    }
}

/** Home and the services route keep separate view models over one store. */
@OptIn(ExperimentalCoroutinesApi::class)
class ServiceLinksRefreshTest {
    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun connected(): LiveConnectionController {
        val live = LiveConnectionController(
            ProxmoxClient(FakeProxmoxTransport()),
            SecureConnectionStore(LinksMemoryStorage(), Json),
        )
        live.connectAndSave(
            name = "Home lab",
            primary = ServerAddress.parse("https://pve.lab:8006"),
            kind = AddressKind.local,
            localBackup = null,
            credential = ApiToken("root@pve!companion", "synthetic-not-a-real-token"),
            approvedFingerprint = null,
        )
        return live
    }

    private fun viewModel(
        live: LiveConnectionController,
        store: ServiceLinkStore,
    ) = ServiceLinksViewModel(
        live = live,
        store = store,
        transport = FakeProxmoxTransport(),
        probe = ServiceProbe { _, _ -> null },
    )

    @Test
    fun aHomeCopyReloadsLinksSavedOnTheServicesRoute() = runBlocking {
        val live = connected()
        val connectionId = live.state.value.saved!!.id
        val store = ServiceLinkStore(LinksMemoryPreferences(), Json)
        val home = viewModel(live, store)
        val services = viewModel(live, store)

        home.attach(connectionId, "Home lab", "https://pve.lab:8006")
        home.watchStoredLinks()
        services.attach(connectionId, "Home lab", "https://pve.lab:8006")
        withTimeout(5_000) { services.state.first { !it.loadingLinks } }

        services.add("Jellyfin", "https://192.168.1.10:8096")

        val links = withTimeout(5_000) { home.state.first { it.links.isNotEmpty() } }.links
        assertEquals(listOf("Jellyfin"), links.map { it.label })
        assertEquals("https://192.168.1.10:8096", links.single().url)
    }
}
