package com.prady.proxmie.presentation.navigation

/**
 * The single source of truth for the Proxmox graph the NavHost must carry:
 * connections → home → detail → console → scripts → history → settings.
 *
 * A destination whose screen is not ported yet carries no route name and stays
 * out of the rail, so the shell never offers a screen that does not exist. Its
 * [phase] says which roadmap phase brings it in; the graph stays complete in one
 * place while the port catches up.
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

    /** Nodes, storage and guests with explicit freshness. */
    Monitoring("monitoring", "Monitoring", RailGlyph.Activity, Level.Rail, 4, "Monitoring"),

    /** One guest, pushed from home or monitoring. */
    Detail("detail", "Guest", RailGlyph.Server, Level.Pushed, 4, "GuestDetail"),

    /** Internal LXC terminal / VM graphical console. */
    Console("console", "Console", RailGlyph.Terminal, Level.Pushed, 5, "Console"),

    /** Snapshots, backups, clone, provisioning and community installers. */
    Scripts("scripts", "Scripts", RailGlyph.Script, Level.Pushed, 6, "Scripts"),

    /** Notification history timeline. */
    History("history", "History", RailGlyph.History, Level.Rail, 7, "History"),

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
            val simple = routeName.substringAfterLast('.')
            return entries.firstOrNull { it.routeName == simple }
        }
    }
}
