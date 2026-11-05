package com.prady.proxmie.core.common

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitMinute
import platform.Foundation.NSDate
import platform.posix.time
import kotlin.time.Instant

@OptIn(ExperimentalForeignApi::class)
actual fun currentTimeMillis(): Long = time(null) * 1000L

private const val ReferenceDateOffset = 978_307_200.0

@OptIn(ExperimentalForeignApi::class)
actual fun localMinuteOfDay(instant: Instant): Int {
    // Foundation's designated initializer counts from 2001-01-01 UTC.
    val date = NSDate(
        timeIntervalSinceReferenceDate = instant.toEpochMilliseconds() / 1000.0 - ReferenceDateOffset,
    )
    val components = NSCalendar.currentCalendar.components(
        NSCalendarUnitHour or NSCalendarUnitMinute,
        fromDate = date,
    )
    return components.hour.toInt() * 60 + components.minute.toInt()
}
