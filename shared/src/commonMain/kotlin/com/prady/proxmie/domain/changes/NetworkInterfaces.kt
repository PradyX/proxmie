package com.prady.proxmie.domain.changes

import com.prady.proxmie.domain.companion.GuestKind
import kotlin.math.roundToInt

/**
 * One guest NIC, read from the `netN` string Proxmox stores.
 *
 * The editor owns a small part of that string — bridge, VLAN tag, rate, the
 * firewall flag and the link state. Everything else (a VM's MAC address, an
 * LXC's `name`, `ip` and `gw`, the device type) is carried through untouched,
 * so a write never invents a new address or drops a static IP set in Proxmox.
 *
 * @param parts the original `key=value` components in their server order.
 */
data class NetworkInterface(
    val slot: String,
    val index: Int,
    val model: String,
    val bridge: String?,
    val mac: String?,
    val tag: Int?,
    val rate: Double?,
    val firewall: Boolean,
    val linkDown: Boolean,
    /** An LXC's interface name (`eth0`), null for a VM. */
    val name: String?,
    private val parts: List<Pair<String, String?>>,
) {
    /** "eth0 · vmbr0 · VLAN 20" — one line for the section list. */
    val summary: String
        get() = buildList {
            add(name ?: model)
            add(bridge ?: "no bridge")
            tag?.let { add("VLAN $it") }
            if (firewall) add("firewall")
            if (linkDown) add("link down")
        }.joinToString(" · ")

    /** The value Proxmox should store after this edit, unknown keys preserved. */
    fun with(
        bridge: String,
        tag: Int?,
        rate: Double?,
        firewall: Boolean,
        linkDown: Boolean,
    ): String {
        val out = parts.toMutableList()
        fun put(key: String, value: String?) {
            val at = out.indexOfFirst { it.first == key }
            when {
                value == null -> if (at >= 0) out.removeAt(at)
                at >= 0 -> out[at] = key to value
                else -> out += key to value
            }
        }
        put("bridge", bridge)
        put("tag", tag?.toString())
        put("rate", rate?.let(NetworkInterfaces::rateText))
        put("firewall", if (firewall) "1" else null)
        put("link_down", if (linkDown) "1" else null)
        return out.joinToString(",") { (key, value) -> if (value == null) key else "$key=$value" }
    }
}

/**
 * The NIC catalog: what a `netN` string may contain, how a new interface is
 * written, which slot a new one takes, and when a running guest picks it up.
 *
 * Proxmox stores a VM interface as `<model>=<mac>,bridge=…` and an LXC
 * interface as `name=eth0,bridge=…,hwaddr=…`, so the two kinds are parsed from
 * the same component list but validated against their own required pieces.
 */
object NetworkInterfaces {
    /** `net0` … `net9`; Proxmox is the authority on how many a guest may have. */
    val slotPattern = Regex("""^net\d{1,2}$""")

    /** The device models the add dialog offers. `virtio` is Proxmox's default. */
    val vmModels = listOf("virtio", "e1000", "rtl8139", "vmxnet3")

    /**
     * Every model Proxmox stores on a VM NIC. The dialog offers the common
     * ones, but an interface already carrying a legacy model stays editable
     * rather than failing closed on a card this build does not offer.
     */
    private val vmModelSet = vmModels + listOf(
        "e1000-82545em", "i82551", "i82557b", "i82559er", "ne2k_isa", "ne2k_pci", "pcnet",
    )

    const val containerModel = "veth"
    const val defaultModel = "virtio"

    private val MAX_SLOTS = 10
    private val SEGMENT = Regex("""^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$""")
    private val MAC = Regex("""^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$""")
    private val CONTROL = Regex("""[\x00-\x1f\x7f]""")

    /** Every interface the configuration holds, in slot order. */
    fun parse(config: Map<String, Any?>, kind: GuestKind): List<NetworkInterface> =
        config.entries.mapNotNull { (key, value) ->
            val raw = value as? String ?: return@mapNotNull null
            parse(key, raw, kind)
        }.sortedBy { it.index }

