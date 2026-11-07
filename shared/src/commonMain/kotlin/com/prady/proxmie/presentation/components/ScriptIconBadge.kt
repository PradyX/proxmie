package com.prady.proxmie.presentation.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prady.proxmie.data.scripts.CatalogIconRepository
import com.prady.proxmie.domain.scripts.CommunityScript
import com.prady.proxmie.domain.services.ServiceIconVariant

/**
 * The reference's `ScriptIconBadge`: upstream selfh.st artwork when it has
 * loaded, otherwise the same monogram fallback as a service icon. Catalog
 * artwork is always drawn on the light variant; no error is shown when an
 * optional image cannot be fetched.
 */
@Composable
fun ScriptIconBadge(
    script: CommunityScript,
    icons: CatalogIconRepository?,
    size: Dp = 44.dp,
) {
    var bytes by remember(script.iconUrl) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(script.iconUrl, icons) {
        bytes = script.iconUrl?.let { uri -> icons?.load(uri) }
    }
    ServiceIconBadge(
        bytes = bytes,
        label = script.name,
        variant = ServiceIconVariant.light,
        size = size,
    )
}