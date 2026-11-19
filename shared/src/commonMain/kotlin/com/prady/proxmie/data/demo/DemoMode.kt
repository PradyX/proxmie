package com.prady.proxmie.data.demo

import com.prady.proxmie.domain.companion.AddressKind
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.companion.ServerAddress
import com.prady.proxmie.domain.connections.ApiToken
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionVerification
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.inventory.GuestLiveStatus
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.inventory.LiveInventory
import com.prady.proxmie.domain.inventory.LiveNode
import com.prady.proxmie.domain.inventory.NodeStatus
import com.prady.proxmie.domain.inventory.ResourceMetrics
import com.prady.proxmie.domain.monitoring.NodeStatusDetail
import com.prady.proxmie.domain.monitoring.RrdHistory
import com.prady.proxmie.domain.monitoring.RrdMetric
import com.prady.proxmie.domain.monitoring.RrdPoint
import com.prady.proxmie.domain.monitoring.RrdSeries
import com.prady.proxmie.domain.monitoring.RrdTimeframe
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.storage.StorageMount
import com.prady.proxmie.domain.storage.StorageStatus
import com.prady.proxmie.domain.storage.StorageTarget
import kotlin.math.PI
import kotlin.math.sin
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The local Play Store review profile. This is intentionally not a normal
 * connection: no host lookup, TLS probe, credential exchange or transport call
 * happens for it. Its inventory is generated from the fixtures below.
 */
object DemoMode {
    const val ADDRESS = "demo@playstore"
    const val NAME = "Play Store demo"
    val CONNECTION_ID = "server-" + "d".repeat(32)
    const val TOKEN_ID = "demo@pam!playstore"
    // `.invalid` is reserved and can never resolve to a real host.
    const val URL = "https://demo.proxmie.invalid"

    private const val TOKEN_SECRET = "read-only-demo"
    private val FINGERPRINT = "d".repeat(64)
    private const val NODE_A = "pve-demo"
    private const val NODE_B = "pve-demo-2"
    private const val GB = 1_073_741_824L

    val primary: ServerAddress = ServerAddress.parse(URL)

    val profile: SavedConnection = SavedConnection(
        id = CONNECTION_ID,
        name = NAME,
        primary = primary,
        kind = AddressKind.other,
        tokenId = TOKEN_ID,
        primaryFingerprint = FINGERPRINT,
        autoConnect = true,
    )

    fun matches(input: String): Boolean {
        val normalized = input.trim().trimEnd('/').lowercase()
        return normalized == ADDRESS || normalized == URL || normalized == "https://demo.playstore"
    }

    fun isDemo(connection: SavedConnection?): Boolean =
        connection?.id == CONNECTION_ID

    fun isDemoConnection(connectionId: String): Boolean =
        connectionId == CONNECTION_ID

    fun credential(): ApiToken = ApiToken(TOKEN_ID, TOKEN_SECRET)

    fun session(): ApiToken = ApiToken(TOKEN_ID, TOKEN_SECRET)

    fun certificate(now: Instant): CertificateDetails = CertificateDetails(
        fingerprint = FINGERPRINT,
        subject = "CN=demo.proxmie.invalid",
        issuer = "CN=demo.proxmie.invalid",
        validFrom = now - 30.days,
        validUntil = now + 365.days,
    )

    fun verification(now: Instant): ConnectionVerification = ConnectionVerification(
        version = "8.4.1",
        release = "8.4",
        permissions = mapOf(
            "/" to setOf("Sys.Audit", "VM.Audit", "Datastore.Audit"),
            "/nodes/$NODE_A" to setOf("Sys.Audit", "VM.Audit", "VM.Monitor"),
            "/nodes/$NODE_B" to setOf("Sys.Audit", "VM.Audit", "VM.Monitor"),
        ),
        checkedAt = now,
        activeUrl = URL,
        certificate = certificate(now),
    )

