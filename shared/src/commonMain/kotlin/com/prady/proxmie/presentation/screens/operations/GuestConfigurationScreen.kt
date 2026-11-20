package com.prady.proxmie.presentation.screens.operations

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.history.OperationHistoryStore
import com.prady.proxmie.domain.changes.DnsOptions
import com.prady.proxmie.domain.changes.GuestChange
import com.prady.proxmie.domain.changes.GuestChangeKind
import com.prady.proxmie.domain.changes.GuestConfiguration
import com.prady.proxmie.domain.changes.HardwareEffect
import com.prady.proxmie.domain.changes.HardwareNumbers
import com.prady.proxmie.domain.changes.NetworkInterface
import com.prady.proxmie.domain.changes.NetworkInterfaces
import com.prady.proxmie.domain.changes.label
import com.prady.proxmie.domain.companion.GuestKind
import com.prady.proxmie.domain.history.HistoryEntry
import com.prady.proxmie.domain.history.HistorySection
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.operations.OperationPhase
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import com.prady.proxmie.presentation.theme.monoFamily
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * The guest configuration editor. It reads the live configuration, keeps the
 * server's digest, and sends one reviewed edit or disk growth. It is deliberately
 * separate from the scripts page: editing a guest is not an installer workflow.
 *
 * The sheet is an inspector: a section rail on the left, one property list on the
 * right, and a footer that states what the change will be. A narrow sheet drops
 * the rail for a row of section tabs so a phone keeps the full pane width.
 */
