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

@Serializable
data object Home
