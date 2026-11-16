package com.prady.proxmie.presentation.screens.scripts

import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.data.changes.CloudInitPresetStore
import com.prady.proxmie.data.changes.CloneInspectionParser
import com.prady.proxmie.data.changes.GuestChangesRepository
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.data.console.ConsoleRepository
import com.prady.proxmie.data.console.ConsoleSocketFactory
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.data.preferences.PreferenceStore
import com.prady.proxmie.data.scripts.CatalogPage
import com.prady.proxmie.data.scripts.CommunityScriptInstallRunner
import com.prady.proxmie.data.scripts.CommunityScriptsRepository
import com.prady.proxmie.data.scripts.InstallOutcome
import com.prady.proxmie.data.scripts.InstallRunner
import com.prady.proxmie.data.scripts.InstallShell
import com.prady.proxmie.data.scripts.PersistentRun
import com.prady.proxmie.data.scripts.SavedResultOutcome
import com.prady.proxmie.data.scripts.UpstreamRunEvidence
import com.prady.proxmie.data.scripts.UpstreamRunStore
import com.prady.proxmie.domain.changes.CreateGuestDraft
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.changes.GuestSnapshots
import com.prady.proxmie.domain.changes.TrackedTaskKind
import com.prady.proxmie.domain.changes.TrackedTaskState
import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.console.ConsoleMode
import com.prady.proxmie.domain.history.HistorySection
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.domain.scripts.UpstreamTerminalPhase
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.domain.storage.StorageTarget
import com.prady.proxmie.presentation.screens.activity.groupActivity
import com.prady.proxmie.testing.FakeProxmoxTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private class MemoryStorage : SecureStorage {
    private val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) { values[key] = value }
    override suspend fun delete(key: String) { values.remove(key) }
}

private val ADDRESS = ServerAddress.parse("https://pve.lab:8006")
private val NOW = Instant.parse("2026-11-03T12:00:00Z")
private val TARGET = GuestTarget("conn-1", "pve1", GuestKind.vm, 100)
private val DIGEST = "b".repeat(40)
private val TASK = "UPID:pve1:0000ABCD:00000001:00000002:qmsnapshot:100:root@pam:"
private const val RAW =
    "https://raw.githubusercontent.com/community-scripts/ProxmoxVE/main/install/nginx-install.sh"

private fun configurationPayload() = mapOf(
    "configuration" to mapOf(
        "digest" to DIGEST, "name" to "web",
        "scsi0" to "local-lvm:vm-100-disk-0,size=8G",
        "net0" to "virtio=02:00:00:00:00:01,bridge=vmbr0",
    ),
    "pending" to emptyList<Any?>(),
    "current" to mapOf("vmid" to 100, "status" to "stopped", "name" to "web"),
    "permissions" to mapOf(
        "/vms/100" to mapOf("VM.Snapshot" to 1),
    ),
)

private fun cloneSupportPayload(): Map<String, Any?> = mapOf(
    "configuration" to mapOf(
        "digest" to DIGEST,
        "name" to "web",
        "template" to 1,
        "ostype" to "l26",
        "net0" to "virtio=02:00:00:00:00:01,bridge=vmbr0",
        "scsi0" to "local-lvm:vm-100-disk-0,size=8G",
        "ide2" to "local-lvm:vm-100-cloudinit,media=cdrom",
        "cipassword" to "inherited-hash",
        "nameserver" to "1.1.1.1",
        "searchdomain" to "lab",
    ),
    "pending" to emptyList<Any?>(),
    "current" to mapOf("vmid" to 100, "status" to "stopped", "name" to "web"),
    "permissions" to mapOf(
        "/vms/100" to mapOf(
            "VM.Clone" to 1,
            "VM.Config.Options" to 1,
            "VM.Config.Cloudinit" to 1,
        ),
    ),
)

private fun cloneDestinationPayload(configured: Boolean = false): Map<String, Any?> {
    val configuration = linkedMapOf<String, Any?>(
        "digest" to "c".repeat(40),
        "name" to "web-copy",
        "template" to 0,
        "ostype" to "l26",
        "net0" to "virtio=02:00:00:00:00:02,bridge=vmbr0",
        "scsi0" to "local-lvm:vm-150-disk-0,size=8G",
        "ide2" to "local-lvm:vm-150-cloudinit,media=cdrom",
    )
    if (configured) {
        configuration["onboot"] = 0
        configuration["ciuser"] = "operator"
        configuration["sshkeys"] = fixtureKey()
        configuration["ipconfig0"] = "ip=dhcp"
        configuration["citype"] = "nocloud"
    } else {
        configuration["cipassword"] = "inherited-hash"
        configuration["nameserver"] = "1.1.1.1"
        configuration["searchdomain"] = "lab"
    }
    return mapOf(
        "configuration" to configuration,
        "pending" to emptyList<Any?>(),
        "current" to mapOf("vmid" to 150, "status" to "stopped", "name" to "web-copy"),
        "permissions" to mapOf(
            "/vms/150" to mapOf(
                "VM.Config.Options" to 1,
                "VM.Config.Cloudinit" to 1,
            ),
        ),
    )
}

private fun page(initData: String): String {
    val literal = JsonPrimitive("{\"initData\":$initData}").toString()
    return "<html><body><script>self.__next_f.push([1,$literal])</script></body></html>"
}