@Composable
fun GuestConfigurationDialog(
    guestKey: String,
    onDismiss: () -> Unit,
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    viewModel: GuestConfigurationViewModel = koinViewModel(),
    historyStore: OperationHistoryStore = koinInject(),
) {
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val ledger by historyStore.entries.collectAsStateWithLifecycle()
    val guest = inventory.snapshot?.guests?.firstOrNull { it.key == guestKey }
    val changeHistory = ledger.filter { entry ->
        entry.section == HistorySection.changes &&
            entry.guestName == guest?.name &&
            entry.serverName == state.serverName
    }

    LaunchedEffect(guest, inventory.fresh) {
        if (guest != null && inventory.fresh) {
            viewModel.attach(GuestTarget.fromGuest(guest), guest.name)
        }
    }

    val windowHeight = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.height.toDp()
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier.fillMaxSize().padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                // Pinned to the Rack neutral ramp. A tonal elevation tints the
                // sheet with the scheme's surfaceTint (the warm brick accent),
                // which left the pane brown while the rail and every control
                // stayed cool — the sheet's own surfaces must share one family.
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                tonalElevation = 0.dp,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .height(windowHeight * 0.9f),
            ) {
                when {
                    guest == null -> Box(
                        Modifier.fillMaxSize().padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (inventory.loading) "Reading this guest…"
                            else "This guest is no longer in the cluster. Close and refresh.",
                        )
                    }
                    state.configuration == null && state.loading -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }
                    else -> GuestConfigurationContent(
                        fresh = inventory.fresh,
                        state = state,
                        onSave = viewModel::requestEdit,
                        onGrow = viewModel::requestGrow,
                        onConfirm = viewModel::confirm,
                        onDismissPending = viewModel::dismissPending,
                        onDismissReceipt = viewModel::dismissReceipt,
                        onRefresh = viewModel::load,
                        onCheckHistory = viewModel::checkHistory,
                        onResolveHistory = viewModel::resolveHistory,
                        onClose = onDismiss,
                        history = changeHistory,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

/**
 * True when the sheet is too narrow to put a row's hint beside its label, so it
 * moves under the label instead of squeezing it out.
 */
private val LocalStackedRowHints = compositionLocalOf { false }

/** The sections of the editor. Each one owns the fields it can change. */
private enum class ConfigurationSection(val label: String) {
    cpu("CPU"),
    memory("Memory"),
    disks("Disks"),
    network("Network"),
    options("Options"),
    activity("Activity"),
}

@Composable
internal fun GuestConfigurationContent(
    fresh: Boolean,
    state: GuestConfigurationUiState,
    onSave: (Map<String, Any?>) -> Unit,
    onGrow: (String, String) -> Unit,
    onConfirm: () -> Unit,
    onDismissPending: () -> Unit,
    onDismissReceipt: () -> Unit,
    onRefresh: () -> Unit,
    onCheckHistory: (String) -> Unit,
    onResolveHistory: (String) -> Unit,
    onClose: () -> Unit,
    history: List<HistoryEntry> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val configuration = state.configuration
    // Seeded from the parsed read itself, keyed on its digest: the form is never
    // drawn with blank fields and a fresh read resets it without an effect pass.
    val digest = configuration?.digest
    var sectionName by rememberSaveable(digest) { mutableStateOf(ConfigurationSection.cpu.name) }
    val section = ConfigurationSection.entries.firstOrNull { it.name == sectionName }
        ?: ConfigurationSection.cpu
    var name by rememberSaveable(digest) { mutableStateOf(configuration?.name.orEmpty()) }
    var cores by rememberSaveable(digest) {
        mutableStateOf(configuration?.cores?.toString().orEmpty())
    }
    var sockets by rememberSaveable(digest) {
        mutableStateOf(configuration?.sockets?.toString().orEmpty())
    }
    var vcpus by rememberSaveable(digest) {
        mutableStateOf(configuration?.vcpus?.toString().orEmpty())
    }
    var cpuunits by rememberSaveable(digest) {
        mutableStateOf(configuration?.cpuunits?.toString().orEmpty())
    }
    var cpulimit by rememberSaveable(digest) {
        mutableStateOf(configuration?.cpulimit?.let(::numberText).orEmpty())
    }
    var memory by rememberSaveable(digest) {
        mutableStateOf(configuration?.memory?.toString().orEmpty())
    }
    var balloon by rememberSaveable(digest) {
        mutableStateOf(configuration?.balloon?.toString().orEmpty())
    }
    var shares by rememberSaveable(digest) {
        mutableStateOf(configuration?.shares?.toString().orEmpty())
    }
    var swap by rememberSaveable(digest) {
        mutableStateOf(configuration?.swap?.toString().orEmpty())
    }
    var tags by rememberSaveable(digest) { mutableStateOf(configuration?.tags.orEmpty()) }
    // Proxmox stores one space-separated `nameserver` string; the sheet shows
    // two fields and keeps whatever the guest holds beyond them untouched.
    var dns1 by rememberSaveable(digest) {
        mutableStateOf(configuration?.nameserver?.split(' ')?.getOrNull(0).orEmpty())
    }
    var dns2 by rememberSaveable(digest) {
        mutableStateOf(configuration?.nameserver?.split(' ')?.getOrNull(1).orEmpty())
    }
    val dnsExtra = configuration?.nameserver
        ?.split(' ')
        ?.drop(2)
        ?.filter { it.isNotBlank() }
        ?.joinToString(" ")
        .orEmpty()
    var searchdomain by rememberSaveable(digest) {
        mutableStateOf(configuration?.searchdomain.orEmpty())
    }
    var startup by rememberSaveable(digest) { mutableStateOf(configuration?.startup.orEmpty()) }
    var onboot by rememberSaveable(digest) { mutableStateOf(configuration?.onboot == true) }
    var disk by rememberSaveable(digest) {
        mutableStateOf(configuration?.disks?.keys?.firstOrNull().orEmpty())
    }
    var size by rememberSaveable(digest) { mutableStateOf("") }
    var formError by rememberSaveable(digest) { mutableStateOf<String?>(null) }
    var diskMenu by remember { mutableStateOf(false) }
    var nicDraft by remember { mutableStateOf<NetworkInterface?>(null) }
    var nicAdding by remember { mutableStateOf(false) }

    val editable = configuration != null &&
        fresh &&
        !configuration.locked &&
        !configuration.template &&
        !state.busy
    val vm = configuration?.target?.kind == GuestKind.vm
    val kind = configuration?.target?.kind ?: GuestKind.vm
    val displayName = if (configuration?.nameKey == "hostname") "Hostname" else "Name"

    val warnings = buildList {
        if (!fresh) {
            add("The guest list is last known, so editing is disabled until it refreshes.")
        }
        configuration?.let {
            if (it.locked) {
                add("This guest is locked. Proxmox must clear the lock before its configuration can change.")
            }
            if (it.template) {
                add("Templates are read-only here. Clone the template before editing a guest.")
            }
        }
    }

    // What the form would change against the read it was seeded from. Display
    // only: the domain still decides the body and rejects anything unchanged.
    val deltas = configuration?.let {
        formDeltas(
            configuration = it,
            name = name,
            cores = cores,
            sockets = sockets,
            vcpus = vcpus,
            cpuunits = cpuunits,
            cpulimit = cpulimit,
            memory = memory,
            balloon = balloon,
            shares = shares,
            swap = swap,
            tags = tags,
            startup = startup,
            onboot = onboot,
            vm = vm,
        )
    }.orEmpty()
    val changedKeys = deltas.mapTo(linkedSetOf()) { it.key }

    // DNS has its own review and its own deltas: a NIC change submits from its
    // dialog, while these two fields go through the footer.
    val dnsDeltas = configuration?.let { current ->
        buildList {
            val servers = DnsOptions.compose(dns1, dns2, dnsExtra)
            if (servers != current.nameserver) {
                add(
                    FormDelta(
                        key = "nameserver",
                        label = "DNS servers",
                        from = current.nameserver.ifEmpty { "—" },
                        to = servers.ifEmpty { "none" },
                    ),
                )
            }
            val domain = searchdomain.trim()
            if (domain != current.searchdomain) {
                add(
                    FormDelta(
                        key = "searchdomain",
                        label = "Search domain",
                        from = current.searchdomain.ifEmpty { "—" },
                        to = domain.ifEmpty { "none" },
                    ),
                )
            }
        }
    }.orEmpty()
    val dnsOffered = configuration != null &&
        (kind == GuestKind.container || configuration.cloudInit)

    fun was(key: String): String? = deltas.firstOrNull { it.key == key }?.let { "was ${it.from}" }

    fun dnsWas(key: String): String? =
        dnsDeltas.firstOrNull { it.key == key }?.let { "was ${it.from}" }

    fun hint(key: String, fallback: String?): String? = was(key) ?: fallback

    fun discardForm() {
        val current = configuration ?: return
        name = current.name
        cores = current.cores?.toString().orEmpty()
        sockets = current.sockets?.toString().orEmpty()
        vcpus = current.vcpus?.toString().orEmpty()
        cpuunits = current.cpuunits?.toString().orEmpty()
        cpulimit = current.cpulimit?.let(::numberText).orEmpty()
        memory = current.memory?.toString().orEmpty()
        balloon = current.balloon?.toString().orEmpty()
        shares = current.shares?.toString().orEmpty()
        swap = current.swap?.toString().orEmpty()
        tags = current.tags
        dns1 = current.nameserver.split(' ').getOrNull(0).orEmpty()
        dns2 = current.nameserver.split(' ').getOrNull(1).orEmpty()
        searchdomain = current.searchdomain
        startup = current.startup
        onboot = current.onboot
        size = ""
        formError = null
    }

    /** DNS is written on its own, so its review carries only those two keys. */
    fun reviewDns() {
        val current = configuration ?: return
        val servers = DnsOptions.compose(dns1, dns2, dnsExtra)
        val domain = searchdomain.trim()
        val badBox = listOf("DNS 1" to dns1, "DNS 2" to dns2).firstOrNull { (_, value) ->
            value.trim().isNotEmpty() && !DnsOptions.validAddress(value)
        }
        if (badBox != null) {
            formError = "${badBox.first} is one IPv4 or IPv6 address."
            return
        }
        if (domain.isNotEmpty() && !DnsOptions.validSearchDomain(domain)) {
            formError = "The search domain is one domain name, such as lan or corp.example.com."
            return
        }
        val desired = linkedMapOf<String, Any?>()
        if (servers.isNotEmpty()) desired["nameserver"] = servers
        if (domain.isNotEmpty()) desired["searchdomain"] = domain
        val removed = buildList {
            if (servers.isEmpty() && current.nameserver.isNotEmpty()) add("nameserver")
            if (domain.isEmpty() && current.searchdomain.isNotEmpty()) add("searchdomain")
        }
        if (removed.isNotEmpty()) desired["delete"] = removed.joinToString(",")
        if (desired.isEmpty()) {
            formError = "Change a DNS value first."
            return
        }
        formError = null
        onSave(desired)
    }

    fun review() {
        val current = configuration ?: return
        val desired = linkedMapOf<String, Any?>()
        desired[current.nameKey] = name.trim()
        var problem: String? = null
        fun numeric(key: String, raw: String, label: String, integral: Boolean = true) {
            if (raw.isBlank() || problem != null) return
            val value = raw.trim().toDoubleOrNull()
            if (value == null) {
                problem = "$label must be a number."
                return
            }
            if (integral && value % 1.0 != 0.0) {
                problem = "$label must be a whole number."
                return
            }
            desired[key] = value
        }
        numeric("cores", cores, "Cores")
        if (vm) {
            numeric("sockets", sockets, "Sockets")
            numeric("vcpus", vcpus, "vCPUs")
            numeric("balloon", balloon, "Balloon minimum")
            numeric("shares", shares, "Memory shares")
        } else {
            numeric("swap", swap, "Swap")
        }
        numeric("cpuunits", cpuunits, "CPU units")
        numeric("cpulimit", cpulimit, "CPU limit", integral = false)
        numeric("memory", memory, "Memory")
        if (problem != null) {
            formError = problem
            return
        }
        if (vm) {
            val memoryMiB = (desired["memory"] as? Number)?.toInt() ?: current.memory ?: 0
            val balloonMiB = (desired["balloon"] as? Number)?.toInt() ?: current.balloon ?: 0
            if (balloonMiB > memoryMiB) {
                formError = "The balloon minimum cannot be above the memory."
                return
            }
            val coreCount = (desired["cores"] as? Number)?.toInt() ?: current.cores ?: 0
            val vcpuCount = (desired["vcpus"] as? Number)?.toInt() ?: current.vcpus ?: 0
            if (vcpuCount > coreCount) {
                formError = "Hot-plugged vCPUs cannot exceed the core count."
                return
            }
        }
        desired["tags"] = tags.trim()
        if (startup.trim().isNotEmpty()) desired["startup"] = startup.trim()
        desired["onboot"] = if (onboot) 1 else 0
        formError = null
        onSave(desired)
    }

    fun reviewGrowth() {
        val value = size.trim().toLongOrNull()
        if (value == null || value <= 0) {
            formError = "Enter the new total disk size in whole GiB."
            return
        }
        formError = null
        onGrow(disk, "${value}G")
    }

    BoxWithConstraints(modifier) {
        val wide = maxWidth >= 620.dp
        val controlWidth = if (wide) 148.dp else 118.dp
        val textWidth = if (wide) 208.dp else 150.dp

        val pending = configuration?.let(::railPending)
        val meta = listOfNotNull(
            state.target?.let { target ->
                "${if (target.kind == GuestKind.container) "LXC" else "VM"} ${target.id}"
            },
            state.serverName.ifBlank { null },
        ).joinToString(" · ")

        val pane: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize()) {
                PaneHeader(
                    title = section.label,
                    blurb = sectionBlurb(section, configuration),
                    running = configuration?.running,
                )
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                ) {
                    if (warnings.isNotEmpty()) {
                        Notice(
                            lines = warnings,
                            container = MaterialTheme.colorScheme.errorContainer,
                            content = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    state.failure?.let { message ->
                        Notice(
                            title = "This change did not complete",
                            lines = listOf(message),
                            container = MaterialTheme.colorScheme.errorContainer,
                            content = MaterialTheme.colorScheme.onErrorContainer,
                            action = "Refresh configuration" to onRefresh,
                        )
                    }
                    formError?.let { message ->
                        Notice(
                            lines = listOf(message),
                            container = MaterialTheme.colorScheme.errorContainer,
                            content = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    if (!wide) {
                        pending?.let { note ->
                            PendingNote(
                                note,
                                Modifier.fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 8.dp),
                            )
                        }
                    }
                    state.receipt?.let { receipt ->
                        Box(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                            ChangeReceipt(receipt, onDismiss = onDismissReceipt)
                        }
                    }

                    if (configuration == null) {
                        Card(Modifier.fillMaxWidth().padding(20.dp)) {
                            Column(
                                Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("Configuration not read", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "The guest's configuration could not be loaded. Retry before editing.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(onClick = onRefresh) { Text("Read configuration") }
                            }
                        }
                    } else {
                        when (section) {
                            ConfigurationSection.cpu -> {
                                InspectorRow(
                                    label = "Cores",
                                    hint = hint("cores", effectWord(configuration, "cores")),
                                    changed = "cores" in changedKeys,
                                    controlWidth = controlWidth,
                                ) {
                                    NumberControl(
                                        value = cores,
                                        onValueChange = { cores = it },
                                        enabled = editable,
                                        min = HardwareNumbers.minimum(HardwareNumbers.cores, kind),
                                    )
                                }
                                if (vm) {
                                    InspectorRow(
                                        label = "Sockets",
                                        hint = hint("sockets", effectWord(configuration, "sockets")),
                                        changed = "sockets" in changedKeys,
                                        controlWidth = controlWidth,
                                    ) {
                                        NumberControl(
                                            value = sockets,
                                            onValueChange = { sockets = it },
                                            enabled = editable,
                                            min = HardwareNumbers.minimum(HardwareNumbers.sockets, kind),
                                        )
                                    }
                                    InspectorRow(
                                        label = "Hot-plug vCPUs",
                                        hint = hint("vcpus", effectWord(configuration, "vcpus")),
                                        changed = "vcpus" in changedKeys,
                                        controlWidth = controlWidth,
                                    ) {
                                        NumberControl(
                                            value = vcpus,
                                            onValueChange = { vcpus = it },
                                            enabled = editable,
                                            min = HardwareNumbers.minimum(HardwareNumbers.vcpus, kind),
                                        )
                                    }
                                }
                                InspectorRow(
                                    label = "CPU units",
                                    hint = hint("cpuunits", "weight"),
                                    changed = "cpuunits" in changedKeys,
                                    controlWidth = controlWidth,
                                ) {
                                    NumberControl(
                                        value = cpuunits,
                                        onValueChange = { cpuunits = it },
                                        enabled = editable,
                                        stepper = false,
                                        step = 100.0,
                                        min = HardwareNumbers.minimum(HardwareNumbers.cpuunits, kind),
                                    )
                                }
                                InspectorRow(
                                    label = "CPU limit",
                                    hint = hint("cpulimit", "0 = no limit"),
                                    changed = "cpulimit" in changedKeys,
                                    controlWidth = controlWidth,
                                ) {
                                    NumberControl(
                                        value = cpulimit,
                                        onValueChange = { cpulimit = it },
                                        enabled = editable,
                                        stepper = false,
                                        decimal = true,
                                        step = 0.25,
                                    )
                                }
                            }

                            ConfigurationSection.memory -> {
                                InspectorRow(
                                    label = "Memory",
                                    hint = hint("memory", effectWord(configuration, "memory")),
                                    changed = "memory" in changedKeys,
                                    controlWidth = controlWidth,
                                ) {
                                    NumberControl(
                                        value = memory,
                                        onValueChange = { memory = it },
                                        enabled = editable,
                                        step = 256.0,
                                        min = HardwareNumbers.minimum(HardwareNumbers.memory, kind),
                                    )
                                }
                                if (vm) {
                                    InspectorRow(
                                        label = "Balloon minimum",
                                        hint = hint("balloon", effectWord(configuration, "balloon")),
                                        changed = "balloon" in changedKeys,
                                        controlWidth = controlWidth,
                                    ) {
                                        NumberControl(
                                            value = balloon,
                                            onValueChange = { balloon = it },
                                            enabled = editable,
                                            step = 256.0,
                                        )
                                    }
                                    InspectorRow(
                                        label = "Memory shares",
                                        hint = hint("shares", "default 1000"),
                                        changed = "shares" in changedKeys,
                                        controlWidth = controlWidth,
                                    ) {
                                        NumberControl(
                                            value = shares,
                                            onValueChange = { shares = it },
                                            enabled = editable,
                                            stepper = false,
                                            step = 100.0,
                                        )
                                    }
                                } else {
                                    InspectorRow(
                                        label = "Swap",
                                        hint = hint("swap", effectWord(configuration, "swap")),
                                        changed = "swap" in changedKeys,
                                        controlWidth = controlWidth,
                                    ) {
                                        NumberControl(
                                            value = swap,
                                            onValueChange = { swap = it },
                                            enabled = editable,
                                            step = 256.0,
                                        )
                                    }
                                }
                            }

                            ConfigurationSection.disks -> {
                                if (configuration.disks.isEmpty()) {
                                    Text(
                                        "This guest reports no disk this build can grow.",
                                        Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    InspectorRow(
                                        label = "Disk",
                                        hint = configuration.disks[disk]?.let { "${gibText(it)} GiB" },
                                        controlWidth = textWidth,
                                    ) {
                                        Box {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                modifier = Modifier.fillMaxWidth().height(36.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .clickable(enabled = editable) { diskMenu = true },
                                            ) {
                                                Row(
                                                    Modifier.padding(horizontal = 12.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        disk.ifBlank { "Choose a disk" },
                                                        Modifier.weight(1f),
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        maxLines = 1,
                                                    )
                                                    Text(
                                                        "▾",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                            DropdownMenu(
                                                expanded = diskMenu,
                                                onDismissRequest = { diskMenu = false },
                                            ) {
                                                configuration.disks.forEach { (diskName, bytes) ->
                                                    DropdownMenuItem(
                                                        text = {
                                                            Text("$diskName · ${gibText(bytes)} GiB")
                                                        },
                                                        onClick = {
                                                            disk = diskName
                                                            diskMenu = false
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    InspectorRow(
                                        label = "New total size",
                                        hint = "GiB",
                                        controlWidth = controlWidth,
                                    ) {
                                        NumberControl(
                                            value = size,
                                            onValueChange = { size = it },
                                            enabled = editable && disk.isNotBlank(),
                                            stepper = false,
                                        )
                                    }
                                }
                            }

                            ConfigurationSection.network -> {
                                if (configuration.network.isEmpty()) {
                                    Text(
                                        "This guest has no network interface.",
                                        Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                configuration.network.forEach { nic ->
                                    NetworkRow(
                                        nic = nic,
                                        enabled = editable,
                                        onEdit = { nicDraft = nic },
                                    )
                                }
                                Row(
                                    Modifier.fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(
                                        onClick = { nicAdding = true },
                                        enabled = editable && configuration.freeNetworkSlot != null,
                                    ) { Text("Add interface") }
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        configuration.freeNetworkSlot?.let { "next slot $it" }
                                            ?: "every slot is in use",
                                        style = MaterialTheme.typography.labelSmall
                                            .copy(fontFamily = monoFamily()),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (dnsOffered) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                    )
                                    InspectorRow(
                                        label = "DNS 1",
                                        hint = dnsWas("nameserver")
                                            ?: if (vm) "cloud-init" else "from DHCP",
                                        changed = "nameserver" in dnsDeltas.map { it.key },
                                        controlWidth = textWidth,
                                    ) {
                                        TextControl(
                                            value = dns1,
                                            onValueChange = { dns1 = it },
                                            enabled = editable,
                                            placeholder = "1.1.1.1",
                                        )
                                    }
                                    InspectorRow(
                                        label = "DNS 2",
                                        hint = "optional",
                                        changed = "nameserver" in dnsDeltas.map { it.key },
                                        controlWidth = textWidth,
                                    ) {
                                        TextControl(
                                            value = dns2,
                                            onValueChange = { dns2 = it },
                                            enabled = editable,
                                            placeholder = "8.8.8.8",
                                        )
                                    }
                                    if (dnsExtra.isNotEmpty()) {
                                        InspectorRow(
                                            label = "DNS 3+",
                                            hint = "kept",
                                            controlWidth = textWidth,
                                        ) {
                                            Box(
                                                Modifier.fillMaxWidth(),
                                                contentAlignment = Alignment.CenterStart,
                                            ) {
                                                Text(
                                                    dnsExtra,
                                                    style = MaterialTheme.typography.labelSmall
                                                        .copy(fontFamily = monoFamily()),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                    InspectorRow(
                                        label = "Search domain",
                                        hint = dnsWas("searchdomain") ?: "optional",
                                        changed = "searchdomain" in dnsDeltas.map { it.key },
                                        controlWidth = textWidth,
                                    ) {
                                        TextControl(
                                            value = searchdomain,
                                            onValueChange = { searchdomain = it },
                                            enabled = editable,
                                            placeholder = "lan",
                                        )
                                    }
                                } else {
                                    Text(
                                        "A VM takes its DNS from the guest OS. These fields appear " +
                                            "when the VM has a cloud-init drive.",
                                        Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            ConfigurationSection.options -> {
                                InspectorRow(
                                    label = displayName,
                                    hint = was(configuration.nameKey),
                                    changed = configuration.nameKey in changedKeys,
                                    controlWidth = textWidth,
                                ) {
                                    TextControl(
                                        value = name,
                                        onValueChange = { name = it },
                                        enabled = editable,
                                    )
                                }
                                InspectorRow(
                                    label = "Tags",
                                    hint = was("tags") ?: "semicolons",
                                    changed = "tags" in changedKeys,
                                    controlWidth = textWidth,
                                ) {
                                    TextControl(
                                        value = tags,
                                        onValueChange = { tags = it },
                                        enabled = editable,
                                        placeholder = "none",
                                    )
                                }
                                InspectorRow(
                                    label = "Startup order",
                                    hint = was("startup") ?: "order=1,up=5",
                                    changed = "startup" in changedKeys,
                                    controlWidth = textWidth,
                                ) {
                                    TextControl(
                                        value = startup,
                                        onValueChange = { startup = it },
                                        enabled = editable,
                                        placeholder = "not set",
                                    )
                                }
                                InspectorRow(
                                    label = "Start on boot",
                                    hint = was("onboot"),
                                    changed = "onboot" in changedKeys,
                                    controlWidth = controlWidth,
                                ) {
                                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                                        Switch(
                                            checked = onboot,
                                            onCheckedChange = { onboot = it },
                                            enabled = editable,
                                        )
                                    }
                                }
                            }

                            ConfigurationSection.activity -> {
                                Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                                    GuestChangeHistory(
                                        records = history,
                                        failure = state.historyFailure,
                                        busy = state.busy,
                                        onCheck = { onCheckHistory(it.id) },
                                        onResolve = { onResolveHistory(it.id) },
                                    )
                                    if (history.isEmpty()) {
                                        Text(
                                            "No change has been sent from this device yet.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Spacer(Modifier.height(16.dp))
                                    Text(
                                        "Proxmie does not change guest permissions, hookscripts or " +
                                            "hardware this build cannot validate.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                if (configuration != null &&
                    section != ConfigurationSection.activity &&
                    (section != ConfigurationSection.network || dnsOffered)
                ) {
                    val networkSection = section == ConfigurationSection.network
                    val sectionDeltas = if (networkSection) dnsDeltas else deltas
                    PaneFooter(
                        summary = when {
                            section == ConfigurationSection.disks ->
                                disk.ifBlank { "No disk chosen" }
                            sectionDeltas.isEmpty() ->
                                if (networkSection) "No DNS change" else "No unsaved changes"
                            sectionDeltas.size == 1 ->
                                "${sectionDeltas.first().label} " +
                                    "${sectionDeltas.first().from} → ${sectionDeltas.first().to}"
                            else -> "${sectionDeltas.size} changes"
                        },
                        muted = section == ConfigurationSection.disks || sectionDeltas.isEmpty(),
                        discardLabel = if (section == ConfigurationSection.disks) null else "Discard",
                        onDiscard = ::discardForm,
                        actionLabel = when {
                            section == ConfigurationSection.disks -> "Review disk growth"
                            networkSection -> "Review DNS change"
                            else -> "Review change"
                        },
                        actionEnabled = editable && when {
                            section == ConfigurationSection.disks ->
                                disk.isNotBlank() && size.trim().isNotEmpty()
                            networkSection -> dnsDeltas.isNotEmpty()
                            else -> true
                        },
                        onAction = when {
                            section == ConfigurationSection.disks -> ::reviewGrowth
                            networkSection -> ::reviewDns
                            else -> ::review
                        },
                        stacked = !wide,
                    )
                }
            }
        }

        if (wide) {
            Row(Modifier.fillMaxSize()) {
                ConfigurationRail(
                    guestName = configuration?.name ?: state.guestName.ifBlank { "Guest" },
                    meta = meta,
                    section = section,
                    cores = railCores(cores),
                    memory = railMemory(configuration, memory),
                    network = configuration?.let { guest ->
                        when (val count = guest.network.size) {
                            0 -> "none"
                            1 -> "1 NIC"
                            else -> "$count NICs"
                        }
                    },
                    pending = pending,
                    onSelect = { sectionName = it.name },
                    onRefresh = onRefresh,
                    onClose = onClose,
                    modifier = Modifier.width(196.dp).fillMaxHeight(),
                )
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    CompositionLocalProvider(LocalStackedRowHints provides !wide) { pane() }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Configuration",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            listOfNotNull(
                                state.guestName.ifBlank { null },
                                meta.ifBlank { null },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    TextButton(onClick = onRefresh, enabled = !state.busy) { Text("Refresh") }
                    TextButton(onClick = onClose) { Text("Close") }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ConfigurationSection.entries.forEach { entry ->
                        SectionChip(
                            label = entry.label,
                            selected = entry == section,
                            onClick = { sectionName = entry.name },
                        )
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    CompositionLocalProvider(LocalStackedRowHints provides !wide) { pane() }
                }
            }
        }
    }

    state.pending?.let { pending ->
        val reviewed = configuration ?: return@let
        ReviewDialog(
            pending = pending,
            configuration = reviewed,
            onDismiss = onDismissPending,
            onConfirm = onConfirm,
        )
    }

    val edited = configuration
    nicDraft?.let { nic ->
        NetworkInterfaceDialog(
            kind = edited?.target?.kind ?: GuestKind.vm,
            slot = nic.slot,
            existing = nic,
            effect = edited?.networkEffect ?: HardwareEffect.restart,
            onDismiss = { nicDraft = null },
            onSave = { wire ->
                nicDraft = null
                onSave(mapOf(nic.slot to wire))
            },
            onDetach = if (edited == null || !editable) null else {
                {
                    nicDraft = null
                    onSave(mapOf("delete" to nic.slot))
                }
            },
        )
    }
    val slotToAdd = if (nicAdding) edited?.freeNetworkSlot else null
    slotToAdd?.let { slot ->
        NetworkInterfaceDialog(
            kind = edited?.target?.kind ?: GuestKind.vm,
            slot = slot,
            existing = null,
            containerName = NetworkInterfaces.containerName(edited?.network?.size ?: 0),
            effect = edited?.networkEffect ?: HardwareEffect.restart,
            onDismiss = { nicAdding = false },
            onSave = { wire ->
                nicAdding = false
                onSave(mapOf(slot to wire))
            },
            onDetach = null,
        )
    }
}

/** The left rail: who this is, where to go, what the server already queued. */
@Composable
private fun ConfigurationRail(
    guestName: String,
    meta: String,
    section: ConfigurationSection,
    cores: String?,
    memory: String?,
    network: String?,
    pending: String?,
    onSelect: (ConfigurationSection) -> Unit,
    onRefresh: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .padding(start = 14.dp, end = 14.dp, top = 18.dp, bottom = 10.dp),
    ) {
        Text(
            "Configuration",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFamily()),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            guestName,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Text(
            meta,
            Modifier.padding(top = 2.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFamily()),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
        Spacer(Modifier.height(16.dp))
        ConfigurationSection.entries.forEach { entry ->
            RailEntry(
                label = entry.label,
                summary = when (entry) {
                    ConfigurationSection.cpu -> cores
                    ConfigurationSection.memory -> memory
                    ConfigurationSection.network -> network
                    else -> null
                },
                selected = entry == section,
                onClick = { onSelect(entry) },
            )
            Spacer(Modifier.height(2.dp))
        }
        Spacer(Modifier.weight(1f))
        pending?.let {
            Spacer(Modifier.height(12.dp))
            PendingNote(it, Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            TextButton(onClick = onRefresh, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                Text("Refresh")
            }
            TextButton(onClick = onClose, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                Text("Close")
            }
        }
    }
}

@Composable
private fun RailEntry(
    label: String,
    summary: String?,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val bar = colors.primary
    Row(
        Modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) colors.surfaceContainerHigh else colors.surfaceContainerLowest)
            .clickable(enabled = enabled, onClick = onClick)
            .drawBehind {
                if (selected) drawRect(bar, size = Size(2.dp.toPx(), size.height))
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        summary?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFamily()),
                color = if (selected) colors.primary else colors.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SectionChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier.clip(RoundedCornerShape(9.dp)).clickable(onClick = onClick),
    ) {
        Text(
            label,
            Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun PaneHeader(title: String, blurb: String?, running: Boolean?) {
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 20.dp, top = 18.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                Modifier.weight(1f),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (running != null) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (running) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                ) {
                    Text(
                        if (running) "RUNNING" else "STOPPED",
                        Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFamily()),
                        color = if (running) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
        blurb?.let {
            Text(
                it,
                Modifier.padding(top = 3.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * One property: name on the left, what it means or what it was next to it, and a
 * single control on the right. A row the form would change is filled so the
 * difference from the server is visible without opening the review dialog.
 */
@Composable
private fun InspectorRow(
    label: String,
    hint: String? = null,
    changed: Boolean = false,
    controlWidth: Dp = 148.dp,
    control: @Composable () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .then(
                if (changed) {
                    Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)
                } else {
                    Modifier
                },
            ),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                // The label, its hint and the control read as one field to a screen
                // reader: the control has no floating label of its own.
                .semantics(mergeDescendants = true) {}
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (LocalStackedRowHints.current) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                    )
                    hint?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFamily()),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Text(
                    label,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                hint?.let {
                    Text(
                        it,
                        // A long hint (a NIC's bridge, VLANs and flags) runs into the
                        // label without a gap of its own.
                        Modifier.padding(start = 12.dp, end = 12.dp),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFamily()),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(Modifier.width(controlWidth)) { control() }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
    }
}

/**
 * A numeric value you can type into and, where a step is meaningful, nudge with
 * − and +. One control for every number keeps the column aligned, and the pill
 * is the only affordance needed: no stroke, no floating label.
 */
@Composable
private fun NumberControl(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    stepper: Boolean = true,
    step: Double = 1.0,
    min: Double = 0.0,
    decimal: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val mono = monoFamily()

    fun adjust(direction: Double) {
        val current = value.trim().toDoubleOrNull() ?: min
        val next = (current + direction * step).coerceAtLeast(min)
        onValueChange(if (decimal) trimDecimal(next) else next.toInt().toString())
    }

    Row(modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
        if (stepper) {
            StepButton("−", enabled) { adjust(-1.0) }
        }
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(9.dp))
                .background(colors.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    fontFamily = mono,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
                ),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number,
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            )
        }
        if (stepper) {
            StepButton("+", enabled) { adjust(1.0) }
        }
    }
}

@Composable
private fun StepButton(glyph: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .width(29.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(9.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            glyph,
            style = MaterialTheme.typography.titleMedium,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        )
    }
}

@Composable
private fun TextControl(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    placeholder: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyMedium.copy(
        fontFamily = monoFamily(),
        color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
    )
    Box(
        Modifier
            .fillMaxWidth()
            .height(36.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(colors.surfaceContainerHigh),
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            textStyle = style,
            cursorBrush = SolidColor(colors.primary),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty() && placeholder != null) {
                        Text(
                            placeholder,
                            style = style,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    inner()
                }
            },
        )
    }
}

/**
 * One interface in the section: its slot, what it is wired to, and the one
 * action the row offers. The summary takes its own line because a NIC's
 * bridge, VLAN and flags do not fit beside a label in a 720 dp sheet.
 */
@Composable
private fun NetworkRow(nic: NetworkInterface, enabled: Boolean, onEdit: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .semantics(mergeDescendants = true) {}
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    nic.slot,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                Text(
                    nic.summary,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFamily()),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onEdit, enabled = enabled) { Text("Edit") }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
    }
}

/**
 * One interface: its bridge, VLAN tag and flags. The MAC address, an LXC's
 * `name` and any static `ip`/`gw` are not shown as fields because they are not
 * edited — they travel through the write exactly as the server holds them.
 */
@Composable
private fun NetworkInterfaceDialog(
    kind: GuestKind,
    slot: String,
    existing: NetworkInterface?,
    containerName: String = "eth0",
    effect: HardwareEffect,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onDetach: (() -> Unit)?,
) {
    val vm = kind == GuestKind.vm
    val colors = MaterialTheme.colorScheme
    var model by remember(slot) { mutableStateOf(existing?.model ?: NetworkInterfaces.defaultModel) }
    var bridge by remember(slot) { mutableStateOf(existing?.bridge.orEmpty()) }
    var tag by remember(slot) { mutableStateOf(existing?.tag?.toString().orEmpty()) }
    var rate by remember(slot) {
        mutableStateOf(existing?.rate?.let { NetworkInterfaces.rateText(it) }.orEmpty())
    }
    var firewall by remember(slot) { mutableStateOf(existing?.firewall == true) }
    var linkDown by remember(slot) { mutableStateOf(existing?.linkDown == true) }
    var problem by remember(slot) { mutableStateOf<String?>(null) }

    fun submit() {
        val bridgeText = bridge.trim()
        if (bridgeText.isEmpty()) {
            problem = "A bridge or vnet is required."
            return
        }
        val tagValue = tag.trim().takeIf { it.isNotEmpty() }?.let { text ->
            val parsed = text.toIntOrNull()
            if (parsed == null || parsed !in 1..4094) {
                problem = "A VLAN tag is a whole number from 1 to 4094."
                return
            }
            parsed
        }
        val rateValue = if (vm) {
            rate.trim().takeIf { it.isNotEmpty() }?.let { text ->
                val parsed = text.toDoubleOrNull()
                if (parsed == null || parsed <= 0.0) {
                    problem = "The rate is a positive number of MB/s."
                    return
                }
                parsed
            }
        } else {
            null
        }
        val wire = existing?.with(bridgeText, tagValue, rateValue, firewall, linkDown)
            ?: NetworkInterfaces.create(kind, model, bridgeText, tagValue, containerName)
        if (!NetworkInterfaces.valid(wire, kind)) {
            problem = "Proxmox would not accept that interface. Check the bridge name."
            return
        }
        problem = null
        onSave(wire)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = colors.surfaceContainerLowest,
            shadowElevation = 24.dp,
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(24.dp),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    if (existing == null) "Add interface" else "Interface ${existing.slot}",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                Text(
                    existing?.summary ?: "New interface in slot $slot.",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFamily()),
                    color = colors.onSurfaceVariant,
                )
                if (existing == null && vm) {
                    DialogField("Model") {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            NetworkInterfaces.vmModels.forEach { name ->
                                SectionChip(
                                    label = name,
                                    selected = name == model,
                                    onClick = { model = name },
                                )
                            }
                        }
                    }
                }
                DialogField("Bridge or vnet") {
                    TextControl(
                        value = bridge,
                        onValueChange = { bridge = it },
                        enabled = true,
                        placeholder = "vmbr0",
                    )
                }
                DialogField("VLAN tag") {
                    NumberControl(
                        value = tag,
                        onValueChange = { tag = it },
                        enabled = true,
                        stepper = false,
                    )
                }
                if (vm) {
                    DialogField("Rate limit · MB/s") {
                        NumberControl(
                            value = rate,
                            onValueChange = { rate = it },
                            enabled = true,
                            stepper = false,
                            decimal = true,
                            step = 1.0,
                        )
                    }
                }
                ToggleLine("Firewall", firewall) { firewall = it }
                if (vm) ToggleLine("Link down", linkDown) { linkDown = it }
                Text(
                    if (effect == HardwareEffect.live) {
                        "Applies to the running guest."
                    } else {
                        "Used at the guest's next start."
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFamily()),
                    color = colors.onSurfaceVariant,
                )
                existing?.mac?.let { mac ->
                    Text(
                        "$mac and any static address stay as the server holds them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                problem?.let { message ->
                    Text(message, style = MaterialTheme.typography.bodySmall, color = colors.error)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    onDetach?.let { detach ->
                        TextButton(onClick = detach) {
                            Text("Detach", color = colors.error)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(4.dp))
                    Button(onClick = ::submit) {
                        Text(if (existing == null) "Add interface" else "Save")
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogField(label: String, control: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFamily()),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        control()
    }
}

@Composable
private fun ToggleLine(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PendingNote(note: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(10.dp))
            .padding(10.dp),
    ) {
        Text(
            "Next start",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFamily()),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            note,
            Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A banner for a state the sheet cannot fix by itself. */
@Composable
private fun Notice(
    lines: List<String>,
    container: androidx.compose.ui.graphics.Color,
    content: androidx.compose.ui.graphics.Color,
    title: String? = null,
    action: Pair<String, () -> Unit>? = null,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(container)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        title?.let { Text(it, style = MaterialTheme.typography.titleSmall, color = content) }
        lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = content) }
        action?.let { (label, onClick) ->
            TextButton(
                onClick = onClick,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp),
            ) { Text(label, color = content) }
        }
    }
}

/** The pane's action bar: what would change, and the one button that sends it. */
@Composable
private fun PaneFooter(
    summary: String?,
    muted: Boolean,
    discardLabel: String?,
    onDiscard: () -> Unit,
    actionLabel: String,
    actionEnabled: Boolean,
    onAction: () -> Unit,
    stacked: Boolean = false,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        if (stacked) {
            Column(
                Modifier.fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            ) {
                FooterSummary(summary, muted)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    discardLabel?.let { TextButton(onClick = onDiscard) { Text(it) } }
                    Spacer(Modifier.width(4.dp))
                    FooterAction(actionLabel, actionEnabled, onAction)
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth()
                    .padding(start = 24.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) { FooterSummary(summary, muted) }
                discardLabel?.let { TextButton(onClick = onDiscard) { Text(it) } }
                Spacer(Modifier.width(4.dp))
                FooterAction(actionLabel, actionEnabled, onAction)
            }
        }
    }
}

@Composable
private fun FooterSummary(summary: String?, muted: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (!muted) {
            Box(
                Modifier.size(6.dp).clip(RoundedCornerShape(3.dp))
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
        summary?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFamily()),
                color = if (muted) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FooterAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 40.dp),
    ) {
        Text(label)
    }
}

@Composable
private fun sectionBlurb(
    section: ConfigurationSection,
    configuration: GuestConfiguration?,
): String? {
    val running = configuration?.running == true
    return when (section) {
        ConfigurationSection.cpu, ConfigurationSection.memory -> if (running) {
            "Hot-plugged values reach the running guest; the rest wait for its next start."
        } else {
            "The guest is stopped, so these values are stored now and used when it starts."
        }
        ConfigurationSection.disks ->
            "Proxmox can grow a disk, never shrink one here. The new size is the total."
        ConfigurationSection.network -> if (configuration?.networkEffect == HardwareEffect.live) {
            "Each interface is written whole; hotplug carries the change to the running guest."
        } else {
            "Each interface is written whole and used when the guest starts; the MAC and any static address are kept."
        }
        ConfigurationSection.options -> "Identity, tags and startup behaviour."
        ConfigurationSection.activity -> "Changes Proxmie has sent for this guest."
    }
}

/** "live", or when the guest picks the value up. */
private fun effectWord(configuration: GuestConfiguration, key: String): String =
    if (configuration.effectFor(key) == HardwareEffect.live) "live" else "next start"

private fun railCores(text: String): String? = text.trim().takeIf { it.isNotEmpty() }

/** 1024 MiB reads as 1 GiB; anything else keeps the MiB the field stores. */
private fun railMemory(configuration: GuestConfiguration?, text: String): String? {
    val value = text.trim().toIntOrNull() ?: configuration?.memory ?: return null
    if (value >= 1024 && value % 1024 == 0) return "${value / 1024} GiB"
    return "$value MiB"
}

/** What the server already holds for this guest and will apply at the next start. */
private fun railPending(configuration: GuestConfiguration): String? {
    if (configuration.pending.isEmpty()) return null
    val parts = configuration.pending.entries.map { (key, value) ->
        val label = HardwareNumbers.forKey(key)?.label ?: fieldLabel(key)
        if (value == null) "$label removed" else "$label ${formatValue(key, value)}"
    }
    return "${parts.joinToString(", ")} already queued on the server."
}

/** One field the form would change, against the read it was seeded from. */
private data class FormDelta(val key: String, val label: String, val from: String, val to: String)

private fun formDeltas(
    configuration: GuestConfiguration,
    name: String,
    cores: String,
    sockets: String,
    vcpus: String,
    cpuunits: String,
    cpulimit: String,
    memory: String,
    balloon: String,
    shares: String,
    swap: String,
    tags: String,
    startup: String,
    onboot: Boolean,
    vm: Boolean,
): List<FormDelta> {
    val deltas = mutableListOf<FormDelta>()

    fun number(key: String, text: String, server: Number?, label: String) {
        val parsed = text.trim().toDoubleOrNull() ?: return
        val previous = server?.toDouble()
        if (previous != null && previous == parsed) return
        deltas += FormDelta(
            key = key,
            label = label,
            from = previous?.let(::numberText) ?: "—",
            to = numberText(parsed),
        )
    }

    fun text(key: String, value: String, server: String, label: String) {
        if (value.trim() == server.trim()) return
        deltas += FormDelta(key, label, server.trim().ifEmpty { "—" }, value.trim().ifEmpty { "—" })
    }

    text(configuration.nameKey, name, configuration.name, "Name")
    number("cores", cores, configuration.cores, HardwareNumbers.cores.label)
    if (vm) {
        number("sockets", sockets, configuration.sockets, HardwareNumbers.sockets.label)
        number("vcpus", vcpus, configuration.vcpus, HardwareNumbers.vcpus.label)
        number("balloon", balloon, configuration.balloon, HardwareNumbers.balloon.label)
        number("shares", shares, configuration.shares, HardwareNumbers.shares.label)
    } else {
        number("swap", swap, configuration.swap, HardwareNumbers.swap.label)
    }
    number("cpuunits", cpuunits, configuration.cpuunits, HardwareNumbers.cpuunits.label)
    number("cpulimit", cpulimit, configuration.cpulimit, HardwareNumbers.cpulimit.label)
    number("memory", memory, configuration.memory, HardwareNumbers.memory.label)
    text("tags", tags, configuration.tags, "Tags")
    text("startup", startup, configuration.startup, "Startup")
    if (onboot != configuration.onboot) {
        deltas += FormDelta(
            key = "onboot",
            label = "Start on boot",
            from = if (configuration.onboot) "On" else "Off",
            to = if (onboot) "On" else "Off",
        )
    }
    return deltas
}

private fun numberText(value: Double): String =
    if (value == value.toInt().toDouble()) value.toInt().toString() else trimDecimal(value)

private fun trimDecimal(value: Double): String {
    val rounded = (value * 100).toLong() / 100.0
    return if (rounded == rounded.toLong().toDouble()) {
        rounded.toLong().toString()
    } else {
        rounded.toString()
    }
}

/**
 * Flutter's `GuestChangeRecords` block at the bottom of the configuration
 * sheet. Flutter renders no heading and nothing at all when the filtered
 * ledger is empty, so neither does this.
 *
 * Check is shown only when the receipt still carries the Proxmox task
 * identity needed by [GuestChangesRepository.track]. Mark reviewed is the
 * local acknowledgment Flutter also performs; neither control is decorative.
 */
@Composable
fun GuestChangeHistory(
    records: List<HistoryEntry>,
    failure: String? = null,
    busy: Boolean = false,
    onCheck: (HistoryEntry) -> Unit,
    onResolve: (HistoryEntry) -> Unit,
) {
    if (records.isEmpty() && failure == null) return
    var resolving by remember { mutableStateOf<HistoryEntry?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        failure?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        records.forEach { entry ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        entry.guestId?.let { "${entry.guestName} · $it" } ?: entry.guestName,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "${historyActionLabel(entry.summary)} · ${entry.phase.name}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    entry.message?.let { message ->
                        Text(message, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (entry.phase == OperationPhase.accepted || entry.phase == OperationPhase.running) {
                        Text(
                            "Accepted by the server. Waiting for the verified result.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    if (entry.phase == OperationPhase.succeeded && entry.message == null) {
                        Text(
                            "Verified by server readback.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (entry.canCheck) {
                        TextButton(
                            onClick = { onCheck(entry) },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Check outcome") }
                    }
                    if (entry.phase == OperationPhase.uncertain) {
                        TextButton(
                            onClick = { resolving = entry },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Mark reviewed in Proxmox") }
                    }
                }
            }
        }
    }
    resolving?.let { entry ->
        AlertDialog(
            onDismissRequest = { resolving = null },
            title = { Text("Mark reviewed in Proxmox") },
            text = {
                Text(
                    "Only continue after checking the guest and task in Proxmox. " +
                        "This releases the local operation reservation; it does not confirm success.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        resolving = null
                        onResolve(entry)
                    },
                ) { Text("Mark reviewed in Proxmox") }
            },
            dismissButton = {
                TextButton(onClick = { resolving = null }) { Text("Cancel") }
            },
        )
    }
}

/** Flutter's `changeLabel` copy for the action line in a change record. */
private fun historyActionLabel(summary: String): String = when (summary) {
    "Edit configuration" -> "Save configuration"
    "Grow disk" -> "Grow guest disk"
    "Take snapshot" -> "Create snapshot"
    "Roll back" -> "Roll back to snapshot"
    else -> summary
}

@Composable
private fun ChangeReceipt(change: GuestChange, onDismiss: () -> Unit) {
    val running = change.tracking
    Card(
        colors = CardDefaults.cardColors(
            containerColor = when (change.phase) {
                OperationPhase.succeeded -> MaterialTheme.colorScheme.secondaryContainer
                OperationPhase.failed, OperationPhase.rejected -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (running) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.size(8.dp))
                }
                Text(
                    "${change.kind.label} · ${change.phase.name}",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Text(
                when (change.phase) {
                    OperationPhase.submitting -> "Sending this to the server once."
                    OperationPhase.accepted -> "The server accepted this change."
                    OperationPhase.running -> "The server is applying this change."
                    OperationPhase.succeeded -> "The server accepted the change."
                    OperationPhase.failed -> "The server reported that this did not finish cleanly."
                    OperationPhase.rejected -> "The server did not accept this change. Nothing was changed."
                    OperationPhase.uncertain ->
                        "Contact with the server was lost after sending. Check the guest in Proxmox " +
                            "before trying again."
                    OperationPhase.resolved -> "This change was resolved."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            change.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!running) TextButton(onClick = onDismiss) { Text("Dismiss") }
        }
    }
}

@Composable
private fun ReviewDialog(
    pending: com.prady.proxmie.domain.changes.PreparedGuestChange,
    configuration: GuestConfiguration,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val grow = pending.kind == GuestChangeKind.grow
    val fields = pending.body.filterKeys { it != "digest" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (grow) "Grow this disk?" else "Apply this configuration?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${pending.serverName} · ${pending.target.node} · " +
                        "${pending.target.kind.name} ${pending.target.id}",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (grow) {
                    val disk = fields["disk"]?.toString().orEmpty()
                    val before = configuration.disks[disk]?.let(::gibText) ?: "unknown"
                    Text("$disk: $before GiB → ${fields["size"]}")
                    Text(
                        "Proxmox performs the resize. This cannot be undone here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    fields.forEach { (key, value) ->
                        Text(
                            "${fieldLabel(key)}: " +
                                "${configuration.config[key]?.toString()?.takeIf { it.isNotEmpty() } ?: "—"}" +
                                " → ${formatValue(key, value)}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (!grow) {
                    Text(
                        effectHint(configuration, fields.keys.toList()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "Proxmie will send this request once and keep its receipt.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) { Text(if (grow) "Grow disk" else "Apply change") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * What the server will do with these values: a running guest takes a hot-pluggable
 * value now and everything else at its next start. Stated from the live status
 * and `hotplug` setting, never assumed.
 */
private fun effectHint(configuration: GuestConfiguration, keys: List<String>): String {
    if (!configuration.running) {
        return "Stopped guest: these values are saved now and used when it starts."
    }
    val live = keys.filter { configuration.effectFor(it) == HardwareEffect.live }
    val later = keys.filter { configuration.effectFor(it) != HardwareEffect.live }
    fun names(list: List<String>): String =
        list.joinToString(", ") { HardwareNumbers.forKey(it)?.label ?: it }
    return buildList {
        if (live.isNotEmpty()) add("Applies now: ${names(live)}.")
        if (later.isNotEmpty()) add("At the next start: ${names(later)}.")
    }.joinToString(" ")
}

private fun fieldLabel(key: String): String = when {
    NetworkInterfaces.slotPattern.matches(key) -> key
    key == "delete" -> "Detach interface"
    else -> when (key) {
    "name" -> "Name"
    "hostname" -> "Hostname"
    "cores" -> "Cores"
    "sockets" -> "Sockets"
    "vcpus" -> "Hot-plugged vCPUs"
    "cpuunits" -> "CPU units"
    "cpulimit" -> "CPU limit"
    "memory" -> "Memory (MiB)"
    "balloon" -> "Balloon minimum (MiB)"
    "shares" -> "Memory shares"
    "swap" -> "Swap (MiB)"
    "tags" -> "Tags"
    "startup" -> "Startup order"
    "onboot" -> "Start on boot"
    "disk" -> "Disk"
    "size" -> "Size"
    else -> key
    }
}

private fun formatValue(key: String, value: Any?): String = when {
    key == "onboot" -> if (value == 1 || value == true) "On" else "Off"
    key == "tags" && value?.toString().isNullOrBlank() -> "—"
    else -> value?.toString() ?: "—"
}

private fun gibText(bytes: Long): String =
    if (bytes % 1_073_741_824L == 0L) {
        (bytes / 1_073_741_824L).toString()
    } else {
        val tenths = ((bytes / 1_073_741_824.0) * 10).toLong()
        "${tenths / 10}.${tenths % 10}"
    }
