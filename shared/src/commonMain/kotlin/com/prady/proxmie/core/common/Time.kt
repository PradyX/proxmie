package com.prady.proxmie.core.common

import kotlin.time.Instant

expect fun currentTimeMillis(): Long

fun nowInstant(): Instant = Instant.fromEpochMilliseconds(currentTimeMillis())
