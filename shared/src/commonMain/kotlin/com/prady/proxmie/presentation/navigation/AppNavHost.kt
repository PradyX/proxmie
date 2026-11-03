package com.prady.proxmie.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.prady.proxmie.presentation.screens.auth.SignInScreen
import com.prady.proxmie.presentation.screens.home.HomeScreen
import com.prady.proxmie.presentation.screens.splash.SplashScreen

/**
 * Single NavHost for the shared Compose graph.
 * Splash decides the next destination based on the stored session.
 */
@Composable
fun AppNavHost(modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = Splash,
        modifier = modifier,
    ) {
        composable<Splash> {
            SplashScreen(
                onSession = { hasSession ->
                    navController.navigate(if (hasSession) Home else SignIn) {
                        popUpTo<Splash> { inclusive = true }
                    }
                },
            )
        }
        composable<SignIn> {
            SignInScreen(
                onSignedIn = {
                    navController.navigate(Home) {
                        popUpTo<SignIn> { inclusive = true }
                    }
                },
            )
        }
        composable<Home> {
            HomeScreen(
                onSignOut = {
                    navController.navigate(SignIn) {
                        popUpTo<Home> { inclusive = true }
                    }
                },
            )
        }
    }
}
