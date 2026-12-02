package com.prady.proxmie.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.data.inventory.ResourceRefreshController
import com.prady.proxmie.data.notifications.AlertStream
import com.prady.proxmie.presentation.adaptive.ProxmieScaffold
import com.prady.proxmie.presentation.screens.about.LicenceScreen
import com.prady.proxmie.presentation.screens.connections.ServerSetupScreen
import com.prady.proxmie.presentation.screens.console.ConsoleScreen
import com.prady.proxmie.presentation.screens.guests.GuestsScreen
import com.prady.proxmie.presentation.screens.history.NotificationsScreen
import com.prady.proxmie.presentation.screens.monitoring.ObserverSetupScreen
import com.prady.proxmie.presentation.screens.notifications.NotificationPreferencesScreen
import com.prady.proxmie.presentation.screens.inventory.RackScreen
import com.prady.proxmie.presentation.screens.journal.NodeJournalScreen
import com.prady.proxmie.presentation.screens.nodes.NodeDetailScreen
import com.prady.proxmie.presentation.screens.nodes.NodesScreen
import com.prady.proxmie.presentation.screens.activity.GuestActivityScreen
import com.prady.proxmie.presentation.screens.activity.ClusterActivityScreen
import com.prady.proxmie.presentation.screens.operations.GuestDetailScreen
import com.prady.proxmie.presentation.screens.scripts.CreateGuestScreen
import com.prady.proxmie.presentation.screens.scripts.ReuseTemplateScreen
import com.prady.proxmie.presentation.screens.scripts.ScriptsCatalogScreen
import com.prady.proxmie.presentation.screens.scripts.ScriptDetailScreen
import com.prady.proxmie.presentation.screens.scripts.ScriptInstallScreen
import com.prady.proxmie.presentation.screens.scripts.ScriptsScreen
import com.prady.proxmie.presentation.screens.services.ServiceLinksScreen
import com.prady.proxmie.presentation.screens.settings.SettingsScreen
import com.prady.proxmie.presentation.screens.splash.SplashScreen
import com.prady.proxmie.presentation.screens.storage.BackupDetailScreen
import com.prady.proxmie.presentation.screens.storage.BackupsScreen
import com.prady.proxmie.presentation.screens.storage.DiskSmartScreen
import com.prady.proxmie.presentation.screens.storage.StorageDetailScreen
import com.prady.proxmie.presentation.screens.storage.StorageScreen
import org.koin.compose.koinInject

/**
 * Single NavHost for the shared Compose graph, wrapped in the adaptive shell.
 *
 * Screens never touch the controller: they report an intent to [NavigationEvents]
 * and the collector below performs the one navigation it implies. Splash decides
 * the entry point the same way, so the graph has exactly one owner.
 */
