package com.prady.proxmie.presentation.navigation

/**
 * The single source of truth for the Proxmox graph the NavHost must carry.
 *
 * The rail matches Flutter's five sections — Home, VMs & LXCs, Nodes, Scripts
 * and Settings. Notifications and node detail are pushed screens, so they are
 * reachable without taking a section away from the rail.
 */
enum class ProxmoxDestination(
    val id: String,
    val label: String,
    val glyph: RailGlyph,
    val level: Level,
    val phase: Int,
    /** Serial name of the `@Serializable` route, once the screen exists. */
    val routeName: String?,
) {
    /** First run: no session yet. Reached by splash, not by the rail. */
    Connections("connections", "Connect", RailGlyph.Server, Level.Root, 4, "ServerSetup"),

    /** The cluster rack: nodes holding their guests. */
    Home("home", "Home", RailGlyph.Home, Level.Rail, 4, "Rack"),

    /** The full VM and LXC roster. */
    Guests("guests", "VMs & LXCs", RailGlyph.Guests, Level.Rail, 4, "Guests"),

    /** Every node, with its own readings. */
    Nodes("nodes", "Nodes", RailGlyph.Server, Level.Rail, 4, "Nodes"),

    /** One guest, pushed from home, the roster or nodes. */
    Detail("detail", "Guest", RailGlyph.Server, Level.Pushed, 4, "GuestDetail"),

    /** Internal LXC terminal / VM graphical console. */
    Console("console", "Console", RailGlyph.Terminal, Level.Pushed, 5, "Console"),

    /** One guest's editable configuration and disk growth. */
    GuestConfig("guest-config", "Configuration", RailGlyph.Settings, Level.Pushed, 5, "GuestConfiguration"),

    /** The public Community Scripts catalog. */
    ScriptsCatalog("scripts", "Scripts", RailGlyph.SquareTerminal, Level.Rail, 6, "ScriptsCatalog"),

    /** Snapshots, backups, clone, provisioning and installers for one guest. */
    GuestScripts("guest-scripts", "Guest scripts", RailGlyph.Script, Level.Pushed, 6, "Scripts"),

    /** Cluster-level provisioning, reachable without an existing guest. */
    CreateGuest("create-guest", "New guest", RailGlyph.Script, Level.Pushed, 6, "CreateGuest"),

    /** Cluster-level template reuse: pick a source, then open its guarded clone form. */
    ReuseTemplate("reuse-template", "Reuse template", RailGlyph.Script, Level.Pushed, 6, "ReuseTemplate"),

    /** One guest's bounded, read-only server task history. */
    GuestActivity("guest-activity", "Activity", RailGlyph.History, Level.Pushed, 7, "GuestActivity"),

    /** The active server's submitted-operation journal, entered from the roster. */
    ClusterActivity("cluster-activity", "Activity", RailGlyph.History, Level.Pushed, 7, "ClusterActivity"),

    /** The receipt and alert timeline. */
    Notifications("notifications", "Notifications", RailGlyph.History, Level.Pushed, 7, "Notifications"),

    /** Per-connection alert categories, thresholds, breaks and retention. */
    NotificationPreferences("notification-preferences", "Alert preferences", RailGlyph.History, Level.Pushed, 8, "NotificationPreferences"),

    /** Self-hosted observer setup and its status. */
    ObserverSetup("observer-setup", "Observer setup", RailGlyph.Activity, Level.Pushed, 9, "ObserverSetup"),

    /** The application and package licence browser. */
    Licences("licences", "Licences", RailGlyph.Script, Level.Pushed, 9, "Licences"),

    /** One package's full licence text. */
    LicenceDetail("licence-detail", "Licence", RailGlyph.Script, Level.Pushed, 9, "LicenceDetail"),

    /** One node's live status detail. */
    NodeDetail("node-detail", "Node", RailGlyph.Activity, Level.Pushed, 7, "NodeDetail"),

    /** One node's bounded journal, pushed from its status detail. */
    NodeJournal("node-journal", "Journal", RailGlyph.Script, Level.Pushed, 7, "NodeJournal"),

    /** Storage mounts and their backup content. */
    Storage("storage", "Storage", RailGlyph.Server, Level.Pushed, 9, "Storage"),
    StorageDetail("storage-detail", "Storage", RailGlyph.Server, Level.Pushed, 9, "StorageDetail"),
    StorageSmart("storage-smart", "SMART", RailGlyph.Activity, Level.Pushed, 9, "StorageSmart"),

    /** Server-owned backup schedules. */
    Backups("backups", "Backups", RailGlyph.History, Level.Pushed, 9, "Backups"),
    BackupDetail("backup-detail", "Backup", RailGlyph.History, Level.Pushed, 9, "BackupDetail"),
    BackupCreate("backup-create", "New backup", RailGlyph.History, Level.Pushed, 9, "BackupCreate"),

    /** Saved service links and guest discovery. */
    Services("services", "Services", RailGlyph.Server, Level.Pushed, 9, "Services"),

    /** Settings and appearance. */
    Settings("settings", "Settings", RailGlyph.Settings, Level.Rail, 8, "Settings"),
    ;

    enum class Level {
        /** Pre-session flow: no rail, no bottom bar. */
        Root,

        /** A section of the rail. */
        Rail,

        /** Reached from another screen and closed with back. */
        Pushed,
    }

    /** True once the destination's screen is on the graph. */
    val implemented: Boolean get() = routeName != null

    /** Entries the rail and bottom bar may offer: sections whose screen exists. */
    val offeredInRail: Boolean get() = level == Level.Rail && implemented

    companion object {
        val railDestinations: List<ProxmoxDestination> = entries.filter { it.offeredInRail }

        /**
         * Maps a navigation back-stack route to its destination. Type-safe routes
         * arrive fully qualified (`com.prady.proxmie.presentation.navigation.Rack`),
         * so match on the trailing segment.
         */
        fun forRouteName(routeName: String?): ProxmoxDestination? {
            if (routeName == null) return null
            val simple = routeName
                .substringAfterLast('.')
                .substringBefore('?')
                .substringBefore('/')
            return entries.firstOrNull { it.routeName == simple }
        }
    }
}
