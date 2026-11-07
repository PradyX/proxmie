package com.prady.proxmie.presentation.screens.operations

import com.prady.proxmie.core.common.nowInstant
import com.prady.proxmie.data.connections.ConnectionStore
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.monitoring.NodeStatusParser
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionCredential
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.domain.storage.StorageTarget
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SERVER = "server-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

private fun profile(autoConnect: Boolean = true) = SavedConnection(
    id = SERVER,
    name = "Home lab",
    primary = ServerAddress.parse("https://pve.lab:8006"),
    kind = AddressKind.other,
    tokenId = "root@pve!companion",
    primaryFingerprint = "0".repeat(64),
    autoConnect = autoConnect,
)

private class ProfileStore(private val profile: SavedConnection) : ConnectionStore {
    override suspend fun load(): SavedConnection = profile
    override suspend fun credentialFor(profile: SavedConnection): ConnectionCredential =
        ApiToken(profile.tokenId, "synthetic-not-a-real-token")
    override suspend fun save(profile: SavedConnection, credential: ConnectionCredential) = Unit
    override suspend fun saveMetadata(profile: SavedConnection) = Unit
    override suspend fun remove(id: String) = Unit
}

private fun guest(id: Long = 100, connectionId: String = SERVER) = LiveGuest(
    connectionId = connectionId,
    id = id,
    kind = GuestKind.container,
    node = "pve",
    name = "web",
    status = GuestStatus.running,
    template = false,
    metrics = ResourceMetrics(),
)

private fun mount(
    storage: String,
    node: String = "pve",
    status: StorageStatus = StorageStatus.available,
    content: Set<String> = setOf("backup"),
) = StorageMount(
    target = StorageTarget(SERVER, node, storage),
    status = status,
    content = content,
)

private fun snapshot(mounts: List<StorageMount>) = LiveInventory(
    connectionId = SERVER,
    sourceUrl = "https://pve.lab:8006",
    checkedAt = nowInstant(),
    nodes = emptyList(),
    guests = listOf(guest()),
    storages = mounts,
)

private suspend fun connected(
    transport: FakeProxmoxTransport,
    autoConnect: Boolean = true,
): LiveConnectionController {
    val live = LiveConnectionController(ProxmoxClient(transport), ProfileStore(profile(autoConnect)))
    live.restore()
    return live
}

private fun archive(guestId: Int, storage: String = "backup"): Map<String, Any?> = mapOf(
    "volid" to "$storage:backup/vzdump-lxc-$guestId.tar.zst",
    "vmid" to guestId,
    "size" to 1024,
    "format" to "tar.zst",
    "content" to "backup",
    "ctime" to 1_700_000_000,
    "approximate-size" to 900,
    "protected" to 1,
)

class GuestBackupsViewModelTest {
    @Test
    fun readsOnlyThisGuestsArchivesFromAvailableBackupMounts() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val transport = FakeProxmoxTransport()
            val live = connected(transport)
            transport.storageContentPayload = listOf(archive(100), archive(101))
            val viewModel = GuestBackupsViewModel(live, transport, NodeStatusParser())

            viewModel.bind(
                guest(),
                snapshot(
                    listOf(
                        mount("backup"),
                        mount("iso", content = setOf("iso")),
                        mount("offline", status = StorageStatus.unavailable),
                        mount("other-node", node = "pve2"),
                    ),
                ),
                fresh = true,
            )
            advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals(listOf("backup"), state.checked)
            assertTrue(state.skipped.isEmpty())
            assertEquals(1, state.files.size)
            assertEquals(100L, state.files.single().guestId)
            assertEquals(900L, state.files.single().approximateSize)
            assertEquals(true, state.files.single().protected)
            assertNotNull(state.checkedAt)
            assertNull(state.failure)
            assertEquals(1, transport.storageContentCalls)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun readsAtMostFourMountsOneAfterAnother() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val transport = FakeProxmoxTransport()
            val live = connected(transport)
            transport.storageContentPayload = listOf(archive(100))
            val viewModel = GuestBackupsViewModel(live, transport, NodeStatusParser())

