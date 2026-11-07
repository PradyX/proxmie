package com.prady.proxmie.presentation.screens.services

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.services.ServiceIconLibrary
import com.prady.proxmie.data.services.ServiceLinkStore
import com.prady.proxmie.data.services.ServiceProbe
import com.prady.proxmie.domain.connections.CertificateDetails
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import com.prady.proxmie.domain.connections.RequestAuthentication
import com.prady.proxmie.domain.connections.SavedConnection
import com.prady.proxmie.domain.inventory.GuestStatus
import com.prady.proxmie.domain.inventory.LiveGuest
import com.prady.proxmie.domain.operations.GuestTarget
import com.prady.proxmie.domain.services.DiscoveredService
import com.prady.proxmie.domain.services.GuestAddressParser
import com.prady.proxmie.domain.services.ServiceEndpoint
import com.prady.proxmie.domain.services.ServiceIconVariant
import com.prady.proxmie.domain.services.ServiceLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

data class ServiceDiscoveryUiState(
    val busy: Boolean = false,
    val checked: Int = 0,
    val total: Int = 0,
    val results: List<DiscoveredService> = emptyList(),
    val notes: List<String> = emptyList(),
    val message: String? = null,
)

data class ServicesUiState(
    val connectionId: String? = null,
    val serverName: String = "",
    val connectionUrl: String? = null,
    val links: List<ServiceLink> = emptyList(),
    val loadingLinks: Boolean = false,
    val error: String? = null,
    val discovery: ServiceDiscoveryUiState = ServiceDiscoveryUiState(),
)

/**
 * The saved-link surface and the user-started discovery read for one
 * connection. Link CRUD is local only, exactly like Flutter: a corrupt or
 * unreadable preference document starts empty and is not overwritten until the
 * user changes a link. Discovery is the network half: guest addresses come
 * through the authenticated, pinned Proxmox transport, while port probes use a
 * separate credential-free client.
 */
