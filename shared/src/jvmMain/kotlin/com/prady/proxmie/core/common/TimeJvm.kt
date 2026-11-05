package com.prady.proxmie.core.common

import java.util.Calendar
import kotlin.time.Instant

actual fun currentTimeMillis(): Long = System.currentTimeMillis()

actual fun localMinuteOfDay(instant: Instant): Int {
    val calendar = Calendar.getInstance()
    calendar.timeInMillis = instant.toEpochMilliseconds()
    return calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
}
