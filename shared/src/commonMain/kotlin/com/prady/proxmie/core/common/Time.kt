package com.prady.proxmie.core.common

import kotlin.time.Instant

expect fun currentTimeMillis(): Long

/**
 * Minute of the day in the device's current timezone. Quiet hours are a local
 * wall-clock choice, so the evaluator receives this value rather than guessing
 * from a UTC instant.
 */
expect fun localMinuteOfDay(instant: Instant): Int

fun nowInstant(): Instant = Instant.fromEpochMilliseconds(currentTimeMillis())