    fun inventory(connectionId: String, sourceUrl: String, now: Instant): LiveInventory =
        LiveInventory(
            connectionId = connectionId,
            sourceUrl = sourceUrl,
            checkedAt = now,
            nodes = listOf(
                LiveNode(
                    name = NODE_A,
                    status = NodeStatus.online,
                    metrics = ResourceMetrics(
                        cpu = 0.18,
                        cpus = 8,
                        memory = 12 * GB,
                        maxMemory = 32 * GB,
                        uptime = 19 * 24 * 60 * 60,
                        netIn = 486 * GB,
                        netOut = 212 * GB,
                    ),
                ),
                LiveNode(
                    name = NODE_B,
                    status = NodeStatus.online,
                    metrics = ResourceMetrics(
                        cpu = 0.07,
                        cpus = 4,
                        memory = 3 * GB,
                        maxMemory = 16 * GB,
                        uptime = 11 * 24 * 60 * 60,
                        netIn = 121 * GB,
                        netOut = 64 * GB,
                    ),
                ),
            ),
            guests = listOf(
                guest(
                    connectionId, NODE_A, 100, GuestKind.vm, "media-server",
                    GuestStatus.running, cpu = 0.12, memory = 6 * GB, maxMemory = 8 * GB,
                    disk = 84 * GB, maxDisk = 128 * GB, uptime = 19 * 24 * 60 * 60,
                    tags = listOf("media", "always-on"),
                ),
                guest(
                    connectionId, NODE_A, 101, GuestKind.vm, "home-assistant",
                    GuestStatus.running, cpu = 0.03, memory = 2 * GB, maxMemory = 4 * GB,
                    disk = 18 * GB, maxDisk = 32 * GB, uptime = 19 * 24 * 60 * 60,
                    tags = listOf("home"),
                ),
                guest(
                    connectionId, NODE_A, 200, GuestKind.container, "adguard",
                    GuestStatus.running, cpu = 0.01, memory = 256 * 1024 * 1024,
                    maxMemory = 1 * GB, disk = 3 * GB, maxDisk = 8 * GB,
                    uptime = 19 * 24 * 60 * 60, tags = listOf("dns"),
                ),
                guest(
                    connectionId, NODE_B, 201, GuestKind.container, "vaultwarden",
                    GuestStatus.running, cpu = 0.01, memory = 384 * 1024 * 1024,
                    maxMemory = 1 * GB, disk = 2 * GB, maxDisk = 8 * GB,
                    uptime = 11 * 24 * 60 * 60, tags = listOf("passwords"),
                ),
                guest(
                    connectionId, NODE_B, 202, GuestKind.container, "paperless-ngx",
                    GuestStatus.running, cpu = 0.02, memory = 768 * 1024 * 1024,
                    maxMemory = 2 * GB, disk = 9 * GB, maxDisk = 32 * GB,
                    uptime = 11 * 24 * 60 * 60, tags = listOf("documents"),
                ),
                guest(
                    connectionId, NODE_A, 102, GuestKind.vm, "windows-lab",
                    GuestStatus.stopped, cpu = 0.0, memory = 0, maxMemory = 8 * GB,
                    disk = 41 * GB, maxDisk = 64 * GB,
                ),
                guest(
                    connectionId, NODE_B, 203, GuestKind.container, "test-runner",
                    GuestStatus.stopped, cpu = 0.0, memory = 0, maxMemory = 2 * GB,
                    disk = 5 * GB, maxDisk = 16 * GB,
                ),
            ),
            storages = listOf(
                storage(NODE_A, "local-lvm", "lvmthin", 182 * GB, 500 * GB),
                storage(NODE_A, "local", "dir", 24 * GB, 100 * GB),
                storage(NODE_B, "local-lvm", "lvmthin", 48 * GB, 250 * GB),
                StorageMount(
                    target = StorageTarget(CONNECTION_ID, NODE_B, "ceph-vm"),
                    status = StorageStatus.available,
                    backend = "rbd",
                    content = setOf("images"),
                    shared = true,
                    used = 1_240 * GB,
                    total = 4_000 * GB,
                ),
            ),
            skippedRows = 0,
            invalidMetrics = 0,
        )

    /** The node page's live counters, so the bundled demo can open a node too. */
    fun nodeDetail(node: String): NodeStatusDetail = NodeStatusDetail(
        node = node,
        uptimeSeconds = 19 * 24 * 60 * 60,
        cpu = if (node == NODE_A) 0.18 else 0.07,
        cpus = if (node == NODE_A) 8 else 4,
        memoryUsed = if (node == NODE_A) 12 * GB else 3 * GB,
        memoryTotal = if (node == NODE_A) 32 * GB else 16 * GB,
        swapUsed = 0,
        swapTotal = 8 * GB,
        rootUsed = 42 * GB,
        rootTotal = 100 * GB,
        loadAverage = listOf(0.42, 0.31, 0.24),
        kernelVersion = "6.8.12-4-pve",
        pveVersion = "pve-manager/8.4.1",
    )

