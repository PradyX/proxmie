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

/** VMs & LXCs: the whole roster with search and filters. */
@Serializable
data object Guests

/** Every node the cluster reported. */
@Serializable
data object Nodes

/** One node's status detail, reached from the nodes list. */
@Serializable
data class NodeDetail(val node: String)

/** One node's bounded journal, reached from its status detail. */
@Serializable
data class NodeJournal(val node: String)

/** One guest, addressed by connection + kind + id. */
@Serializable
data class GuestDetail(val guestKey: String)

/** One guest's read-only task history. */
@Serializable
data class GuestActivity(val guestKey: String)

/** The console of one guest. Pushed from the detail screen, closed with back. */
@Serializable
data class Console(val guestKey: String)

/** The public Community Scripts catalog, offered by the rail. */
@Serializable
data object ScriptsCatalog

/** One Community Scripts entry, reached from a catalog card. */
@Serializable
data class ScriptDetail(val slug: String)

/** The interactive install page for one catalog entry. */
@Serializable
data class ScriptInstall(val slug: String)

/** Snapshots, backup, clone, provisioning and installers for one guest. */
@Serializable
data class Scripts(val guestKey: String)

/** Cluster-level provisioning, reachable without an existing guest. */
@Serializable
data object CreateGuest

/** The active server's submitted-operation journal. */
@Serializable
data object ClusterActivity

/** Cluster-level source picker feeding the guarded guest/template clone flow. */
@Serializable
data object ReuseTemplate

/** Storage mounts and their backup content. */
@Serializable
data object Storage

@Serializable
data class StorageDetail(val node: String, val storage: String)

@Serializable
data class StorageSmart(val node: String, val storage: String)

/** Server-owned backup schedules. */
@Serializable
data object Backups

@Serializable
data class BackupDetail(val id: String)

/** The receipt timeline: every guarded mutation this app submitted. */
@Serializable
data object Notifications

/** Per-connection alert categories, thresholds, quiet hours and retention. */
@Serializable
data object NotificationPreferences

/** Self-hosted observer configuration and its last status read. */
@Serializable
data object ObserverSetup

/** The application and package licence browser. */
@Serializable
data object Licences

/** The connection's saved service links and guest discovery. */
@Serializable
data object Services

/** Settings and appearance. */
@Serializable
data object Settings