    fun parse(slot: String, raw: String, kind: GuestKind): NetworkInterface? {
        if (!slotPattern.matches(slot)) return null
        val parts = split(raw)
        if (parts.isEmpty()) return null

        fun value(key: String): String? = parts.firstOrNull { it.first == key }?.second

        val model = when (kind) {
            GuestKind.vm -> parts.firstOrNull { it.second == null && it.first in vmModelSet }?.first
                ?: parts.firstOrNull { it.first in vmModelSet }?.first
                ?: value("model")
                ?: defaultModel
            GuestKind.container -> value("type") ?: containerModel
        }
        return NetworkInterface(
            slot = slot,
            index = slot.removePrefix("net").toIntOrNull() ?: return null,
            model = model,
            bridge = value("bridge"),
            mac = parts.firstOrNull { it.first in vmModelSet }?.second ?: value("hwaddr"),
            tag = value("tag")?.toIntOrNull(),
            rate = value("rate")?.toDoubleOrNull(),
            firewall = value("firewall") == "1",
            linkDown = value("link_down") == "1",
            name = value("name"),
            parts = parts,
        )
    }

    /** The lowest free slot, or null when every slot this build writes is taken. */
    fun lowestFreeSlot(config: Map<String, Any?>): String? =
        (0 until MAX_SLOTS).map { "net$it" }.firstOrNull { config[it] == null }

    /** A new interface: the model the dialog picked, its bridge and optional tag. */
    fun create(kind: GuestKind, model: String, bridge: String, tag: Int?, name: String): String =
        when (kind) {
            GuestKind.vm -> listOfNotNull(
                model,
                "bridge=$bridge",
                tag?.let { "tag=$it" },
            ).joinToString(",")
            GuestKind.container -> listOfNotNull(
                "name=$name",
                "bridge=$bridge",
                tag?.let { "tag=$it" },
            ).joinToString(",")
        }

    /** The interface name an LXC's next NIC should use: eth0, eth1, … */
    fun containerName(taken: Int): String = "eth$taken"

    /**
     * True when [raw] is a `netN` value this port is willing to send: a valid
     * bridge, in-range tag, rate and MTU, known flags, and a model for a VM.
     */
    fun valid(raw: String, kind: GuestKind): Boolean {
        if (raw.isEmpty() || raw.length > 512 || CONTROL.containsMatchIn(raw)) return false
        val parts = split(raw)
        if (parts.isEmpty()) return false
        val keys = parts.map { it.first }
        if (keys.any { it.isEmpty() }) return false
        if (keys.size != keys.distinct().size) return false
        if (parts.any { (_, value) -> value != null && value.isEmpty() }) return false

        val map = parts.filter { it.second != null }.associate { it.first to it.second!! }
        val bridge = map["bridge"] ?: return false
        if (!SEGMENT.matches(bridge)) return false
        map["tag"]?.let {
            val tag = it.toIntOrNull() ?: return false
            if (tag !in 1..4094) return false
        }
        map["rate"]?.let {
            val rate = it.toDoubleOrNull() ?: return false
            if (rate <= 0.0 || rate > 100_000.0) return false
        }
        map["mtu"]?.let {
            val mtu = it.toIntOrNull() ?: return false
            if (mtu !in 576..65_535) return false
        }
        listOf("firewall", "link_down").forEach { key ->
            map[key]?.let { if (it != "0" && it != "1") return false }
        }
        map["hwaddr"]?.let { if (!MAC.matches(it)) return false }

        when (kind) {
            GuestKind.vm -> {
                val mac = parts.firstOrNull { it.first in vmModelSet }?.second
                if (mac != null && !MAC.matches(mac)) return false
                val bare = parts.firstOrNull { it.second == null }?.first
                if (bare != null && bare !in vmModelSet) return false
                val model = bare
                    ?: parts.firstOrNull { it.first in vmModelSet }?.first
                    ?: map["model"]
                if (model == null || model !in vmModelSet) return false
            }
            GuestKind.container -> {
                if (map["type"] != null && map["type"] != containerModel) return false
                map["name"]?.let { if (!SEGMENT.matches(it)) return false }
            }
        }
        return true
    }

    /** When a NIC write reaches the guest. An LXC re-creates its veth on start. */
    fun effect(kind: GuestKind, running: Boolean, hotplug: Set<String>): HardwareEffect = when {
        !running -> HardwareEffect.restart
        kind == GuestKind.container -> HardwareEffect.restart
        "network" in hotplug -> HardwareEffect.live
        else -> HardwareEffect.restart
    }

    /** A rate keeps at most two decimals, so 10.0 is written as 10. */
    internal fun rateText(value: Double): String {
        val rounded = (value * 100).roundToInt() / 100.0
        return if (rounded % 1.0 == 0.0) rounded.toInt().toString() else rounded.toString()
    }

    /** `virtio=AA:BB…` or a bare `virtio` token, split into key/value components. */
    private fun split(raw: String): List<Pair<String, String?>> =
        raw.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { component ->
                val at = component.indexOf('=')
                if (at < 0) component to null else component.take(at) to component.substring(at + 1)
            }
}