    /**
     * Server-shaped history for the demo cluster. Deterministic waves, one
     * deliberate gap, and no host is ever contacted.
     */
    fun rrdHistory(
        node: String,
        guestId: Long?,
        timeframe: RrdTimeframe,
        now: Instant,
    ): RrdHistory {
        val points = when (timeframe) {
            RrdTimeframe.hour -> 60
            RrdTimeframe.day -> 72
            RrdTimeframe.week -> 84
            RrdTimeframe.month -> 62
            RrdTimeframe.year -> 60
        }
        val step = when (timeframe) {
            RrdTimeframe.hour -> 60L
            RrdTimeframe.day -> 1_200L
            RrdTimeframe.week -> 7_200L
            RrdTimeframe.month -> 43_200L
            RrdTimeframe.year -> 525_600L
        }
        val seed = node.fold(guestId ?: 0L) { acc, ch -> acc * 31 + ch.code }
        val baseCpu = if (guestId == null) 0.16 else 0.09
        val baseMemory = if (guestId == null) 0.44 else 0.62
        val gapAt = (points * 2) / 5
        val mib = 1024.0 * 1024.0

        fun wave(index: Int, base: Double, amplitude: Double, cycles: Double, phase: Double) =
            (base + amplitude * sin(index.toDouble() / points * 2 * PI * cycles + phase + seed % 11 / 5.0))
                .coerceIn(0.0, 1.0)

        fun rate(index: Int, base: Double, amplitude: Double, cycles: Double, phase: Double): Double {
            val swing = (sin(index.toDouble() / points * 2 * PI * cycles + phase) + 1.0) / 2.0
            return (base + amplitude * swing).coerceAtLeast(0.0)
        }

        fun point(index: Int, value: () -> Double): RrdPoint {
            val time = now - (points - index).toLong().seconds
            return if (index == gapAt) RrdPoint(time, null) else RrdPoint(time, value())
        }

        fun series(
            metric: RrdMetric,
            value: (Int) -> Double,
        ) = RrdSeries(metric, (0 until points).map { index -> point(index) { value(index) } })

        return RrdHistory(
            node = node,
            guestId = guestId,
            timeframe = timeframe,
            readAt = now,
            series = listOf(
                series(RrdMetric.cpu) { wave(it, baseCpu, 0.06, 3.0, 0.0) },
                series(RrdMetric.memory) { wave(it, baseMemory, 0.08, 1.0, 0.9) },
                series(RrdMetric.netIn) { rate(it, 2.2 * mib, 1.6 * mib, 4.0, 0.2) },
                series(RrdMetric.netOut) { rate(it, 0.9 * mib, 0.8 * mib, 4.0, 1.4) },
                series(RrdMetric.diskRead) { rate(it, 0.4 * mib, 0.5 * mib, 6.0, 2.1) },
                series(RrdMetric.diskWrite) { rate(it, 0.7 * mib, 0.6 * mib, 6.0, 0.6) },
            ),
        )
    }

    /**
     * The two-second detail read for the demo cluster. Values wobble slightly so
     * the refresh is visible; nothing is contacted.
     */
    fun guestStatus(target: GuestTarget, now: Instant): GuestLiveStatus {
        val guest = inventory(CONNECTION_ID, URL, now).guests
            .firstOrNull { it.kind == target.kind && it.id == target.id }
            ?: return GuestLiveStatus(
                target = target,
                status = GuestStatus.unknown,
                metrics = ResourceMetrics(),
                readAt = now,
            )
        val running = guest.status == GuestStatus.running
        val base = guest.metrics
        val wobble = sin(now.toEpochMilliseconds() / 2_000.0) * 0.008
        return GuestLiveStatus(
            target = target,
            status = guest.status,
            metrics = base.copy(
                cpu = if (running) ((base.cpu ?: 0.0) + wobble).coerceIn(0.0, 1.0) else null,
                memory = if (running) base.memory else null,
                uptime = if (running) base.uptime else null,
            ),
            readAt = now,
        )
    }

    private fun guest(
        connectionId: String,
        node: String,
        id: Long,
        kind: GuestKind,
        name: String,
        status: GuestStatus,
        cpu: Double,
        memory: Long,
        maxMemory: Long,
        disk: Long,
        maxDisk: Long,
        uptime: Long? = null,
        tags: List<String> = emptyList(),
    ) = LiveGuest(
        connectionId = connectionId,
        id = id,
        kind = kind,
        node = node,
        name = name,
        status = status,
        template = false,
        metrics = ResourceMetrics(
            cpu = cpu,
            memory = memory,
            maxMemory = maxMemory,
            disk = disk,
            maxDisk = maxDisk,
            uptime = uptime,
        ),
        tags = tags,
    )

    private fun storage(
        node: String,
        name: String,
        backend: String,
        used: Long,
        total: Long,
    ) = StorageMount(
        target = StorageTarget(CONNECTION_ID, node, name),
        status = StorageStatus.available,
        backend = backend,
        content = setOf("images", "rootdir"),
        shared = false,
        used = used,
        total = total,
    )
}
