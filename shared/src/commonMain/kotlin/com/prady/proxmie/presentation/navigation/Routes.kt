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

/** The console of one guest. Pushed from the detail screen, closed with back. */
@Serializable
data class Console(val guestKey: String)

/** Snapshots, backup, clone, provisioning and installers for one guest. */
@Serializable
data class Scripts(val guestKey: String)

/** The receipt timeline: every guarded mutation this app submitted. */
@Serializable
data object History

/** Settings and appearance. */
@Serializable
data object Settings