            viewModel.bind(
                guest(),
                snapshot((1..5).map { mount("backup$it") }),
                fresh = true,
            )
            advanceUntilIdle()

            assertEquals(GuestBackupsViewModel.MaxMounts, transport.storageContentCalls)
            assertEquals(4, viewModel.state.value.checked.size)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun aFailedMountIsSkippedWhileTheOthersStillReport() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val transport = FakeProxmoxTransport()
            val live = connected(transport)
            transport.storageContentPayload = listOf(archive(100))
            transport.storageContentFailures["bad"] =
                ConnectionFailure(ConnectionProblem.permission, "denied")
            val viewModel = GuestBackupsViewModel(live, transport, NodeStatusParser())

            viewModel.bind(guest(), snapshot(listOf(mount("bad"), mount("good"))), fresh = true)
            advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals(listOf("good"), state.checked)
            assertEquals(listOf("bad"), state.skipped)
            assertEquals(1, state.files.size)
            assertNull(state.failure)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun everyMountFailingLeavesAnExplicitFailureAndAnEmptyList() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val transport = FakeProxmoxTransport()
            val live = connected(transport)
            transport.storageContentFailures["bad"] =
                ConnectionFailure(ConnectionProblem.permission, "denied")
            val viewModel = GuestBackupsViewModel(live, transport, NodeStatusParser())

            viewModel.bind(guest(), snapshot(listOf(mount("bad"))), fresh = true)
            advanceUntilIdle()

            val state = viewModel.state.value
            assertTrue(state.files.isEmpty())
            assertTrue(state.checked.isEmpty())
            assertEquals(listOf("bad"), state.skipped)
            assertEquals("denied", state.failure)
            assertNotNull(state.checkedAt)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun explainsWhyArchivesCannotBeReadWithoutMakingRequests() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val transport = FakeProxmoxTransport()
            val disconnected = connected(transport, autoConnect = false)
            val viewModel = GuestBackupsViewModel(disconnected, transport, NodeStatusParser())

            viewModel.bind(guest(), snapshot(listOf(mount("backup"))), fresh = true)
            assertEquals(
                "Reconnect this server to read its backup archives.",
                viewModel.state.value.blockedReason,
            )

            viewModel.bind(
                guest(connectionId = "another-server"),
                snapshot(listOf(mount("backup"))),
                fresh = true,
            )
            assertEquals(
                "Select the server that owns this VM or LXC.",
                viewModel.state.value.blockedReason,
            )

            val stale = GuestBackupsViewModel(connected(transport), transport, NodeStatusParser())
            stale.bind(guest(), snapshot(listOf(mount("backup"))), fresh = false)
            assertEquals(
                "Refresh the inventory to read this VM or LXC’s backups.",
                stale.state.value.blockedReason,
            )

            val noBackupStorage = GuestBackupsViewModel(
                connected(transport),
                transport,
                NodeStatusParser(),
            )
            noBackupStorage.bind(
                guest(),
                snapshot(listOf(mount("iso", content = setOf("iso")))),
                fresh = true,
            )
            assertEquals(
                "No backup-capable storage is visible on this node. " +
                    "An empty list never proves there are no backups.",
                noBackupStorage.state.value.blockedReason,
            )
            assertEquals(0, transport.storageContentCalls)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun reopeningTheSameGuestStartsAFreshRead() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val transport = FakeProxmoxTransport()
            val live = connected(transport)
            transport.storageContentPayload = listOf(archive(100))
            val viewModel = GuestBackupsViewModel(live, transport, NodeStatusParser())
            val inventory = snapshot(listOf(mount("backup")))

            viewModel.bind(guest(), inventory, fresh = true)
            advanceUntilIdle()
            assertEquals(1, viewModel.state.value.files.size)

            transport.storageContentPayload = emptyList<Any?>()
            viewModel.bind(guest(), inventory, fresh = true, force = true)
            advanceUntilIdle()

            assertTrue(viewModel.state.value.files.isEmpty())
            assertEquals(2, transport.storageContentCalls)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