@Composable
fun AppNavHost(modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    val live = koinInject<LiveConnectionController>()
    val connection by live.state.collectAsStateWithLifecycle()
    val resourceRefresh = koinInject<ResourceRefreshController>()
    val resourceRefreshState by resourceRefresh.state.collectAsStateWithLifecycle()
    val alertStream = koinInject<AlertStream>()
    val alerts by alertStream.state.collectAsStateWithLifecycle()
    val notificationLaunch = koinInject<NotificationLaunch>()
    val pendingNotification by notificationLaunch.pending.collectAsStateWithLifecycle()
    val widgetLaunch = koinInject<WidgetLaunch>()
    val pendingWidget by widgetLaunch.pending.collectAsStateWithLifecycle()
    val navigation = remember { NavigationEvents() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val current = ProxmoxDestination.forRouteName(backStackEntry?.destination?.route)
    var entryResolved by remember { mutableStateOf(false) }

    // A process death can restore the task directly on a pushed screen, skipping
    // Splash and its connection restore. Complete startup here in that case, but
    // never restore again for a configuration change that kept the live session.
    val startupAction = startupEntryAction(
        current = current,
        entryResolved = entryResolved,
        hasSavedSession = connection.saved != null,
    )
    LaunchedEffect(current != null) {
        when (startupAction) {
            StartupEntryAction.None -> Unit
            StartupEntryAction.MarkResolved -> entryResolved = true
            StartupEntryAction.RestoreSession -> {
                live.restore()
                entryResolved = true
            }
        }
    }

    LaunchedEffect(navController, navigation) {
        navigation.events.collect { event ->
            when (event) {
                is NavigationEvent.Session -> {
                    entryResolved = true
                    if (event.hasSession) {
                        navController.enterSession()
                    } else {
                        navController.navigate(ServerSetup) {
                            popUpTo<Splash> { inclusive = true }
                        }
                    }
                }

                NavigationEvent.OpenConnections -> navController.navigate(ServerSetup) {
                    launchSingleTop = true
                }

                NavigationEvent.ResetToConnections -> {
                    if (live.state.value.saved == null || live.disconnect()) {
                        navController.navigate(ServerSetup) {
                            popUpTo<Rack> { inclusive = true }
                        }
                    }
                }

                NavigationEvent.EnterSession -> navController.enterSession()

                NavigationEvent.OpenHome -> navController.switchSection(Rack)
                NavigationEvent.OpenNotifications -> navController.navigate(Notifications) {
                    launchSingleTop = true
                }
                NavigationEvent.OpenNotificationPreferences ->
                    navController.navigate(NotificationPreferences) {
                        launchSingleTop = true
                    }
                NavigationEvent.OpenObserverSetup -> navController.navigate(ObserverSetup) {
                    launchSingleTop = true
                }
                NavigationEvent.OpenLicences -> navController.navigate(Licences) {
                    launchSingleTop = true
                }
                NavigationEvent.OpenSettings -> navController.switchSection(Settings)
                NavigationEvent.OpenServices -> navController.navigate(Services) {
                    launchSingleTop = true
                }
                is NavigationEvent.OpenGuest -> navController.navigate(GuestDetail(event.guestKey))
                NavigationEvent.OpenGuests -> navController.switchSection(Guests)
                NavigationEvent.OpenCreateGuest -> navController.navigate(CreateGuest) {
                    launchSingleTop = true
                }
                NavigationEvent.OpenClusterActivity -> navController.navigate(ClusterActivity) {
                    launchSingleTop = true
                }
                NavigationEvent.OpenReuseTemplate -> navController.navigate(ReuseTemplate) {
                    launchSingleTop = true
                }
                NavigationEvent.OpenNodes -> navController.switchSection(Nodes)
                is NavigationEvent.OpenConsole -> navController.navigate(Console(event.guestKey))
                is NavigationEvent.OpenScripts -> navController.navigate(Scripts(event.guestKey))
                is NavigationEvent.OpenScriptDetail ->
                    navController.navigate(ScriptDetail(event.slug))
                is NavigationEvent.OpenScriptInstall ->
                    navController.navigate(ScriptInstall(event.slug))
                is NavigationEvent.OpenGuestActivity ->
                    navController.navigate(GuestActivity(event.guestKey))
                is NavigationEvent.OpenNode -> navController.navigate(NodeDetail(event.node))
                is NavigationEvent.OpenJournal -> navController.navigate(NodeJournal(event.node))
                NavigationEvent.OpenStorage -> navController.navigate(Storage) {
                    launchSingleTop = true
                }
                is NavigationEvent.OpenStorageDetail -> navController.navigate(
                    StorageDetail(event.node, event.storage),
                )
                is NavigationEvent.OpenSmart -> navController.navigate(
                    StorageSmart(event.node, event.storage),
                )
                NavigationEvent.OpenBackups -> navController.navigate(Backups) {
                    launchSingleTop = true
                }
                is NavigationEvent.OpenBackup -> navController.navigate(BackupDetail(event.id))
            }
        }
    }

    LaunchedEffect(pendingNotification, entryResolved, connection.saved?.id) {
        val request = pendingNotification ?: return@LaunchedEffect
        if (!entryResolved) return@LaunchedEffect
        // A preview opens the inbox; a real link opens only for the saved
        // server it names. A foreign/stale link is consumed without a route,
        // never resolved against a newly selected server.
        if (request.opensInbox(connection.saved?.id)) {
            navigation.send(NavigationEvent.OpenNotifications)
        }
        notificationLaunch.consume()
    }

    // A widget tap is bound to the server that produced it. A foreign, missing
    // or malformed link lands on Connections; only the saved server's own guest
    // opens a detail page, and only a Home tap refreshes the inventory.
    LaunchedEffect(pendingWidget, entryResolved, connection.busy) {
        val request = pendingWidget ?: return@LaunchedEffect
        if (!entryResolved || connection.busy) return@LaunchedEffect
        widgetLaunch.consume()
        val saved = connection.saved
        val route = request.destination(saved?.id)
        when (route) {
            WidgetRoute.Connections -> navigation.send(NavigationEvent.OpenConnections)
            WidgetRoute.Home -> navigation.send(NavigationEvent.OpenHome)
            is WidgetRoute.Guest -> {
                val owner = saved?.id ?: return@LaunchedEffect
                navigation.send(NavigationEvent.OpenGuest("$owner/${route.guestKey}"))
            }
        }
        if (request.refresh && route == WidgetRoute.Home) resourceRefresh.refresh()
    }

    ProxmieScaffold(
        selected = current,
        connection = connection,
        activeAlertCount = alerts.alerts.count { it.active }.takeIf { it > 0 }
            ?: (alerts.alerts.count { !it.active } + alerts.receipts.size),
        onNotifications = { navigation.send(NavigationEvent.OpenNotifications) },
        onServerSettings = { navigation.send(NavigationEvent.OpenSettings) },
        onRecheckConnection = { live.recheckSaved() },
        resourceRefresh = resourceRefreshState,
        onRefreshResources = { resourceRefresh.refresh() },
        onSelect = { destination ->
            when (destination) {
                ProxmoxDestination.Home -> navController.switchSection(Rack)
                ProxmoxDestination.Guests -> navController.switchSection(Guests)
                ProxmoxDestination.Nodes -> navController.switchSection(Nodes)
                ProxmoxDestination.ScriptsCatalog -> navController.switchSection(ScriptsCatalog)
                ProxmoxDestination.Settings -> navController.switchSection(Settings)
                // Rail entries without a screen never reach here: the shell only
                // offers implemented destinations.
                else -> Unit
            }
        },
        modifier = modifier,
        showNavigation = current == null || current.level != ProxmoxDestination.Level.Root,
    ) {
        NavHost(
            navController = navController,
            startDestination = Splash,
            modifier = Modifier,
        ) {
            composable<Splash> {
                SplashScreen(
                    onSession = { hasSession ->
                        navigation.send(NavigationEvent.Session(hasSession))
                    },
                )
            }
            composable<ServerSetup> {
                ServerSetupScreen(
                    onConnected = { navigation.send(NavigationEvent.EnterSession) },
                    onCancel = { navController.popBackStack() },
                )
            }
            composable<Rack> {
                RackScreen(
                    onStorage = { navigation.send(NavigationEvent.OpenStorage) },
                    onServices = { navigation.send(NavigationEvent.OpenServices) },
                    onGuestClick = { guest -> navigation.send(NavigationEvent.OpenGuest(guest.key)) },
                    onNodes = { navigation.send(NavigationEvent.OpenNodes) },
                    onGuests = { navigation.send(NavigationEvent.OpenGuests) },
                )
            }
            composable<Services> {
                ServiceLinksScreen(onBack = { navController.popBackStack() })
            }
            composable<Guests> {
                GuestsScreen(
                    onGuestClick = { guest -> navigation.send(NavigationEvent.OpenGuest(guest.key)) },
                    onCreateGuest = { navigation.send(NavigationEvent.OpenCreateGuest) },
                    onActivity = { navigation.send(NavigationEvent.OpenClusterActivity) },
                    onReuseTemplate = { navigation.send(NavigationEvent.OpenReuseTemplate) },
                )
            }
            composable<ClusterActivity> {
                ClusterActivityScreen(onBack = { navController.popBackStack() })
            }
            composable<ReuseTemplate> {
                ReuseTemplateScreen(onBack = { navController.popBackStack() })
            }
            composable<Nodes> {
                NodesScreen(
                    onNodeClick = { node -> navigation.send(NavigationEvent.OpenNode(node)) },
                )
            }
            composable<NodeDetail> { entry ->
                val route = entry.toRoute<NodeDetail>()
                NodeDetailScreen(
                    node = route.node,
                    onBack = { navController.popBackStack() },
                    onJournal = { navigation.send(NavigationEvent.OpenJournal(route.node)) },
                    onGuestClick = { key -> navigation.send(NavigationEvent.OpenGuest(key)) },
                    onGuests = { navigation.send(NavigationEvent.OpenGuests) },
                    onStorage = { storage ->
                        navigation.send(NavigationEvent.OpenStorageDetail(route.node, storage))
                    },
                    onAllStorage = { navigation.send(NavigationEvent.OpenStorage) },
                )
            }
            composable<NodeJournal> { entry ->
                val route = entry.toRoute<NodeJournal>()
                NodeJournalScreen(
                    node = route.node,
                    onBack = { navController.popBackStack() },
                )
            }
            composable<GuestDetail> { entry ->
                val route = entry.toRoute<GuestDetail>()
                GuestDetailScreen(
                    guestKey = route.guestKey,
                    onBack = { navController.popBackStack() },
                    onNodeClick = { node ->
                        navigation.send(NavigationEvent.OpenNode(node))
                    },
                    onConsoleClick = { guestKey ->
                        navigation.send(NavigationEvent.OpenConsole(guestKey))
                    },
                    onScriptsClick = { guestKey ->
                        navigation.send(NavigationEvent.OpenScripts(guestKey))
                    },
                    onActivityClick = { guestKey ->
                        navigation.send(NavigationEvent.OpenGuestActivity(guestKey))
                    },
                    onBackupsClick = { navigation.send(NavigationEvent.OpenBackups) },
                    onBackupJobClick = { id ->
                        navigation.send(NavigationEvent.OpenBackup(id))
                    },
                )
            }
            composable<GuestActivity> { entry ->
                val route = entry.toRoute<GuestActivity>()
                GuestActivityScreen(
                    guestKey = route.guestKey,
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Console> { entry ->
                val route = entry.toRoute<Console>()
                ConsoleScreen(
                    guestKey = route.guestKey,
                    onBack = { navController.popBackStack() },
                )
            }
            composable<ScriptsCatalog> {
                ScriptsCatalogScreen(
                    onOpenScript = { slug ->
                        navigation.send(NavigationEvent.OpenScriptDetail(slug))
                    },
                )
            }
            composable<ScriptDetail> { entry ->
                val route = entry.toRoute<ScriptDetail>()
                ScriptDetailScreen(
                    slug = route.slug,
                    onBack = { navController.popBackStack() },
                    onInstall = {
                        navigation.send(NavigationEvent.OpenScriptInstall(route.slug))
                    },
                )
            }
            composable<ScriptInstall> { entry ->
                val route = entry.toRoute<ScriptInstall>()
                ScriptInstallScreen(
                    slug = route.slug,
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Scripts> { entry ->
                val route = entry.toRoute<Scripts>()
                ScriptsScreen(
                    guestKey = route.guestKey,
                    onBack = { navController.popBackStack() },
                )
            }
            composable<CreateGuest> {
                CreateGuestScreen(onBack = { navController.popBackStack() })
            }
            composable<Storage> {
                StorageScreen(
                    onBack = { navController.popBackStack() },
                    onStorageClick = { target ->
                        navigation.send(
                            NavigationEvent.OpenStorageDetail(target.node, target.storage),
                        )
                    },
                    onBackups = { navigation.send(NavigationEvent.OpenBackups) },
                )
            }
            composable<StorageDetail> { entry ->
                val route = entry.toRoute<StorageDetail>()
                StorageDetailScreen(
                    node = route.node,
                    storage = route.storage,
                    onBack = { navController.popBackStack() },
                    onSmart = { node, storage ->
                        navigation.send(NavigationEvent.OpenSmart(node, storage))
                    },
                )
            }
            composable<StorageSmart> { entry ->
                val route = entry.toRoute<StorageSmart>()
                DiskSmartScreen(
                    node = route.node,
                    storage = route.storage,
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Backups> {
                BackupsScreen(
                    onBack = { navController.popBackStack() },
                    onJobClick = { id -> navigation.send(NavigationEvent.OpenBackup(id)) },
                )
            }
            composable<BackupDetail> { entry ->
                val route = entry.toRoute<BackupDetail>()
                BackupDetailScreen(
                    id = route.id,
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Notifications> {
                NotificationsScreen(
                    onBack = { navController.popBackStack() },
                    onPreferences = {
                        navigation.send(NavigationEvent.OpenNotificationPreferences)
                    },
                )
            }
            composable<NotificationPreferences> {
                NotificationPreferencesScreen(onBack = { navController.popBackStack() })
            }
            composable<ObserverSetup> {
                ObserverSetupScreen(onBack = { navController.popBackStack() })
            }
            composable<Licences> {
                LicenceScreen(onBack = { navController.popBackStack() })
            }
            composable<Settings> {
                SettingsScreen(
                    onEditServer = { navigation.send(NavigationEvent.OpenConnections) },
                    onDisconnect = { navigation.send(NavigationEvent.ResetToConnections) },
                    onAlertPreferences = {
                        navigation.send(NavigationEvent.OpenNotificationPreferences)
                    },
                    onObserverSetup = { navigation.send(NavigationEvent.OpenObserverSetup) },
                    onLicences = { navigation.send(NavigationEvent.OpenLicences) },
                )
            }
        }
    }
}

/**
 * Enter the signed-in shell and finish the entry flow. Setup and splash are
 * popped wherever they sit, and Home is pushed with everything above it
 * cleared: the shell becomes the only history, so back from Home leaves the app
 * instead of reopening the setup page that just succeeded.
 */
private fun androidx.navigation.NavHostController.enterSession() {
    popBackStack(ServerSetup, inclusive = true)
    popBackStack(Splash, inclusive = true)
    navigate(Rack) {
        popUpTo<Rack> { inclusive = true }
        launchSingleTop = true
    }
}

/**
 * Section switch: one entry per section on the back stack, previous section state
 * restored. Home is the session's root, so a section tap replaces whatever sat
 * above it and back from any section returns Home.
 */
private fun androidx.navigation.NavHostController.switchSection(
    route: Any,
) {
    navigate(route) {
        popUpTo<Rack> { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
