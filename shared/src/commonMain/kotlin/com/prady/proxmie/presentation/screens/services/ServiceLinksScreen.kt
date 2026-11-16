package com.prady.proxmie.presentation.screens.services

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.data.appearance.AppearanceRepository
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.services.ServiceIconLibrary
import com.prady.proxmie.data.services.ServiceIconLibraryState
import com.prady.proxmie.domain.appearance.isDark
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.services.DiscoveredService
import com.prady.proxmie.domain.services.ServiceAddress
import com.prady.proxmie.domain.services.ServiceEndpoint
import com.prady.proxmie.domain.services.ServiceIconEntry
import com.prady.proxmie.domain.services.ServiceIconVariant
import com.prady.proxmie.domain.services.ServiceLink
import com.prady.proxmie.presentation.components.PushedPage
import com.prady.proxmie.presentation.screens.operations.GuestGlyph
import com.prady.proxmie.presentation.screens.operations.GuestGlyphIcon
import com.prady.proxmie.presentation.components.ServiceIconBadge
import com.prady.proxmie.presentation.screens.inventory.InventoryViewModel
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * Managing a connection's services, matching Flutter's surface: saved links
 * are a local, ordered list opened exactly as stored; discovery is a separate
 * user-started read of running guests. The screen never invents a loading or
 * authorization state for the local list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServiceLinksScreen(
    onBack: () -> Unit,
    viewModel: ServiceLinksViewModel = koinViewModel(),
    inventoryViewModel: InventoryViewModel = koinViewModel(),
    live: LiveConnectionController = koinInject(),
    iconLibrary: ServiceIconLibrary = koinInject(),
    appearance: AppearanceRepository = koinInject(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val appearanceState by appearance.state.collectAsStateWithLifecycle()
    val darkSurface = appearanceState.isDark(isSystemInDarkTheme())
    val inventory by inventoryViewModel.uiState.collectAsStateWithLifecycle()
    val connection by live.state.collectAsStateWithLifecycle()
    val iconState by iconLibrary.state.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current
    var editing by remember { mutableStateOf<ServiceLink?>(null) }
    var adding by remember { mutableStateOf(false) }
    var discovered by remember { mutableStateOf<DiscoveredService?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { iconLibrary.ensureLoaded() }
    LaunchedEffect(connection.saved?.id, connection.saved?.name) {
        viewModel.attach(
            connection.saved?.id,
            connection.saved?.name.orEmpty(),
            connection.saved?.primary?.url,
        )
    }
    DisposableEffect(inventoryViewModel) {
        inventoryViewModel.startMonitoring()
        onDispose { inventoryViewModel.stopMonitoring() }
    }

    fun open(link: ServiceLink) {
        openError = try {
            uriHandler.openUri(link.url)
            null
        } catch (_: Exception) {
            "No app on this device can open ${link.url}."
        }
    }

    PushedPage(title = "Your services", onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Open a service to change its name, address or port, or move it to " +
                        "change the order Home shows.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (state.connectionId == null) {
                Card(Modifier.fillMaxWidth()) {
                    Text(
                        "Connect a server to manage its services.",
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(state.serverName, style = MaterialTheme.typography.titleMedium)
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(8.dp),
                                    )
                                    .clickable { adding = true }
                                    .semantics { contentDescription = "Add service" }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                GuestGlyphIcon(
                                    glyph = GuestGlyph.plus,
                                    tint = MaterialTheme.colorScheme.primary,
                                    size = 13.dp,
                                )
                                Text(
                                    "Add service",
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        if (state.loadingLinks) {
                            CircularProgressIndicator()
                        } else if (state.links.isEmpty()) {
                            Text(
                                "No services yet. Add one with the button, or discover web " +
                                    "services on your running VMs and LXCs below.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        } else {
                            state.links.forEachIndexed { index, link ->
                                ServiceLinkRow(
                                    link = link,
                                    icon = iconState.bytesFor(link.icon, link.iconVariant),
                                    index = index,
                                    lastIndex = state.links.lastIndex,
                                    onOpen = { open(link) },
                                    onEdit = { editing = link },
                                    onMove = { target -> viewModel.move(link.id, target) },
                                )
                            }
                        }
                    }
                }

                openError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                }

                ServiceDiscoverySection(
                    state = state.discovery,
                    inventory = inventory,
                    onStart = { viewModel.startDiscovery(inventory.snapshot?.guests.orEmpty()) },
                    onStop = viewModel::cancelDiscovery,
                    onReview = { discovered = it },
                )
            }
        }
    }

    if (adding) {
        ServiceLinkDialog(
            link = null,
            defaultUrl = state.connectionUrl,
            iconLibrary = iconLibrary,
            darkSurface = darkSurface,
            onDismiss = { adding = false },
            onSave = { label, url, icon, variant ->
                val error = viewModel.add(label, url, icon, variant)
                if (error == null) adding = false
                error
            },
        )
    }
    editing?.let { link ->
        ServiceLinkDialog(
            link = link,
            defaultUrl = state.connectionUrl,
            iconLibrary = iconLibrary,
            darkSurface = darkSurface,
            onDismiss = { editing = null },
            onDelete = {
                viewModel.remove(link.id)
                editing = null
            },
            onSave = { label, url, icon, variant ->
                val error = viewModel.update(link.id, label, url, icon, variant)
                if (error == null) editing = null
                error
            },
        )
    }
    discovered?.let { result ->
        ServiceLinkDialog(
            link = null,
            discovered = result,
            defaultUrl = state.connectionUrl,
            iconLibrary = iconLibrary,
            darkSurface = darkSurface,
            onDismiss = { discovered = null },
            onSave = { label, url, icon, variant ->
                val error = viewModel.add(label, url, icon, variant)
                if (error == null) discovered = null
                error
            },
        )
    }
}

