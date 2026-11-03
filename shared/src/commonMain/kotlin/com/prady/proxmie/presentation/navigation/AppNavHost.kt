package com.prady.proxmie.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.presentation.adaptive.ProxmieScaffold
import com.prady.proxmie.presentation.screens.connections.ServerSetupScreen
import com.prady.proxmie.presentation.screens.console.ConsoleScreen
import com.prady.proxmie.presentation.screens.history.HistoryScreen
import com.prady.proxmie.presentation.screens.scripts.ScriptsScreen
import com.prady.proxmie.presentation.screens.settings.SettingsScreen
import com.prady.proxmie.presentation.screens.inventory.MonitoringScreen
import com.prady.proxmie.presentation.screens.inventory.RackScreen
import com.prady.proxmie.presentation.screens.operations.GuestDetailScreen
import com.prady.proxmie.presentation.screens.splash.SplashScreen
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
    val navigation = remember { NavigationEvents() }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val current = ProxmoxDestination.forRouteName(backStackEntry?.destination?.route)

    LaunchedEffect(navController, navigation) {
        navigation.events.collect { event ->
            when (event) {
                is NavigationEvent.Session -> navController.navigate(
                    if (event.hasSession) Rack else ServerSetup,
                ) {
                    popUpTo<Splash> { inclusive = true }
                }

                NavigationEvent.OpenConnections -> navController.navigate(ServerSetup) {
                    launchSingleTop = true
                }

                NavigationEvent.ResetToConnections -> {
                    live.disconnect()
                    navController.navigate(ServerSetup) {
                        popUpTo<Rack> { inclusive = true }
                    }
                }

                NavigationEvent.OpenHome -> navController.switchSection(Rack)
                NavigationEvent.OpenMonitoring -> navController.switchSection(Monitoring)
                NavigationEvent.OpenHistory -> navController.switchSection(History)
                NavigationEvent.OpenSettings -> navController.switchSection(Settings)
                is NavigationEvent.OpenGuest -> navController.navigate(GuestDetail(event.guestKey))
                is NavigationEvent.OpenConsole -> navController.navigate(Console(event.guestKey))
                is NavigationEvent.OpenScripts -> navController.navigate(Scripts(event.guestKey))
            }
        }
    }

    ProxmieScaffold(
        selected = current,
        onSelect = { destination ->
            when (destination) {
                ProxmoxDestination.Home -> navController.switchSection(Rack)
                ProxmoxDestination.Monitoring -> navController.switchSection(Monitoring)
                ProxmoxDestination.History -> navController.switchSection(History)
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
                    onConnected = { navigation.send(NavigationEvent.OpenHome) },
                    onCancel = { navController.popBackStack() },
                )
            }
            composable<Rack> {
                RackScreen(
                    onSignOut = { navigation.send(NavigationEvent.ResetToConnections) },
                    onMonitoring = { navigation.send(NavigationEvent.OpenMonitoring) },
                    onGuestClick = { guest -> navigation.send(NavigationEvent.OpenGuest(guest.key)) },
                )
            }
            composable<Monitoring> {
                MonitoringScreen(
                    onBack = { navController.popBackStack() },
                    onGuestClick = { guest -> navigation.send(NavigationEvent.OpenGuest(guest.key)) },
                )
            }
            composable<GuestDetail> { entry ->
                val route = entry.toRoute<GuestDetail>()
                GuestDetailScreen(
                    guestKey = route.guestKey,
                    onBack = { navController.popBackStack() },
                    onConsoleClick = { guestKey ->
                        navigation.send(NavigationEvent.OpenConsole(guestKey))
                    },
                    onScriptsClick = { guestKey ->
                        navigation.send(NavigationEvent.OpenScripts(guestKey))
                    },
                )
            }
            composable<Console> { entry ->
                val route = entry.toRoute<Console>()
                ConsoleScreen(
                    guestKey = route.guestKey,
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
            composable<History> {
                HistoryScreen(
                    onBack = { navController.popBackStack() },
                )
            }
            composable<Settings> {
                SettingsScreen(
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}

/**
 * Section switch: one entry per section on the back stack, previous section state
 * restored. Keeps rail taps from stacking duplicates.
 */
private fun androidx.navigation.NavHostController.switchSection(
    route: Any,
) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
