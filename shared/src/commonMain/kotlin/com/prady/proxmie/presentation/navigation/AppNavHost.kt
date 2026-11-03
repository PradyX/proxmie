package com.prady.proxmie.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.prady.proxmie.data.connections.LiveConnectionController
import com.prady.proxmie.presentation.screens.connections.ServerSetupScreen
import com.prady.proxmie.presentation.screens.home.HomeScreen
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
                    navController.navigate(if (hasSession) Home else ServerSetup) {
                        popUpTo<Splash> { inclusive = true }
                    }
                },
            )
        }
        composable<ServerSetup> {
            ServerSetupScreen(
                onConnected = {
                    navController.navigate(Home) {
                        popUpTo<ServerSetup> { inclusive = true }
                    }
                },
                onCancel = { navController.popBackStack() },
            )
        }
        composable<Home> {
            HomeScreen(
                onSignOut = {
                    live.disconnect()
                    navController.navigate(ServerSetup) {
                        popUpTo<Home> { inclusive = true }
                    }
                },
            )
        }
    }
}