@Composable
private fun ServiceLinkRow(
    link: ServiceLink,
    icon: ByteArray?,
    index: Int,
    lastIndex: Int,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onMove: (Int) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ServiceIconBadge(
            bytes = icon,
            label = link.label,
            variant = link.iconVariant,
            size = 40.dp,
        )
        Spacer(Modifier.width(8.dp))
        Column(
            Modifier.weight(1f).clickable(onClick = onOpen).padding(vertical = 8.dp),
        ) {
            Text(link.label, style = MaterialTheme.typography.titleSmall)
            Text(
                link.addressLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        ServiceActionIcon(
            glyph = GuestGlyph.arrowUp,
            description = "Move ${link.label} up",
            enabled = index > 0,
            onClick = { onMove(index - 1) },
        )
        ServiceActionIcon(
            glyph = GuestGlyph.arrowDown,
            description = "Move ${link.label} down",
            enabled = index < lastIndex,
            onClick = { onMove(index + 1) },
        )
        ServiceActionIcon(
            glyph = GuestGlyph.edit,
            description = "Edit ${link.label}",
            onClick = onEdit,
        )
    }
}

/** A quiet 32dp icon action; the disabled order edges read as dimmed, not hidden. */
@Composable
private fun ServiceActionIcon(
    glyph: GuestGlyph,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .alpha(if (enabled) 1f else .28f)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        GuestGlyphIcon(
            glyph = glyph,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            size = 15.dp,
        )
    }
}