/** A syntactically valid public key: the wire blob names its own algorithm. */
private fun fixtureKey(): String {
    val algoBytes = "ssh-ed25519".encodeToByteArray()
    val body = byteArrayOf(0, 0, 0, algoBytes.size.toByte()) + algoBytes +
        byteArrayOf(0, 0, 0, 32) + ByteArray(32) { (it + 1).toByte() }
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    val out = StringBuilder()
    var i = 0
    while (i < body.size) {
        val b0 = body[i].toInt() and 0xFF
        val b1 = if (i + 1 < body.size) body[i + 1].toInt() and 0xFF else 0
        val b2 = if (i + 2 < body.size) body[i + 2].toInt() and 0xFF else 0
        out.append(alphabet[b0 shr 2])
        out.append(alphabet[((b0 and 0x3) shl 4) or (b1 shr 4)])
        out.append(if (i + 1 < body.size) alphabet[((b1 and 0xF) shl 2) or (b2 shr 6)] else '=')
        out.append(if (i + 2 < body.size) alphabet[b2 and 0x3F] else '=')
        i += 3
    }
    return "ssh-ed25519 $out fixture"
}

private fun catalogBody(): String = page(
    "{\"categories\":[{\"id\":\"tools\",\"name\":\"Tools\",\"sort_order\":1}]," +
        "\"scripts\":[{\"id\":\"s1\",\"slug\":\"nginx\",\"name\":\"Nginx\"," +
        "\"description\":\"Web server\",\"categories\":[\"tools\"]," +
        "\"install_command\":\"curl -fsSL $RAW\"}]}",
)

private class MemoryPreferences : PreferenceStore {
    val values = mutableMapOf<String, String>()
    override suspend fun read(key: String): String? = values[key]
    override suspend fun write(key: String, value: String) { values[key] = value }
    override suspend fun remove(key: String) { values.remove(key) }
}

