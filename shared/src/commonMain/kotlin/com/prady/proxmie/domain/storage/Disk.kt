package com.prady.proxmie.domain.storage

import kotlin.time.Instant

/** One node whose physical disks are read. A disk belongs to a host, not a mount. */
data class DiskTarget(
    val connectionId: String,
    val node: String,
) {
    val valid: Boolean get() = StorageTarget.validSegment(node)
}

/** One physical disk exactly as the node reports it. Missing fields stay null. */
data class NodeDisk(
    val device: String,
    val vendor: String? = null,
    val model: String? = null,
    val serial: String? = null,
    val size: Long? = null,
    val type: String? = null,
    val used: String? = null,
    val health: String? = null,
) {
    /** A short picker line: device, then what the server said it is. */
    val label: String
        get() = buildList {
            add(device)
            model?.takeIf { it.isNotEmpty() }?.let(::add)
            used?.takeIf { it.isNotEmpty() }?.let { add("used by $it") }
        }.joinToString(" · ")
}

/** One SMART row. Values are the drive's own numbers, kept as reported. */
data class SmartAttribute(
    val id: Int,
    val name: String,
    val value: Int? = null,
    val worst: Int? = null,
    val threshold: Int? = null,
    val raw: String? = null,
    val flags: String? = null,
)

enum class SmartHealth {
    passed,
    failing,
    unknown,
}

/** One disk's SMART report, read on demand for one device at a time. */
data class SmartReport(
    val device: String,
    val checkedAt: Instant,
    val health: SmartHealth,
    val type: String? = null,
    val attributes: List<SmartAttribute> = emptyList(),
) {
    val healthText: String?
        get() = when (health) {
            SmartHealth.passed -> "PASSED"
            SmartHealth.failing -> "FAILED"
            SmartHealth.unknown -> null
        }
}
