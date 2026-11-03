package com.prady.proxmie.presentation.navigation

import kotlinx.serialization.Serializable

/**
 * Type-safe routes — the KMP equivalent of the string `Routes` object.
 * The serialization plugin is already applied, so no extra setup needed.
 */
@Serializable
data object Splash

@Serializable
data object SignIn

/** Server setup: address, second route, credentials, verified connect. */
@Serializable
data object ServerSetup

/** The cluster rack: nodes holding their guests. */
@Serializable
data object Rack

/** Node, storage and guest readings with explicit freshness. */
@Serializable
data object Monitoring

/** One guest, addressed by connection + kind + id. */
@Serializable
data class GuestDetail(val guestKey: String)
