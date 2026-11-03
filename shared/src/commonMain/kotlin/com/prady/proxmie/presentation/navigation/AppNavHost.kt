package com.prady.proxmie.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.presentation.screens.connections.ServerSetupScreen
import com.prady.proxmie.presentation.screens.inventory.MonitoringScreen
import com.prady.proxmie.presentation.screens.inventory.RackScreen
import com.prady.proxmie.presentation.screens.operations.GuestDetailScreen
import com.prady.proxmie.presentation.screens.splash.SplashScreen
import org.koin.compose.koinInject

/**
 * Single NavHost for the shared Compose graph.
 * Splash decides the next destination based on the stored session.
 */
@Composable
fun AppNavHost(modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    val live = koinInject<LiveConnectionController>()
    NavHost(
        navController = navController,
        startDestination = Splash,
        modifier = modifier,
    ) {
        composable<Splash> {
            SplashScreen(
                onSession = { hasSession ->
                    navController.navigate(if (hasSession) Rack else ServerSetup) {
                        popUpTo<Splash> { inclusive = true }
                    }
                },
            )
        }
        composable<ServerSetup> {
            ServerSetupScreen(
                onConnected = {
                    navController.navigate(Rack) {
                        popUpTo<ServerSetup> { inclusive = true }
                    }
                },
                onCancel = { navController.popBackStack() },
            )
        }
        composable<Rack> {
            RackScreen(
                onSignOut = {
                    live.disconnect()
                    navController.navigate(ServerSetup) {
                        popUpTo<Rack> { inclusive = true }
                    }
                },
                onMonitoring = { navController.navigate(Monitoring) },
                onGuestClick = { guest -> navController.navigate(GuestDetail(guest.key)) },
            )
        }
        composable<Monitoring> {
            MonitoringScreen(
                onBack = { navController.popBackStack() },
                onGuestClick = { guest -> navController.navigate(GuestDetail(guest.key)) },
            )
        }
        composable<GuestDetail> { entry ->
            val route = entry.toRoute<GuestDetail>()
            GuestDetailScreen(
                guestKey = route.guestKey,
                onBack = { navController.popBackStack() },
            )
        }
    }
}
