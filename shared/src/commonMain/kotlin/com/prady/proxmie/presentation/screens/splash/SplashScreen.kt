package com.prady.proxmie.presentation.screens.splash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.theme.ProxmieTheme
import com.prady.proxmie.presentation.theme.ProxmieWordmark
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun SplashScreen(
    onSession: (hasSession: Boolean) -> Unit,
    viewModel: SplashViewModel = koinViewModel(),
) {
    val hasSession by viewModel.hasSession.collectAsStateWithLifecycle()

    LaunchedEffect(hasSession) {
        if (hasSession != null) {
            viewModel.minDelay()
            onSession(hasSession == true)
        }
    }

    SplashContent()
}

@Composable
fun SplashContent(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ProxmieWordmark(height = 48.dp, modifier = Modifier.width(238.dp))
        Text(
            text = "Your home lab, in hand",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@FormFactorPreviews
@Composable
private fun SplashContentPreview() {
    ProxmieTheme {
        SplashContent()
    }
}