class ServiceLinksViewModel(
    private val live: LiveConnectionController,
    private val store: ServiceLinkStore,
    private val transport: ProxmoxTransport,
    private val probe: ServiceProbe,
    private val icons: ServiceIconLibrary? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(ServicesUiState())
    val state: StateFlow<ServicesUiState> = _state.asStateFlow()

    private var discoveryJob: Job? = null
    private var discoveryGeneration = 0
    private var watchJob: Job? = null

    private data class Context(
        val saved: SavedConnection,
        val token: RequestAuthentication,
        val certificate: CertificateDetails,
    )

    private fun context(): Context? {
        val saved = live.state.value.saved ?: return null
        val token = live.activeSession ?: return null
        val certificate = live.activeCertificate ?: return null
        return Context(saved, token, certificate)
    }

    /**
     * Binds the view to the active connection. A real change reloads that
     * connection's stored links and discards any discovery for the old server.
     */
    fun attach(connectionId: String?, serverName: String, connectionUrl: String?) {
        if (connectionId == _state.value.connectionId && connectionId != null) {
            _state.update { it.copy(serverName = serverName, connectionUrl = connectionUrl) }
            return
        }
        cancelDiscovery()
        _state.value = ServicesUiState(
            connectionId = connectionId,
            serverName = serverName,
            connectionUrl = connectionUrl,
            loadingLinks = connectionId != null,
        )
        if (connectionId == null) return
        viewModelScope.launch {
            val links = try {
                store.load(connectionId)
            } catch (_: Exception) {
                emptyList()
            }
            if (_state.value.connectionId == connectionId) {
                _state.update { it.copy(links = links, loadingLinks = false) }
            }
        }
    }

    /**
     * Reloads this view's links after another screen saves. Home keeps its own
     * view model beneath the services route, so without this a link added
     * there would only appear after a relaunch.
     */
    fun watchStoredLinks() {
        if (watchJob != null) return
        watchJob = viewModelScope.launch {
            store.revision.drop(1).collect {
                val connectionId = _state.value.connectionId ?: return@collect
                val links = try {
                    store.load(connectionId)
                } catch (_: Exception) {
                    return@collect
                }
                if (_state.value.connectionId == connectionId) {
                    _state.update { it.copy(links = links, loadingLinks = false) }
                }
            }
        }
    }

    /** Adds a link and returns the validation message, or null when accepted. */
    fun add(
        label: String,
        url: String,
        icon: String? = null,
        iconVariant: ServiceIconVariant = ServiceIconVariant.base,
    ): String? {
        val connectionId = _state.value.connectionId
            ?: return "Connect a server to manage its services."
        val link = ServiceLink.parse(label, url, icon, iconVariant)
            ?: return "That address cannot be opened. Use an http:// or https:// hostname or IP address."
        val links = _state.value.links + withStoredIcon(link)
        _state.update { it.copy(links = links, error = null) }
        persist(connectionId, links)
        return null
    }

    /** Changes a link in place, keeping its id and position. */
    fun update(
        id: String,
        label: String,
        url: String,
        icon: String? = null,
        iconVariant: ServiceIconVariant = ServiceIconVariant.base,
    ): String? {
        val connectionId = _state.value.connectionId ?: return null
        val index = _state.value.links.indexOfFirst { it.id == id }
        if (index < 0) return null
        val parsed = ServiceLink.parse(label, url, icon, iconVariant)
            ?: return "That address cannot be opened. Use an http:// or https:// hostname or IP address."
        val links = _state.value.links.toMutableList()
        links[index] = withStoredIcon(
            ServiceLink(
                id = id,
                label = parsed.label,
                url = parsed.url,
                icon = parsed.icon,
                iconVariant = parsed.iconVariant,
            ),
        )
        _state.update { it.copy(links = links, error = null) }
        persist(connectionId, links)
        return null
    }

    /** A link never claims artwork this device cannot draw. */
    private fun withStoredIcon(link: ServiceLink): ServiceLink {
        val slug = link.icon ?: return link
        if (icons?.state?.value?.isStored(slug, link.iconVariant) == true) return link
        return link.copy(icon = null, iconVariant = ServiceIconVariant.base)
    }

    /** Moves one link to [index], clamped to the list like Flutter does. */
    fun move(id: String, index: Int) {
        val connectionId = _state.value.connectionId ?: return
        val current = _state.value.links
        val from = current.indexOfFirst { it.id == id }
        if (from < 0) return
        val target = index.coerceIn(0, current.lastIndex)
        if (target == from) return
        val links = current.toMutableList()
        links.add(target, links.removeAt(from))
        _state.update { it.copy(links = links) }
        persist(connectionId, links)
    }

    fun remove(id: String) {
        val connectionId = _state.value.connectionId ?: return
        val links = _state.value.links.filterNot { it.id == id }
        _state.update { it.copy(links = links) }
        persist(connectionId, links)
    }

    private fun persist(connectionId: String, links: List<ServiceLink>) {
        viewModelScope.launch {
            try {
                store.save(connectionId, links)
            } catch (_: Exception) {
                // The in-memory list stays; the next change retries persistence.
            }
        }
    }

    /**
     * Starts one bounded, read-only discovery run over the visible inventory.
     * Nothing is polled and no mutation is sent. Stopping keeps partial results
     * and says they are partial.
     */
    fun startDiscovery(guests: List<LiveGuest>) {
        if (_state.value.discovery.busy) return
        val found = context()
        if (found == null) {
            _state.update {
                it.copy(
                    discovery = ServiceDiscoveryUiState(
                        message = "Reconnect and refresh before discovering guest services.",
                    ),
                )
            }
            return
        }
        val running = guests.filter {
            it.connectionId == found.saved.id &&
                it.status == GuestStatus.running &&
                !it.template
        }
        discoveryJob?.cancel()
        val generation = ++discoveryGeneration
        var timedOut = false
        _state.update {
            it.copy(
                error = null,
                discovery = ServiceDiscoveryUiState(
                    busy = true,
                    total = running.size,
                    message = "Reading guest IP addresses…",
                ),
            )
        }
        discoveryJob = viewModelScope.launch {
            try {
                val completed = withTimeoutOrNull(DISCOVERY_TIMEOUT) {
                    discover(found, running, generation)
                    true
                }
                timedOut = completed == null
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: ConnectionFailure) {
                publish(
                    generation,
                    busy = false,
                    message = failure.message,
                )
            } catch (_: Exception) {
                publish(
                    generation,
                    busy = false,
                    message = "Discovery could not finish. Check the connection and try again.",
                )
            } finally {
                if (generation == discoveryGeneration && timedOut) {
                    publish(
                        generation,
                        busy = false,
                        message = "Discovery stopped. Results are partial.",
                    )
                }
            }
        }
    }

    private suspend fun discover(
        found: Context,
        guests: List<LiveGuest>,
        generation: Int,
    ) {
        val notes = mutableListOf<String>()
        val foundServices = linkedMapOf<ServiceKey, DiscoveredService>()
        val jobs = mutableListOf<ProbeJob>()
        val targets = mutableSetOf<String>()
        var guestsRead = 0
        var endpointsFound = 0
        publish(
            generation,
            busy = true,
            total = guests.size,
            message = "Reading guest IP addresses…",
        )
        pool(guests.size, GUEST_CONCURRENCY) { index ->
            if (generation != discoveryGeneration) return@pool
            val guest = guests[index]
            try {
                val raw = transport.guestInterfaces(
                    found.saved.primary,
                    found.token,
                    found.certificate,
                    GuestTarget.fromGuest(guest),
                )
                val addresses = GuestAddressParser.addresses(raw)
                if (addresses.isEmpty()) {
                    notes += "${guest.kind.shortLabel} ${guest.id} · ${guest.name}: " +
                        "no usable IP reported. VMs need a running guest agent."
                }
                for (address in addresses) {
                    for (port in COMMON_PORTS) {
                        if (jobs.size < MAX_JOBS && targets.add("$address:$port")) {
                            jobs += ProbeJob(guest, address, port)
                        }
                    }
                }
            } catch (failure: ConnectionFailure) {
                if (failure.problem in setOf(
                        ConnectionProblem.authentication,
                        ConnectionProblem.certificate,
                        ConnectionProblem.certificateChanged,
                    )
                ) {
                    throw failure
                }
                notes += "${guest.kind.shortLabel} ${guest.id} · ${guest.name}: ${failure.message}"
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                notes += "${guest.kind.shortLabel} ${guest.id} · ${guest.name}: " +
                    "addresses unavailable; check audit permission and guest-agent availability."
            }
            guestsRead++
            publish(
                generation,
                busy = true,
                checked = guestsRead,
                total = guests.size,
                notes = notes,
                message = "Reading guest IP addresses…",
            )
        }
        if (generation != discoveryGeneration) return
        if (jobs.size == MAX_JOBS) {
            notes += "The 4,096 endpoint limit was reached; this scan covers only part of the inventory."
        }
        var checked = 0
        publish(
            generation,
            busy = true,
            total = jobs.size,
            notes = notes,
            message = "Checking common web ports…",
        )
        pool(jobs.size, PROBE_CONCURRENCY) { index ->
            if (generation != discoveryGeneration) return@pool
            val job = jobs[index]
            val endpoint: ServiceEndpoint? = try {
                probe.probe(job.host, job.port)
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                null
            }
            if (endpoint != null && endpointsFound < MAX_ENDPOINTS) {
                endpointsFound++
                val key = ServiceKey(job.guest.key, endpoint.port, endpoint.scheme)
                val endpoints = (foundServices[key]?.endpoints.orEmpty() + endpoint)
                    .distinctBy { it.host }
                    .sortedWith(
                        compareBy<ServiceEndpoint> { !it.verified }
                            .thenBy { ':' in it.host }
                            .thenBy { it.host },
                    )
                foundServices[key] = DiscoveredService(
                    guest = job.guest,
                    endpoints = endpoints,
                    label = job.guest.name,
                )
            }
            checked++
            publish(
                generation,
                busy = true,
                checked = checked,
                total = jobs.size,
                results = foundServices.values.toList(),
                notes = notes,
                message = "Checking common web ports…",
            )
        }
        publish(
            generation,
            busy = false,
            checked = checked,
            total = jobs.size,
            results = foundServices.values.toList(),
            notes = notes,
            message = if (foundServices.isEmpty()) {
                "No web endpoints found on the checked ports. Guest networks must be reachable " +
                    "from this device; custom ports can still be added manually."
            } else {
                "Choose a result to review its name and address before adding it."
            },
        )
    }

    fun cancelDiscovery() {
        discoveryGeneration++
        discoveryJob?.cancel()
        discoveryJob = null
        val discovery = _state.value.discovery
        if (!discovery.busy && discovery.message == null) return
        _state.update {
            it.copy(
                discovery = discovery.copy(
                    busy = false,
                    message = if (discovery.busy) {
                        "Discovery stopped. Results are partial."
                    } else {
                        discovery.message
                    },
                ),
            )
        }
    }

    private fun publish(
        generation: Int,
        busy: Boolean,
        checked: Int = _state.value.discovery.checked,
        total: Int = _state.value.discovery.total,
        results: List<DiscoveredService> = _state.value.discovery.results,
        notes: List<String> = _state.value.discovery.notes,
        message: String? = _state.value.discovery.message,
    ) {
        if (generation != discoveryGeneration) return
        _state.update {
            it.copy(
                discovery = ServiceDiscoveryUiState(
                    busy = busy,
                    checked = checked,
                    total = total,
                    results = results,
                    notes = notes.toList(),
                    message = message,
                ),
            )
        }
    }

    private data class ServiceKey(val guestKey: String, val port: Int, val scheme: String)
    private data class ProbeJob(val guest: LiveGuest, val host: String, val port: Int)

    private val com.prady.proxmie.domain.companion.GuestKind.shortLabel: String
        get() = if (this == com.prady.proxmie.domain.companion.GuestKind.vm) "VM" else "LXC"

    private suspend fun pool(count: Int, workers: Int, work: suspend (Int) -> Unit) {
        if (count == 0) return
        var next = 0
        coroutineScope {
            repeat(workers.coerceAtMost(count)) {
                launch {
                    while (true) {
                        val index = next
                        if (index >= count) return@launch
                        next++
                        work(index)
                    }
                }
            }
        }
    }

    companion object {
        val COMMON_PORTS = listOf(
            80, 443, 81, 3000, 3001, 5000, 8000, 8080, 8081, 8088, 8096, 8123,
            8181, 8443, 8920, 9000, 9090, 9091, 9443, 19999, 32400, 2283, 2342,
            1337, 8384, 8787,
        )
        const val GUEST_CONCURRENCY = 4
        const val PROBE_CONCURRENCY = 8
        const val MAX_JOBS = 4096
        const val MAX_ENDPOINTS = 512
        val DISCOVERY_TIMEOUT = 3.minutes
    }
}