private class FakeInstallRunner(
    var outcome: InstallOutcome = InstallOutcome(
        phase = UpstreamTerminalPhase.exited,
        exitCode = 0,
        message = "Script finished — check the result.",
    ),
) : InstallRunner {
    var command: String? = null
    var opens = 0
    var run: PersistentRun? = null
    var reattached: String? = null
    var checked: String? = null
    var savedOutcome: SavedResultOutcome = SavedResultOutcome(
        found = true,
        exitCode = 0,
        message = "The saved receipt reports exit code 0.",
    )

    override suspend fun run(
        open: suspend () -> InstallShell,
        command: String,
        onPhase: (UpstreamTerminalPhase) -> Unit,
        onOutput: (String) -> Unit,
        onAttach: ((suspend (String) -> Boolean) -> Unit)?,
    ): InstallOutcome {
        this.command = command
        opens++
        onPhase(UpstreamTerminalPhase.checking)
        onPhase(UpstreamTerminalPhase.running)
        onOutput("installing nginx\n")
        onPhase(outcome.phase)
        return outcome
    }

    override suspend fun runPersistent(
        open: suspend () -> InstallShell,
        command: String,
        reserve: suspend () -> PersistentRun,
        onPhase: (UpstreamTerminalPhase) -> Unit,
        onOutput: (String) -> Unit,
        onAttach: ((suspend (String) -> Boolean) -> Unit)?,
    ): InstallOutcome {
        this.command = command
        opens++
        onPhase(UpstreamTerminalPhase.checking)
        val reserved = reserve()
        run = reserved
        onPhase(UpstreamTerminalPhase.submitted)
        onPhase(UpstreamTerminalPhase.running)
        onOutput("installing nginx\n")
        onPhase(outcome.phase)
        return outcome
    }

    override suspend fun reattach(
        open: suspend () -> InstallShell,
        runId: String,
        digest: String,
        onPhase: (UpstreamTerminalPhase) -> Unit,
        onOutput: (String) -> Unit,
        onAttach: ((suspend (String) -> Boolean) -> Unit)?,
    ): InstallOutcome {
        opens++
        reattached = runId
        onPhase(UpstreamTerminalPhase.submitted)
        onPhase(UpstreamTerminalPhase.running)
        onOutput("reattached installer output\n")
        onPhase(outcome.phase)
        return outcome
    }

    override suspend fun checkSavedResult(
        open: suspend () -> InstallShell,
        runId: String,
        digest: String,
        guestId: Int?,
    ): SavedResultOutcome {
        checked = runId
        return savedOutcome
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ScriptsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun connected(transport: FakeProxmoxTransport): LiveConnectionController {
        val live = LiveConnectionController(
            ProxmoxClient(transport),
            SecureConnectionStore(MemoryStorage(), Json),
        )
        live.connectAndSave(
            name = "Home lab",
            primary = ADDRESS,
            kind = AddressKind.local,
            localBackup = null,
            credential = ApiToken("root@pve!companion", "synthetic-not-a-real-token"),
            approvedFingerprint = null,
        )
        return live
    }

    private fun viewModel(
        transport: FakeProxmoxTransport,
        live: LiveConnectionController,
        history: OperationHistoryStore = OperationHistoryStore(),
        presets: CloudInitPresetStore = CloudInitPresetStore(),
        runs: UpstreamRunStore = UpstreamRunStore(MemoryPreferences()),
        installer: InstallRunner = CommunityScriptInstallRunner(),
    ) = ScriptsViewModel(
        live = live,
        changes = GuestChangesRepository(transport) { NOW },
        scripts = CommunityScriptsRepository(
            source = { _, _ -> CatalogPage(catalogBody()) },
            now = { NOW },
        ),
        console = ConsoleRepository(transport) { NOW },
        history = history,
        presetsStore = presets,
        sockets = ConsoleSocketFactory { _, _ -> error("not used in this test") },
        runs = runs,
        installer = installer,
    )

    private suspend fun kotlinx.coroutines.test.TestScope.attached(
        vm: ScriptsViewModel,
        target: GuestTarget = TARGET,
    ) {
        vm.attach(target, "web", "Home lab")
        advanceUntilIdle()
    }

    @Test
    fun attachReadsSnapshotsAndTheCatalog() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            snapshotsPayload = mapOf(
                "feature" to mapOf("hasFeature" to 1),
                "snapshots" to listOf(mapOf("name" to "before-upgrade", "description" to "")),
            )
        }
        val vm = viewModel(transport, connected(transport))
        attached(vm)
        assertEquals(1, transport.snapshotCalls)
        assertEquals(listOf("before-upgrade"), vm.state.value.snapshots?.entries?.map { it.name })
        assertEquals(listOf("nginx"), vm.state.value.catalog?.scripts?.map { it.slug })
    }

    @Test
    fun attachLoadsTheServerSuggestedCloneId() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply { nextIdPayload = "151" }
        val vm = viewModel(transport, connected(transport))
        attached(vm)
        assertEquals(151L, vm.state.value.suggestedCloneId)
        assertEquals(1, transport.nextIdCalls)
    }

    @Test
    fun cloneOptionsReachTheCloneRequest() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload()
            clonePayload = "UPID:pve1:0000ABCD:00000001:00000002:qmclone:100:root@pam:"
            taskStatusPayload = mapOf(
                "upid" to clonePayload,
                "node" to "pve1",
                "id" to 100,
                "type" to "qmclone",
                "status" to "stopped",
                "exitstatus" to "OK",
            )
        }
        val vm = viewModel(transport, connected(transport))
        attached(vm)
        val body = mapOf(
            "newid" to 117L, "name" to "web-copy", "full" to 1,
            "storage" to "local-lvm", "snapname" to "before-upgrade",
            "format" to "qcow2", "target" to "pve2",
        )
        vm.requestClone(body)
        advanceUntilIdle()
        assertEquals("pve2", vm.state.value.pendingClone?.destination?.node)
        vm.confirmClone()
        advanceUntilIdle()

        assertEquals(body, transport.cloneBodies.single())
        assertEquals(TrackedTaskState.succeeded, vm.state.value.trackedTask?.state)
    }

    @Test
    fun invalidCloneOptionsNeverReachTheServer() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val vm = viewModel(transport, connected(transport))
        attached(vm)
        vm.requestClone(
            mapOf("newid" to 150L, "name" to "web-copy", "full" to 1),
        )
        advanceUntilIdle()
        assertNotNull(vm.state.value.cloneFailure)
        assertNull(vm.state.value.pendingClone)
        assertEquals(0, transport.cloneCalls)
    }

    @Test
    fun searchNarrowsTheCatalog() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val vm = viewModel(transport, connected(transport))
        attached(vm)
        vm.search("zzz")
        assertEquals(emptyList(), vm.state.value.filteredScripts)
        vm.search("ngin")
        assertEquals(listOf("nginx"), vm.state.value.filteredScripts.map { it.slug })
    }

    @Test
    fun anUnknownSlugFailsClosedWithoutAPlan() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val vm = viewModel(transport, connected(transport))
        attached(vm)
        vm.selectScript("missing")
        assertNull(vm.state.value.plan)
        assertNotNull(vm.state.value.failure)
    }

    @Test
    fun aKnownSlugStagesTheValidatedCommand() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val vm = viewModel(transport, connected(transport))
        attached(vm)
        vm.selectScript("nginx")
        assertEquals(RAW, vm.state.value.plan?.sourceUrl)
        assertTrue(vm.state.value.plan?.command?.contains(RAW) == true)
    }

    @Test
    fun aSuccessfulInstallRunsTheStagedCommandAndKeepsItsOutcome() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val runner = FakeInstallRunner()
        val vm = viewModel(transport, connected(transport), installer = runner)
        attached(vm)
        vm.selectScript("nginx")
        val command = vm.state.value.plan?.command
        vm.startInstall("pve1")
        advanceUntilIdle()

        assertEquals(command, runner.command)
        assertTrue(runner.command!!.contains("curl -fsSL"))
        assertEquals(UpstreamTerminalPhase.exited, vm.state.value.installPhase)
        assertEquals(0, vm.state.value.installExitCode)
        assertEquals("Script finished — check the result.", vm.state.value.installMessage)
        assertTrue(vm.state.value.installOutput.contains("installing nginx"))
        assertFalse(vm.state.value.installRunning)
    }

    @Test
    fun aFailedInstallStaysFailedWithoutRetrying() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val runner = FakeInstallRunner(
            InstallOutcome(
                phase = UpstreamTerminalPhase.exited,
                exitCode = 22,
                message = "Installer reported an error (exit code 22).",
            ),
        )
        val vm = viewModel(transport, connected(transport), installer = runner)
        attached(vm)
        vm.selectScript("nginx")
        vm.startInstall("pve1")
        advanceUntilIdle()

        assertEquals(1, runner.opens)
        assertEquals(22, vm.state.value.installExitCode)
        assertEquals("Installer reported an error (exit code 22).", vm.state.value.installMessage)
        // The failure is terminal until the user starts a new attempt.
        assertEquals(UpstreamTerminalPhase.exited, vm.state.value.installPhase)
        assertFalse(vm.state.value.installRunning)
    }

    @Test
    fun startingAReplacementInstallResetsThePreviousOutput() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val runner = FakeInstallRunner()
        val vm = viewModel(transport, connected(transport), installer = runner)
        attached(vm)
        vm.selectScript("nginx")
        vm.startInstall("pve1")
        advanceUntilIdle()
        assertEquals("Script finished — check the result.", vm.state.value.installMessage)
        vm.dismissPlan()
        assertNull(vm.state.value.plan)
        assertEquals(UpstreamTerminalPhase.idle, vm.state.value.installPhase)
        assertEquals("", vm.state.value.installOutput)
        assertEquals(null, vm.state.value.installMessage)
        assertEquals(null, vm.state.value.installExitCode)
    }

    @Test
    fun aNodeShellTicketIsPreparedForTheStagedInstall() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            consolePayload = mapOf("ticket" to "t", "port" to 5900, "user" to "root@pam")
        }
        val vm = viewModel(transport, connected(transport))
        attached(vm)
        vm.selectScript("nginx")
        vm.prepareNodeShell("pve1")
        advanceUntilIdle()
        assertEquals(5900, vm.state.value.nodeShell?.port)
        assertTrue(vm.state.value.nodeShell?.nodeShell == true)
    }

    @Test
    fun aSnapshotIsPreparedConfirmedAndTrackedToSuccess() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            snapshotsPayload = mapOf(
                "feature" to mapOf("hasFeature" to 1),
                "snapshots" to emptyList<Any?>(),
            )
            configurationPayload = configurationPayload()
            changePayload = TASK
            taskStatusPayload = mapOf(
                "upid" to TASK, "node" to "pve1", "id" to 100, "type" to "qmsnapshot",
                "status" to "stopped", "exitstatus" to "OK",
            )
        }
        val history = OperationHistoryStore()
        val vm = viewModel(transport, connected(transport), history)
        attached(vm)
        vm.requestChange(GuestChangeKind.snapshot, mapOf("snapname" to "before-upgrade"))
        advanceUntilIdle()
        assertNotNull(vm.state.value.pendingChange)
        vm.confirmChange()
        advanceUntilIdle()
        assertEquals(OperationPhase.succeeded, vm.state.value.receipt?.phase)
        assertNull(vm.state.value.pendingChange)
        assertEquals(1, transport.changeCalls)
        assertEquals(1, history.entries.value.size)
        assertEquals(OperationPhase.succeeded, history.entries.value.single().phase)
    }

    @Test
    fun aReservedSnapshotNameNeverReachesTheServer() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload()
        }
        val vm = viewModel(transport, connected(transport))
        attached(vm)
        vm.requestChange(GuestChangeKind.snapshot, mapOf("snapname" to "current"))
        advanceUntilIdle()
        assertNull(vm.state.value.pendingChange)
        assertNotNull(vm.state.value.failure)
        assertEquals(0, transport.changeCalls)
    }

    @Test
    fun aSnapshotDeleteIsConfirmedTrackedAndRemembered() = runTest(dispatcher) {
        val task = "UPID:pve1:0000ABCD:00000001:00000002:qmdelsnapshot:100:root@pam:"
        val transport = FakeProxmoxTransport().apply {
            snapshotsPayload = mapOf(
                "feature" to mapOf("hasFeature" to 1),
                "snapshots" to listOf(mapOf("name" to "before-upgrade", "description" to "")),
            )
            deleteSnapshotPayload = task
            taskStatusPayload = mapOf(
                "upid" to task, "node" to "pve1", "id" to 100, "type" to "qmdelsnapshot",
                "status" to "stopped", "exitstatus" to "OK",
            )
        }
        val history = OperationHistoryStore()
        val vm = viewModel(transport, connected(transport), history)
        attached(vm)
        vm.requestDeleteSnapshot("current")
        assertNull(vm.state.value.pendingDelete)
        assertNotNull(vm.state.value.failure)
        assertEquals(0, transport.deleteSnapshotCalls)
        vm.requestDeleteSnapshot("before-upgrade")
        advanceUntilIdle()
        assertEquals("before-upgrade", vm.state.value.pendingDelete)
        vm.confirmDeleteSnapshot()
        advanceUntilIdle()
        assertEquals(OperationPhase.succeeded, vm.state.value.deletePhase)
        assertNull(vm.state.value.pendingDelete)
        assertEquals(listOf("before-upgrade"), transport.deletedSnapshots)
        assertEquals("Delete snapshot before-upgrade", history.entries.value.single().summary)
    }

    @Test
    fun presetsAreSavedListedAndDeletedForThisConnection() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val presets = CloudInitPresetStore()
        val vm = viewModel(transport, connected(transport), presets = presets)
        attached(vm)
        assertTrue(vm.state.value.presets.isEmpty())
        vm.savePreset("Linux DHCP", "operator", fixtureKey(), "dhcp", "", "", "")
        advanceUntilIdle()
        assertEquals(listOf("Linux DHCP"), vm.state.value.presets.map { it.name })
        // An invalid user is reported, never stored.
        vm.savePreset("Bad", "Operator", fixtureKey(), "dhcp", "", "", "")
        advanceUntilIdle()
        assertNotNull(vm.state.value.failure)
        assertEquals(1, vm.state.value.presets.size)
        vm.deletePreset(vm.state.value.presets.single().id)
        advanceUntilIdle()
        assertTrue(vm.state.value.presets.isEmpty())
    }

    @Test
    fun aGuestCanBeProvisionedWithoutAttachingToAnExistingGuest() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            createPayload = "UPID:pve1:0000ABCD:00000001:00000002:qmcreate:201:root@pam:"
            taskStatusPayload = mapOf(
                "upid" to createPayload,
                "node" to "pve1",
                "id" to 201,
                "type" to "qmcreate",
                "status" to "stopped",
                "exitstatus" to "OK",
            )
        }
        val vm = viewModel(transport, connected(transport))

        // The cluster-level create screen never calls attach(): it is not
        // scoped to an existing guest.
        vm.discoverNode("pve1", emptyList())
        advanceUntilIdle()
        assertNull(vm.state.value.provisionDiscovery.blockedReason)
        assertNull(vm.state.value.provisionDiscovery.failure)

        val body = CreateGuestDraft(
            kind = GuestKind.vm,
            vmid = 201,
            name = "fresh",
            media = "local:iso/debian-12.iso",
            storage = "local-lvm",
            diskGiB = 8,
            cores = 1,
            memoryMiB = 1024,
            bridge = "vmbr0",
        ).payload()
        vm.requestProvision("pve1", GuestKind.vm, body)
        advanceUntilIdle()

        assertEquals(1, transport.createCalls, vm.state.value.failure ?: "no create request")
        val task = assertNotNull(vm.state.value.trackedTask)
        assertEquals(201L, task.guestId)
        assertEquals(TrackedTaskKind.createVm, task.kind)
        assertNull(vm.state.value.failure)
    }

    @Test
    fun aContainerWithAnSshKeyIsNotRejectedLocally() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            createPayload = "UPID:pve1:0000ABCD:00000001:00000002:vzcreate:202:root@pam:"
            taskStatusPayload = mapOf(
                "upid" to createPayload,
                "node" to "pve1",
                "id" to 202,
                "type" to "vzcreate",
                "status" to "stopped",
                "exitstatus" to "OK",
            )
        }
        val vm = viewModel(transport, connected(transport))
        val body = CreateGuestDraft(
            kind = GuestKind.container,
            vmid = 202,
            name = "fresh-lxc",
            media = "local:vztmpl/debian-12-standard_12.7-1_amd64.tar.zst",
            storage = "local-lvm",
            diskGiB = 8,
            cores = 1,
            memoryMiB = 512,
            bridge = "vmbr0",
            sshKeys = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAITestKeyOnly operator@example",
        ).payload()
        vm.requestProvision("pve1", GuestKind.container, body)
        advanceUntilIdle()

        assertEquals(1, transport.createCalls, vm.state.value.failure ?: "no create request")
        assertEquals(202L, assertNotNull(vm.state.value.trackedTask).guestId)
    }

    @Test
    fun provisioningWithAPresetSendsTheMergedBody() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            createPayload = "UPID:pve1:0000ABCD:00000001:00000002:vzcreate:200:root@pam:"
            taskStatusPayload = mapOf(
                "upid" to createPayload,
                "node" to "pve1",
                "id" to 200,
                "type" to "vzcreate",
                "status" to "stopped",
                "exitstatus" to "OK",
            )
        }
        val presets = CloudInitPresetStore()
        val vm = viewModel(transport, connected(transport), presets = presets)
        attached(vm)
        vm.savePreset("Linux DHCP", "operator", fixtureKey(), "dhcp", "", "", "")
        advanceUntilIdle()
        val id = vm.state.value.presets.single().id
        vm.requestProvision(
            "pve1", GuestKind.vm,
            mapOf("vmid" to 200, "name" to "web", "memory" to 1024, "scsi0" to "local-lvm:1"),
            id,
        )
        advanceUntilIdle()
        assertEquals(1, transport.createCalls)
        assertEquals("operator", transport.createdBodies.single()["ciuser"])
    }

    @Test
    fun provisioningWithAnUnknownPresetIdFailsClosed() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            createPayload = "UPID:pve1:0000ABCD:00000001:00000002:vzcreate:200:root@pam:"
        }
        val vm = viewModel(transport, connected(transport))
        attached(vm)
        vm.requestProvision(
            "pve1", GuestKind.vm,
            mapOf("vmid" to 200, "name" to "web", "memory" to 1024, "scsi0" to "local-lvm:1"),
            "preset-00000000000000000000000000000000",
        )
        advanceUntilIdle()
        assertNotNull(vm.state.value.failure)
        assertEquals(0, transport.createCalls)
    }

    @Test
    fun aCloneIsValidatedBeforeConfirm() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload()
            clonePayload = "UPID:pve1:0000ABCD:00000001:00000002:qmclone:100:root@pam:"
            taskStatusPayload = mapOf(
                "upid" to clonePayload,
                "node" to "pve1",
                "id" to 100,
                "type" to "qmclone",
                "status" to "stopped",
                "exitstatus" to "OK",
            )
        }
        val history = OperationHistoryStore()
        val vm = viewModel(transport, connected(transport), history)
        attached(vm)
        vm.requestClone(
            mapOf(
                "newid" to 117L, "name" to "web-copy", "full" to 1,
                "storage" to "local-lvm",
            ),
        )
        advanceUntilIdle()
        assertNotNull(vm.state.value.pendingClone)
        vm.confirmClone()
        advanceUntilIdle()
        assertEquals(TrackedTaskState.succeeded, vm.state.value.trackedTask?.state)
        assertEquals(1, transport.cloneCalls)
        assertEquals("Clone guest", history.entries.value.single().summary)
    }

    @Test
    fun cancellingAValidatedCloneRecordsOneRejectedCopyAndNoClonePost() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload()
        }
        val memory = MemoryPreferences()
        val history = OperationHistoryStore(store = memory)
        val vm = viewModel(transport, connected(transport), history)
        attached(vm)
        vm.requestClone(
            mapOf(
                "newid" to 117L, "name" to "web-copy", "full" to 1,
                "storage" to "local-lvm",
            ),
        )
        advanceUntilIdle()
        assertNotNull(vm.state.value.pendingClone)

        vm.cancelPendingClone()
        advanceUntilIdle()

        val receipt = history.entries.value.single()
        assertEquals("Clone guest", receipt.summary)
        assertEquals(HistorySection.copies, receipt.section)
        assertEquals(OperationPhase.rejected, receipt.phase)
        assertEquals(
            "Cancelled locally before submission; no server request was sent.",
            receipt.message,
        )
        assertEquals("web", receipt.guestName)
        assertEquals("Home lab", receipt.serverName)
        assertEquals(0, transport.cloneCalls)
        assertNull(vm.state.value.pendingClone)
        assertNotNull(memory.values[OperationHistoryStore.Key])

        val all = groupActivity(history.entries.value)
        assertEquals(listOf(HistorySection.copies), all.map { it.section })
        assertEquals(listOf("Clone guest"), all.single().entries.map { it.summary })
        assertTrue(groupActivity(history.entries.value, OperationPhase.uncertain).isEmpty())
        assertTrue(groupActivity(history.entries.value, OperationPhase.failed).isEmpty())

        vm.cancelPendingClone()
        advanceUntilIdle()
        assertEquals(1, history.entries.value.size)
    }

    @Test
    fun aCancelledCloneSurvivesRestartAsARejectedCopy() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload()
        }
        val memory = MemoryPreferences()
        val vm = viewModel(
            transport,
            connected(transport),
            OperationHistoryStore(store = memory),
        )
        attached(vm)
        vm.requestClone(
            mapOf(
                "newid" to 117L, "name" to "web-copy", "full" to 1,
                "storage" to "local-lvm",
            ),
        )
        advanceUntilIdle()
        vm.cancelPendingClone()
        advanceUntilIdle()

        val reloaded = OperationHistoryStore(store = memory)
        reloaded.load()
        val receipt = reloaded.entries.value.single()
        assertEquals(HistorySection.copies, receipt.section)
        assertEquals(OperationPhase.rejected, receipt.phase)
        assertEquals("Clone guest", receipt.summary)
        assertEquals(
            "Cancelled locally before submission; no server request was sent.",
            receipt.message,
        )
    }

    @Test
    fun cancellingWithoutAPendingCloneWritesNothing() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val memory = MemoryPreferences()
        val history = OperationHistoryStore(store = memory)
        val vm = viewModel(transport, connected(transport), history)

        vm.cancelPendingClone()
        advanceUntilIdle()

        assertTrue(history.entries.value.isEmpty())
        assertTrue(memory.values.isEmpty())
        assertTrue(transport.cloneBodies.isEmpty())
    }

    @Test
    fun cloningWithAPresetAppliesAndVerifiesItOnce() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = cloneSupportPayload()
            configurationPayloadAfterClone = cloneDestinationPayload()
            configurationPayloadAfterConfigure = cloneDestinationPayload(configured = true)
            clonePayload = "UPID:pve1:0000ABCD:00000001:00000002:qmclone:100:root@pam:"
            taskStatusPayload = mapOf(
                "upid" to clonePayload,
                "node" to "pve1",
                "id" to 100,
                "type" to "qmclone",
                "status" to "stopped",
                "exitstatus" to "OK",
            )
        }
        val presets = CloudInitPresetStore()
        val history = OperationHistoryStore()
        val live = connected(transport)
        val vm = viewModel(transport, live, history, presets)
        val target = TARGET.copy(connectionId = live.state.value.saved!!.id)
        attached(vm, target)
        assertTrue(vm.state.value.clonePresetSupported)
        vm.savePreset("Linux DHCP", "operator", fixtureKey(), "dhcp", "", "", "")
        advanceUntilIdle()
        val preset = vm.state.value.presets.single()

        vm.requestClone(
            mapOf(
                "newid" to 150L, "name" to "web-copy", "full" to 1,
                "storage" to "local-lvm",
            ),
            preset.id,
        )
        advanceUntilIdle()
        assertEquals("Linux DHCP", vm.state.value.pendingClone?.presetName)
        assertEquals("operator", vm.state.value.pendingClone?.cloudInit?.get("ciuser"))
        vm.confirmClone()
        advanceUntilIdle()

        assertEquals(TrackedTaskState.succeeded, vm.state.value.trackedTask?.state)
        assertTrue(vm.state.value.trackedTask?.message?.contains("cloud-init") == true)
        assertEquals(1, transport.configureCloneCalls)
        val body = transport.configuredCloneBodies.single()
        assertEquals(0, body["onboot"])
        assertEquals("operator", body["ciuser"])
        assertEquals("cipassword,nameserver,searchdomain", body["delete"])
        assertEquals(1, history.entries.value.count { it.phase == OperationPhase.succeeded })
        assertNull(vm.state.value.cloneConfiguration)
    }

    @Test
    fun anUnknownClonePresetNeverReachesTheServer() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = cloneSupportPayload()
            clonePayload = "UPID:pve1:0000ABCD:00000001:00000002:qmclone:100:root@pam:"
        }
        val vm = viewModel(transport, connected(transport))
        attached(vm)
        vm.requestClone(
            mapOf(
                "newid" to 150L, "name" to "web-copy", "full" to 1,
                "storage" to "local-lvm",
            ),
            "preset-00000000000000000000000000000000",
        )
        advanceUntilIdle()
        assertNotNull(vm.state.value.cloneFailure)
        assertEquals(0, transport.cloneCalls)
        assertEquals(0, transport.configureCloneCalls)
    }

    @Test
    fun aCloneInspectionFailureStaysInTheFormAndTheChangedFormIsInspectedAgain() =
        runTest(dispatcher) {
            val transport = FakeProxmoxTransport().apply {
                configurationPayload = configurationPayload()
            }
            val vm = viewModel(transport, connected(transport))
            attached(vm)
            val body = mapOf(
                "newid" to 150L, "name" to "web-copy", "full" to 1,
                "storage" to "local-lvm",
            )

            transport.failCloneInspection = CloneInspectionParser.capacityRequired
            vm.requestClone(body)
            advanceUntilIdle()
            assertNull(vm.state.value.pendingClone)
            assertEquals(CloneInspectionParser.capacityRequired.message, vm.state.value.cloneFailure)
            assertEquals(1, transport.cloneInspectionCalls)

            transport.failCloneInspection = null
            vm.requestClone(body + ("target" to "pve2"))
            advanceUntilIdle()
            assertNull(vm.state.value.cloneFailure)
            assertNotNull(vm.state.value.pendingClone)
            assertEquals(2, transport.cloneInspectionCalls)
            assertEquals("pve2", transport.cloneInspectionBodies.last()["target"])
            assertEquals(0, transport.cloneCalls)
        }

    @Test
    fun submitReinspectsAndNeverPostsWhenTheDestinationChanged() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = configurationPayload()
            clonePayload = "UPID:pve1:0000ABCD:00000001:00000002:qmclone:100:root@pam:"
        }
        val vm = viewModel(transport, connected(transport))
        attached(vm)
        vm.requestClone(
            mapOf(
                "newid" to 150L, "name" to "web-copy", "full" to 1,
                "storage" to "local-lvm",
            ),
        )
        advanceUntilIdle()
        assertNotNull(vm.state.value.pendingClone)
        assertEquals(1, transport.cloneInspectionCalls)

        transport.failCloneInspection = CloneInspectionParser.sharedStorageRequired
        vm.confirmClone()
        advanceUntilIdle()
        assertNull(vm.state.value.pendingClone)
        assertEquals(CloneInspectionParser.sharedStorageRequired.message, vm.state.value.failure)
        assertEquals(2, transport.cloneInspectionCalls)
        assertEquals(0, transport.cloneCalls)
    }

    @Test
    fun aFailedClonePresetWriteLeavesTheTaskUncertainAndIsNotResent() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            configurationPayload = cloneSupportPayload()
            configurationPayloadAfterClone = cloneDestinationPayload()
            clonePayload = "UPID:pve1:0000ABCD:00000001:00000002:qmclone:100:root@pam:"
            taskStatusPayload = mapOf(
                "upid" to clonePayload,
                "node" to "pve1",
                "id" to 100,
                "type" to "qmclone",
                "status" to "stopped",
                "exitstatus" to "OK",
            )
            failConfigureClone = com.prady.proxmie.domain.connections.ConnectionFailure(
                com.prady.proxmie.domain.connections.ConnectionProblem.permission,
                "Synthetic cloud-init write refusal.",
            )
        }
        val presets = CloudInitPresetStore()
        val live = connected(transport)
        val vm = viewModel(transport, live, presets = presets)
        val target = TARGET.copy(connectionId = live.state.value.saved!!.id)
        attached(vm, target)
        vm.savePreset("Linux DHCP", "operator", fixtureKey(), "dhcp", "", "", "")
        advanceUntilIdle()
        val preset = vm.state.value.presets.single()
        vm.requestClone(
            mapOf(
                "newid" to 150L, "name" to "web-copy", "full" to 1,
                "storage" to "local-lvm",
            ),
            preset.id,
        )
        advanceUntilIdle()
        vm.confirmClone()
        advanceUntilIdle()

        assertEquals(TrackedTaskState.uncertain, vm.state.value.trackedTask?.state)
        assertTrue(vm.state.value.trackedTask?.message?.contains("cloud-init") == true)
        assertEquals(1, transport.configureCloneCalls)
        assertNotNull(vm.state.value.cloneConfiguration)
        assertTrue(vm.state.value.cloneConfigAttempted)
    }

    @Test
    fun aSuccessfulInstallReservesOnceAndWritesExitedEvidence() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = connected(transport)
        val runs = UpstreamRunStore(MemoryPreferences())
        val runner = FakeInstallRunner()
        val vm = viewModel(transport, live, runs = runs, installer = runner)
        attached(vm)
        vm.selectScript("nginx")
        vm.startInstall("pve1")
        advanceUntilIdle()

        val saved = runs.load().single()
        assertFalse(saved.reviewed)
        assertEquals(UpstreamRunEvidence.exited, saved.evidence)
        assertEquals(0, saved.exitCode)
        assertEquals(saved.id, runner.run?.id)
        assertEquals(saved.id, vm.state.value.pendingRun?.id)
        assertEquals(UpstreamTerminalPhase.exited, vm.state.value.installPhase)

        vm.startInstall("pve1")
        advanceUntilIdle()
        assertEquals(1, runner.opens)
        assertEquals(1, runs.load().size)
        assertNotNull(vm.state.value.failure)
    }

    @Test
    fun reattachingUsesTheSavedSessionWithoutReservingOrReplaying() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = connected(transport)
        val runs = UpstreamRunStore(MemoryPreferences())
        val savedId = live.state.value.saved!!.id
        val run = runs.reserve(
            savedId, "pve1", "nginx", RAW, "f".repeat(64), NOW.toString(),
        )
        runs.observe(run.id, UpstreamRunEvidence.started)
        val runner = FakeInstallRunner()
        val vm = viewModel(transport, live, runs = runs, installer = runner)
        attached(vm)
        assertEquals(run.id, vm.state.value.pendingRun?.id)

        vm.reattachRun()
        advanceUntilIdle()

        assertEquals(run.id, runner.reattached)
        assertEquals(1, runs.load().size)
        assertEquals(UpstreamRunEvidence.exited, runs.load().single().evidence)
        assertTrue(vm.state.value.installOutput.contains("reattached installer output"))
        assertEquals(UpstreamTerminalPhase.exited, vm.state.value.installPhase)
    }

    @Test
    fun aSavedResultRecoversTheExitAndStaysUnreviewed() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = connected(transport)
        val runs = UpstreamRunStore(MemoryPreferences())
        val savedId = live.state.value.saved!!.id
        val run = runs.reserve(
            savedId, "pve1", "nginx", RAW, "f".repeat(64), NOW.toString(),
        )
        val runner = FakeInstallRunner().apply {
            savedOutcome = SavedResultOutcome(
                found = true,
                exitCode = 7,
                message = "The saved receipt reports exit code 7.",
            )
        }
        val vm = viewModel(transport, live, runs = runs, installer = runner)
        attached(vm)

        vm.checkSavedResult()
        advanceUntilIdle()

        assertEquals(run.id, runner.checked)
        val saved = runs.load().single()
        assertEquals(UpstreamRunEvidence.exited, saved.evidence)
        assertEquals(7, saved.exitCode)
        assertFalse(saved.reviewed)
        assertEquals("The saved receipt reports exit code 7.", vm.state.value.savedResultMessage)
        assertEquals(7, vm.state.value.installExitCode)
        assertEquals(UpstreamTerminalPhase.exited, vm.state.value.installPhase)
        assertEquals(run.id, vm.state.value.pendingRun?.id)
    }

    @Test
    fun aMismatchedSavedResultKeepsTheAttemptUnknownAndUnreviewed() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = connected(transport)
        val runs = UpstreamRunStore(MemoryPreferences())
        val savedId = live.state.value.saved!!.id
        val run = runs.reserve(
            savedId, "pve1", "nginx", RAW, "f".repeat(64), NOW.toString(),
        )
        val runner = FakeInstallRunner().apply {
            savedOutcome = SavedResultOutcome(
                found = false,
                exitCode = null,
                message = "The saved command result is unavailable or does not match this attempt.",
            )
        }
        val vm = viewModel(transport, live, runs = runs, installer = runner)
        attached(vm)

        vm.checkSavedResult()
        advanceUntilIdle()

        assertEquals(UpstreamRunEvidence.reserved, runs.load().single().evidence)
        assertFalse(runs.load().single().reviewed)
        assertEquals(run.id, vm.state.value.pendingRun?.id)
        assertTrue(vm.state.value.savedResultMessage!!.contains("does not match"))
    }

    @Test
    fun aCorruptJournalBlocksInstallsBeforeAnyShellOpens() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val prefs = MemoryPreferences()
        prefs.values[UpstreamRunStore.Key] = "{\"schemaVersion\":5,\"records\":[]}"
        val runs = UpstreamRunStore(prefs)
        val runner = FakeInstallRunner()
        val vm = viewModel(transport, connected(transport), runs = runs, installer = runner)
        attached(vm)
        assertFalse(vm.state.value.runReady)
        assertNotNull(vm.state.value.runFailure)

        vm.selectScript("nginx")
        vm.startInstall("pve1")
        advanceUntilIdle()

        assertEquals(0, runner.opens)
        assertEquals("{\"schemaVersion\":5,\"records\":[]}", prefs.values[UpstreamRunStore.Key])
        assertNotNull(vm.state.value.failure)
    }

    @Test
    fun discoveryFillsTheCreateWizardFromRealServerReads() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            nextIdPayload = "151"
            nodeNetworksPayload = listOf(
                mapOf("iface" to "vmbr0", "type" to "bridge", "active" to 1),
                mapOf("iface" to "vmbr1", "type" to "bridge", "active" to 0),
            )
            storageContentPayload = listOf(
                mapOf("volid" to "local:vztmpl/debian-12.tar.zst", "content" to "vztmpl"),
            )
        }
        val vm = viewModel(transport, connected(transport))
        attached(vm)
        val mounts = listOf(
            StorageMount(
                StorageTarget("conn-1", "pve1", "local"),
                StorageStatus.available,
                content = setOf("vztmpl", "rootdir"),
            ),
        )

        vm.discoverNode("pve1", mounts)
        advanceUntilIdle()

        val discovery = vm.state.value.provisionDiscovery
        assertTrue(discovery.ready)
        assertEquals("pve1", discovery.node)
        assertEquals(151L, discovery.nextId?.suggested)
        assertEquals(listOf("vmbr0"), discovery.discovery?.bridges)
        assertEquals(
            listOf("local:vztmpl/debian-12.tar.zst"),
            discovery.discovery?.templates?.map { it.volid },
        )
        assertNull(discovery.failure)
        assertFalse(discovery.loading)
    }

    @Test
    fun emptyDiscoveryIsExplicitAndLeavesNoInventedOptions() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            nextIdPayload = "151"
            nodeNetworksPayload = emptyList<Any?>()
            storageContentPayload = emptyList<Any?>()
        }
        val vm = viewModel(transport, connected(transport))
        attached(vm)

        vm.discoverNode("pve1", emptyList())
        advanceUntilIdle()

        val discovery = vm.state.value.provisionDiscovery
        assertTrue(discovery.ready)
        assertTrue(discovery.discovery?.templates?.isEmpty() == true)
        assertTrue(discovery.discovery?.isos?.isEmpty() == true)
        assertTrue(discovery.discovery?.bridges?.isEmpty() == true)
        assertEquals(151L, discovery.nextId?.suggested)
        assertNull(discovery.failure)
    }

    @Test
    fun aFailedDiscoveryIsReadableAndDoesNotPoisonTheRestOfTheWizard() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport().apply {
            failNodeNetworks = ConnectionFailure(
                com.prady.proxmie.domain.connections.ConnectionProblem.response,
                "Synthetic network read refusal.",
            )
        }
        val vm = viewModel(transport, connected(transport))
        attached(vm)

        vm.discoverNode("pve1", emptyList())
        advanceUntilIdle()

        val discovery = vm.state.value.provisionDiscovery
        assertFalse(discovery.ready)
        assertFalse(discovery.loading)
        assertNull(discovery.result)
        assertEquals("Synthetic network read refusal.", discovery.failure)
        assertNull(vm.state.value.failure)

        vm.dismissProvisionDiscovery()
        assertEquals(ProvisionDiscoveryUiState(), vm.state.value.provisionDiscovery)
    }

    @Test
    fun aPendingAttemptCanBeReviewedToUnlockTheNextInstall() = runTest(dispatcher) {
        val transport = FakeProxmoxTransport()
        val live = connected(transport)
        val runs = UpstreamRunStore(MemoryPreferences())
        val savedId = live.state.value.saved!!.id
        val run = runs.reserve(
            savedId, "pve1", "nginx", RAW, "f".repeat(64), NOW.toString(),
        )
        val vm = viewModel(transport, live, runs = runs, installer = FakeInstallRunner())
        attached(vm)
        assertEquals(run.id, vm.state.value.pendingRun?.id)

        vm.acknowledgeRun()
        advanceUntilIdle()

        assertTrue(runs.load().single().reviewed)
        assertNull(vm.state.value.pendingRun)
        vm.selectScript("nginx")
        vm.startInstall("pve1")
        advanceUntilIdle()
        assertEquals(2, runs.load().size)
    }
}
