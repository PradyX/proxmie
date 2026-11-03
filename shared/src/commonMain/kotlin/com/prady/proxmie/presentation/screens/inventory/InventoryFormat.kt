package com.prady.proxmie.presentation.screens.inventory

import com.prady.proxmie.domain.inventory.ResourceMetrics
import kotlin.math.roundToLong

/**
 * Shared, unit-aware formatting for inventory values, 1:1 with Flutter's
 * `inventory_format.dart`: missing data is called unavailable, never zero.
 */
const val UNAVAILABLE = "Unavailable"

fun percent(value: Double?): String =
    value?.let { "${(it * 100).rounded(1)}%" } ?: UNAVAILABLE

fun bytes(value: Long?): String {
    if (value == null) return UNAVAILABLE
    if (value < 1024) return "$value B"
    val units = listOf("KiB", "MiB", "GiB", "TiB", "PiB")
    var amount = value.toDouble() / 1024
    var unit = 0
    while (amount >= 1024 && unit < units.lastIndex) {
        amount /= 1024
        unit++
    }
    return "${amount.rounded(1)} ${units[unit]}"
}

fun uptime(seconds: Long?): String {
    if (seconds == null) return UNAVAILABLE
    val days = seconds / 86400
    val hours = seconds % 86400 / 3600
    val minutes = seconds % 3600 / 60
    return buildString {
        if (days > 0) append("${days}d ")
        append("${hours}h ${minutes}m")
    }
}

fun memory(metrics: ResourceMetrics): String =
    if (metrics.memory == null || metrics.maxMemory == null) {
        UNAVAILABLE
    } else {
        "${bytes(metrics.memory)} / ${bytes(metrics.maxMemory)}"
    }

/** Fixed-decimal formatting without a platform number formatter. */
private fun Double.rounded(digits: Int): String {
    var factor = 1.0
    repeat(digits) { factor *= 10 }
    val scaled = (this * factor).roundToLong()
    val whole = scaled / factor.toLong()
    val fraction = (scaled % factor.toLong()).let { if (it < 0) -it else it }
    if (digits == 0) return whole.toString()
    return "$whole.${fraction.toString().padStart(digits, '0')}"
}