@Composable
private fun ServiceDiscoverySection(
    state: ServiceDiscoveryUiState,
    inventory: com.prady.proxmie.presentation.screens.inventory.InventoryUiState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onReview: (DiscoveredService) -> Unit,
) {
    val ready = inventory.snapshot != null && inventory.fresh
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Text("Discover guest services", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(5.dp))
            Text(
                "Find web services on running guests. VMs need a guest agent, and this " +
                    "device must reach the guest network.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(13.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DiscoveryControl(
                    glyph = GuestGlyph.search,
                    label = "Discover services",
                    accent = true,
                    enabled = ready && !state.busy,
                    onClick = onStart,
                )
                if (state.busy) {
                    DiscoveryControl(
                        glyph = GuestGlyph.stop,
                        label = "Stop",
                        accent = false,
                        enabled = true,
                        onClick = onStop,
                    )
                }
            }
            if (!ready) {
                Spacer(Modifier.height(9.dp))
                Text(
                    "Reconnect and refresh Home before discovering guest services.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.busy) {
                Spacer(Modifier.height(12.dp))
                val fraction = if (state.total == 0) null else {
                    (state.checked.toFloat() / state.total).coerceIn(0f, 1f)
                }
                if (fraction == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                } else {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "${state.checked} / ${state.total} checked",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // With results on screen the rows and their chevrons say what to do;
            // the message is only worth the space when nothing came back.
            if (state.results.isEmpty()) {
                state.message?.let { message ->
                    Spacer(Modifier.height(10.dp))
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.results.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                state.results.forEachIndexed { index, result ->
                    if (index == 0) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f),
                        )
                    }
                    DiscoveredServiceRow(result, onReview)
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f),
                    )
                }
            }
            if (state.notes.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Guests needing attention · ${state.notes.size}",
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 12.5.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(5.dp))
                state.notes.forEach { note ->
                    Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** The bordered control this page uses for its two actions; accent shows the primary one. */
@Composable
private fun DiscoveryControl(
    glyph: GuestGlyph,
    label: String,
    accent: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    val tone = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .alpha(if (enabled) 1f else .45f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        GuestGlyphIcon(glyph = glyph, tint = tone, size = 14.dp)
        Text(
            label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = tone,
        )
    }
}

@Composable
private fun DiscoveredServiceRow(result: DiscoveredService, onReview: (DiscoveredService) -> Unit) {
    val otherAddresses = result.endpoints.size - 1
    Row(
        Modifier.fillMaxWidth().padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                result.label,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.5.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                buildString {
                    append(guestLabel(result.guest))
                    append(" · ")
                    append(result.endpoint.uri)
                    if (otherAddresses > 0) append(" · +$otherAddresses")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!result.endpoint.verified) {
                Spacer(Modifier.height(3.dp))
                Text(
                    "TLS unverified · check before saving",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        ServiceActionIcon(
            glyph = GuestGlyph.chevronRight,
            description = "Review ${result.label}",
            onClick = { onReview(result) },
        )
    }
}

private fun guestLabel(guest: LiveGuest): String =
    "${if (guest.kind.name == "vm") "VM" else "LXC"} ${guest.id} · ${guest.name}"

/**
 * One add/edit form. The address starts from the connection, the port box
 * starts empty for a new service, and the exact URL is shown before anything
 * is stored. Editing resumes the stored values and keeps the id and position.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServiceLinkDialog(
    link: ServiceLink?,
    defaultUrl: String?,
    iconLibrary: ServiceIconLibrary,
    darkSurface: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, String?, ServiceIconVariant) -> String?,
    discovered: DiscoveredService? = null,
    onDelete: (() -> Unit)? = null,
) {
    val iconState by iconLibrary.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val initial = remember(link, discovered, defaultUrl) {
        val source = when {
            discovered != null -> discovered.endpoint.uri
            link != null -> link.url
            else -> defaultUrl
        }
        val parts = source?.let(ServiceAddress::fromUrl)
        val fallbackParts = defaultUrl?.let(ServiceAddress::fromUrl)
        FormSeed(
            name = link?.label ?: discovered?.label.orEmpty(),
            scheme = parts?.scheme ?: "https",
            location = parts?.host?.let { if (':' in it) "[$it]" else it }.orEmpty(),
            path = parts?.suffix.orEmpty(),
            port = when {
                parts == null -> ""
                discovered != null -> parts.port?.toString().orEmpty()
                link != null -> parts.port?.toString().orEmpty()
                else -> ""
            },
            fallbackPort = if (discovered == null && link == null) {
                fallbackParts?.port?.toString().orEmpty()
            } else {
                ""
            },
            connectionPrefix = fallbackParts?.host?.let(ServiceAddress::hostPrefix),
        )
    }
    var name by remember(initial) { mutableStateOf(initial.name) }
    var scheme by remember(initial) { mutableStateOf(initial.scheme) }
    var location by remember(initial) { mutableStateOf(initial.location + initial.path) }
    var port by remember(initial) { mutableStateOf(initial.port) }
    var addressTouched by remember(initial) { mutableStateOf(link != null || discovered != null) }
    var error by remember(initial) { mutableStateOf<String?>(null) }
    var selectedEndpoint by remember(initial) { mutableStateOf(discovered?.endpoint) }
    var icon by remember(initial) { mutableStateOf<ServiceIconEntry?>(null) }
    var iconVariant by remember(initial) {
        mutableStateOf(link?.iconVariant ?: ServiceIconVariant.base)
    }
    // Editing is an explicit choice; a new link follows an exact name match
    // until the user picks or clears an icon by hand.
    var iconPickedByHand by remember(initial) { mutableStateOf(link != null) }
    var iconCleared by remember(initial) { mutableStateOf(false) }
    var iconBusy by remember(initial) { mutableStateOf(false) }
    var iconNote by remember(initial) { mutableStateOf<String?>(null) }
    var iconQuery by remember(initial) { mutableStateOf(initial.name) }
    var iconRequest by remember(initial) { mutableStateOf(0) }
    var browsingIcons by remember(initial) { mutableStateOf(false) }

    LaunchedEffect(iconState.ready, link?.icon) {
        val slug = link?.icon ?: return@LaunchedEffect
        if (icon != null) return@LaunchedEffect
        val entry = iconState.catalog?.get(slug) ?: return@LaunchedEffect
        icon = entry
        iconVariant = link.iconVariant
    }

    fun chooseIcon(entry: ServiceIconEntry, automatic: Boolean) {
        val request = ++iconRequest
        val variant = entry.preferredVariant(darkSurface)
        icon = entry
        iconVariant = variant
        iconBusy = true
        iconNote = null
        if (!automatic) iconPickedByHand = true
        scope.launch {
            val stored = iconLibrary.acquire(entry, variant)
            if (request != iconRequest) return@launch
            iconBusy = false
            if (!stored) {
                icon = null
                iconNote = "That icon couldn’t be downloaded. Check your connection and tap " +
                    "it again — the service can be saved without it."
            }
        }
    }

    fun clearIcon() {
        iconRequest++
        icon = null
        iconNote = null
        iconPickedByHand = true
        iconCleared = true
        iconBusy = false
    }

    fun chooseEndpoint(endpoint: ServiceEndpoint) {
        val parts = ServiceAddress.fromUrl(endpoint.uri) ?: return
        selectedEndpoint = endpoint
        scheme = parts.scheme
        location = parts.host.let { if (':' in it) "[$it]" else it } + parts.suffix
        port = parts.port?.toString().orEmpty()
        addressTouched = true
    }

    val effectivePort = when {
        port.isNotBlank() -> port
        discovered == null && link == null -> initial.fallbackPort
        else -> ""
    }
    val preview = ServiceAddress.compose(scheme, location, effectivePort)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (link == null) "Add a service" else "Edit service") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { value ->
                        val prefix = ServiceAddress.hostPrefix(location)
                        if (!addressTouched && initial.connectionPrefix != null &&
                            prefix != null && !addressTouched
                        ) {
                            val label = ServiceAddress.hostLabelFromName(value)
                                ?: initial.connectionPrefix
                            val swapped = ServiceAddress.withHostPrefix(location, label)
                            if (swapped != null) location = swapped
                        }
                        name = value
                        iconQuery = value
                        if (!iconPickedByHand) {
                            val match = iconLibrary.exactMatch(value)
                            if (match != null && match.slug != icon?.slug) {
                                chooseIcon(match, automatic = true)
                            }
                        }
                    },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                IconPickerRow(
                    icon = icon,
                    variant = iconVariant,
                    label = name,
                    library = iconState,
                    busy = iconBusy,
                    note = iconNote,
                    onBrowse = { browsingIcons = true },
                    onClear = ::clearIcon,
                )
                val suggestions = if (iconState.degraded) {
                    emptyList()
                } else {
                    iconLibrary.search(iconQuery, limit = 6)
                }
                if (suggestions.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        suggestions.forEach { entry ->
                            FilterChip(
                                selected = entry.slug == icon?.slug,
                                onClick = { chooseIcon(entry, automatic = false) },
                                label = { Text(entry.title, maxLines = 1) },
                            )
                        }
                    }
                }
                if (discovered != null && discovered.endpoints.size > 1) {
                    Text("Discovered address", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        discovered.endpoints.forEach { endpoint ->
                            FilterChip(
                                selected = selectedEndpoint == endpoint,
                                onClick = { chooseEndpoint(endpoint) },
                                label = { Text(endpoint.host) },
                            )
                        }
                    }
                }
                Text("Scheme", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ServiceAddress.schemes.forEach { candidate ->
                        FilterChip(
                            selected = scheme == candidate,
                            onClick = { scheme = candidate },
                            label = { Text(candidate) },
                        )
                    }
                }
                OutlinedTextField(
                    value = location,
                    onValueChange = { value ->
                        addressTouched = true
                        val pasted = ServiceAddress.fromUrl(value)
                        if (pasted != null && "://" in value) {
                            scheme = pasted.scheme
                            location = pasted.host.let { if (':' in it) "[$it]" else it } + pasted.suffix
                            port = pasted.port?.toString().orEmpty()
                        } else {
                            location = value
                        }
                    },
                    label = { Text("Address") },
                    placeholder = { Text("media.lan") },
                    supportingText = { Text("Starts as your connection address. Edit it if the service runs elsewhere.") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text("Port") },
                    placeholder = { Text("8096") },
                    supportingText = {
                        Text(
                            if (initial.fallbackPort.isEmpty()) {
                                "Leave it empty for the default http or https port."
                            } else {
                                "Leave it empty to keep your connection's port (${initial.fallbackPort})."
                            },
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Opens", style = MaterialTheme.typography.labelLarge)
                Text(
                    preview ?: "Enter an address to see the exact URL.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val url = ServiceAddress.compose(scheme, location, effectivePort)
                if (url == null) {
                    error = "That address cannot be opened. Use an http:// or https:// " +
                        "hostname or IP address."
                    return@Button
                }
                // Before the catalog resolves, keep an edited link's existing
                // icon unless the user explicitly cleared it.
                val selectedIcon = icon?.slug ?: if (iconCleared || iconNote != null) {
                    null
                } else {
                    link?.icon
                }
                val selectedVariant = if (selectedIcon != null && selectedIcon == link?.icon) {
                    link.iconVariant
                } else {
                    iconVariant
                }
                val failure = onSave(name, url, selectedIcon, selectedVariant)
                if (failure != null) error = failure
            }, enabled = !iconBusy) { Text(if (link == null) "Add service" else "Save changes") }
        },
        dismissButton = {
            // Three coral labels read as three equal choices. Destructive is red
            // and marked, Cancel is quiet, and only Save keeps the accent.
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    TextButton(
                        onClick = onDelete,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        GuestGlyphIcon(
                            glyph = GuestGlyph.trash,
                            tint = MaterialTheme.colorScheme.error,
                            size = 14.dp,
                        )
                        Spacer(Modifier.width(7.dp))
                        Text("Delete")
                    }
                    Spacer(Modifier.width(2.dp))
                }
                TextButton(
                    onClick = onDismiss,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) { Text("Cancel") }
            }
        },
    )
    if (browsingIcons) {
        ServiceIconBrowseDialog(
            iconLibrary = iconLibrary,
            initialQuery = iconQuery,
            onDismiss = { browsingIcons = false },
            onPick = { entry ->
                browsingIcons = false
                chooseIcon(entry, automatic = false)
            },
        )
    }
}

@Composable
private fun IconPickerRow(
    icon: ServiceIconEntry?,
    variant: ServiceIconVariant,
    label: String,
    library: ServiceIconLibraryState,
    busy: Boolean,
    note: String?,
    onBrowse: () -> Unit,
    onClear: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ServiceIconBadge(
                bytes = library.bytesFor(icon?.slug, variant),
                label = label,
                variant = variant,
                size = 48.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(icon?.title ?: "Icon", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (library.degraded) {
                        "Icons are unavailable here; tiles use the first letter."
                    } else if (icon == null) {
                        "Name the service and an icon is matched automatically."
                    } else if (busy) {
                        "Fetching ${icon.title}…"
                    } else {
                        "${icon.title} icon ready"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onBrowse, enabled = !library.degraded) {
                Text("Browse icons")
            }
            if (icon != null) {
                TextButton(onClick = onClear) { Text("No icon") }
            }
        }
        note?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A local name search over the bundled catalog; no query hits the network. */
@Composable
private fun ServiceIconBrowseDialog(
    iconLibrary: ServiceIconLibrary,
    initialQuery: String,
    onDismiss: () -> Unit,
    onPick: (ServiceIconEntry) -> Unit,
) {
    val state by iconLibrary.state.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf(initialQuery.take(60)) }
    val results = iconLibrary.search(query, limit = 40)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose an icon") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search icons") },
                    placeholder = { Text("Jellyfin, Plex, Home Assistant…") },
                    supportingText = {
                        Text("Icons from dashboardicons.com, searched on this device.")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                when {
                    state.catalog == null -> Text(
                        if (state.ready) {
                            "The icon catalog is unavailable in this build."
                        } else {
                            "Loading icons…"
                        },
                    )
                    results.isEmpty() -> Text("No match. Try the name the project uses.")
                    else -> LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(results, key = { it.slug }) { entry ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable { onPick(entry) }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ServiceIconBadge(
                                    bytes = state.bytesFor(entry.slug, entry.preferredVariant(false)),
                                    label = entry.title,
                                    size = 34.dp,
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(entry.title, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        entry.slug,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

private data class FormSeed(
    val name: String,
    val scheme: String,
    val location: String,
    val path: String,
    val port: String,
    val fallbackPort: String,
    val connectionPrefix: String?,
)
