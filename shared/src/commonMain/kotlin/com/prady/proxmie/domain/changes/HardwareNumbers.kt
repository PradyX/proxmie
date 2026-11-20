package com.prady.proxmie.domain.changes

import com.prady.proxmie.domain.companion.GuestKind
import kotlin.math.roundToInt

/**
 * When a hardware write reaches the guest. Proxmox writes the configuration
 * either way; whether the guest uses the value immediately depends on the guest
 * running, its `hotplug` setting and, for a VM, the guest's own support.
 */
enum class HardwareEffect {
    /** The running guest takes it now. */
    live,

    /** Written now, used from the next start. */
    restart,

    /** Only offered while the guest is stopped. */
    stopped,
}

/**
 * One numeric hardware value Proxmox accepts on `PUT /config`: its bounds, the
 * permission it needs, which guest kinds accept it and when it applies.
 *
 * This is the single table the domain editor, the transport validator and the
 * screen read, so a bound or a permission is stated once instead of being
 * copied into three places that can drift apart.
 */
data class HardwareNumber(
    val key: String,
    val label: String,
    val permission: String,
    val audience: Set<GuestKind>,
    val min: Double,
    val max: Double,
    /** MiB, cores, units — shown after the field. */
    val unit: String? = null,
    /** Proxmox accepts a fraction for this value (a CPU limit of 0.5). */
    val integral: Boolean = true,
    /** A smaller minimum for an LXC, which has no BIOS to reserve memory for. */
    val containerMin: Double? = null,
    /** A running VM takes it when its `hotplug` lists this token. */
    val hotplugToken: String? = null,
    /** LXC applies these through cgroups, without a hotplug setting. */
    val liveOnContainer: Boolean = false,
)

object HardwareNumbers {
    private val both = setOf(GuestKind.vm, GuestKind.container)
    private val vmOnly = setOf(GuestKind.vm)
    private val lxcOnly = setOf(GuestKind.container)

    val cores = HardwareNumber(
        key = "cores",
        label = "Cores",
        permission = "VM.Config.CPU",
        audience = both,
        min = 1.0,
        max = 128.0,
        hotplugToken = "cpu",
        liveOnContainer = true,
    )

    val sockets = HardwareNumber(
        key = "sockets",
        label = "Sockets",
        permission = "VM.Config.CPU",
        audience = vmOnly,
        min = 1.0,
        max = 8.0,
    )

    val vcpus = HardwareNumber(
        key = "vcpus",
        label = "Hot-plugged vCPUs",
        permission = "VM.Config.CPU",
        audience = vmOnly,
        min = 1.0,
        max = 128.0,
    )

    val cpuunits = HardwareNumber(
        key = "cpuunits",
        label = "CPU units",
        permission = "VM.Config.CPU",
        audience = both,
        min = 8.0,
        max = 500_000.0,
    )

    val cpulimit = HardwareNumber(
        key = "cpulimit",
        label = "CPU limit",
        permission = "VM.Config.CPU",
        audience = both,
        min = 0.0,
        max = 128.0,
        unit = "cores",
        integral = false,
        liveOnContainer = true,
    )

    val memory = HardwareNumber(
        key = "memory",
        label = "Memory",
        permission = "VM.Config.Memory",
        audience = both,
        min = 128.0,
        max = 1_048_576.0,
        unit = "MiB",
        containerMin = 16.0,
        hotplugToken = "memory",
        liveOnContainer = true,
    )

    val balloon = HardwareNumber(
        key = "balloon",
        label = "Balloon minimum",
        permission = "VM.Config.Memory",
        audience = vmOnly,
        min = 0.0,
        max = 1_048_576.0,
        unit = "MiB",
        hotplugToken = "memory",
    )

    val shares = HardwareNumber(
        key = "shares",
        label = "Memory shares",
        permission = "VM.Config.Memory",
        audience = vmOnly,
        min = 0.0,
        max = 50_000.0,
    )

    val swap = HardwareNumber(
        key = "swap",
        label = "Swap",
        permission = "VM.Config.Memory",
        audience = lxcOnly,
        min = 0.0,
        max = 1_048_576.0,
        unit = "MiB",
        liveOnContainer = true,
    )

    val all: List<HardwareNumber> =
        listOf(cores, sockets, vcpus, cpuunits, cpulimit, memory, balloon, shares, swap)

    fun forKey(key: String): HardwareNumber? = all.firstOrNull { it.key == key }

    fun minimum(field: HardwareNumber, kind: GuestKind): Double =
        if (kind == GuestKind.container && field.containerMin != null) {
            field.containerMin
        } else {
            field.min
        }

    /**
     * The value Proxmox should store, or null when it is not a number this field
     * accepts. Whole numbers stay [Int]; a fractional CPU limit keeps two
     * decimals rather than a float's noise.
     */
    fun normalise(field: HardwareNumber, kind: GuestKind, value: Any?): Any? {
        val number = when (value) {
            is Number -> value.toDouble()
            is String -> value.trim().toDoubleOrNull()
            else -> null
        } ?: return null
        if (number.isNaN() || number.isInfinite()) return null
        if (number < minimum(field, kind) || number > field.max) return null
        if (field.integral) {
            if (number != number.toInt().toDouble()) return null
            return number.toInt()
        }
        return (number * 100).roundToInt() / 100.0
    }

    /** When a write to [field] reaches a guest in [kind]. */
    fun effect(
        field: HardwareNumber,
        kind: GuestKind,
        running: Boolean,
        hotplug: Set<String>,
    ): HardwareEffect = when {
        !running -> HardwareEffect.restart
        kind == GuestKind.container && field.liveOnContainer -> HardwareEffect.live
        field.hotplugToken != null && field.hotplugToken in hotplug -> HardwareEffect.live
        else -> HardwareEffect.restart
    }
}
