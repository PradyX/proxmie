package com.prady.proxmie.presentation.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prady.proxmie.domain.services.ServiceIconVariant

/**
 * The square carrying a service's downloaded artwork, or its first letter when
 * none is stored. The background is fixed by the stored variant, so artwork is
 * never drawn on a surface it was not made for.
 *
 * `framed = false` drops that square for artwork-led tiles (Home's service
 * grid): the stored image fills the size on whatever the caller draws. A
 * service with no artwork still keeps its tinted square so the letter reads.
 */
@Composable
fun ServiceIconBadge(
    bytes: ByteArray?,
    label: String,
    variant: ServiceIconVariant = ServiceIconVariant.base,
    size: Dp = 44.dp,
    framed: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val (background, foreground) = when (variant) {
        ServiceIconVariant.dark -> Color(0xFF241B1F) to Color(0xFFF6E6E9)
        ServiceIconVariant.light -> Color(0xFFF8ECEF) to Color(0xFF302326)
        ServiceIconVariant.base -> MaterialTheme.colorScheme.surfaceContainerHighest to
            MaterialTheme.colorScheme.onSurfaceVariant
    }
    val bitmap = remember(bytes) {
        bytes?.let { runCatching { decodeServiceIcon(it) }.getOrNull() }
    }
    val shape = RoundedCornerShape(12.dp)
    val bare = bitmap != null && !framed
    Box(
        modifier
            .size(size)
            .then(
                if (bare) {
                    Modifier
                } else {
                    Modifier
                        .clip(shape)
                        .background(background)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(size * if (bare) 0.02f else 0.16f),
            )
        } else {
            Text(
                text = serviceIconInitial(label),
                color = foreground,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = MaterialTheme.typography.titleMedium.fontSize * (size.value / 44f),
                ),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** `jellyfin` → `J`; an empty label gets a neutral `?`. */
fun serviceIconInitial(label: String): String {
    val trimmed = label.trim()
    if (trimmed.isEmpty()) return "?"
    return trimmed.first().uppercaseChar().toString()
}

/** Decodes one stored PNG. A malformed file falls back to the monogram. */
expect fun decodeServiceIcon(bytes: ByteArray): ImageBitmap?
