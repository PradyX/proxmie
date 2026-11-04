package com.prady.proxmie.presentation.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.prady.proxmie.presentation.adaptive.FormFactorPreviews
import com.prady.proxmie.presentation.theme.ControlShape
import com.prady.proxmie.presentation.theme.ProxmieTheme

@Composable
fun LoadingContent(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
fun ErrorContent(
    message: String,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
            if (onRetry != null) {
                Spacer(Modifier.padding(vertical = 8.dp))
                Button(onClick = onRetry) { Text("Retry") }
            }
        }
    }
}

/**
 * Flutter's `FilledButton.icon`: 52dp tall, 14dp corners, label in the
 * large-label style, and a leading arrow on the setup flow's continue action.
 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingArrow: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = ControlShape,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            horizontal = 24.dp,
            vertical = 14.dp,
        ),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (loading) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            } else if (leadingArrow) {
                ForwardArrow(tint = LocalContentColor.current)
            }
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Lucide `arrow-right`, drawn as path data like the rail glyphs. */
@Composable
internal fun ForwardArrow(modifier: Modifier = Modifier, tint: Color = LocalContentColor.current, size: Dp = 18.dp) {
    val shaft = remember { PathParser().parsePathString("M5 12h14").toPath() }
    val head = remember { PathParser().parsePathString("m12 5 7 7-7 7").toPath() }
    Canvas(modifier.size(size)) {
        val factor = this.size.minDimension / 24f
        val stroke = Stroke(width = 2f * factor, cap = StrokeCap.Round, join = StrokeJoin.Round)
        scale(factor, factor, pivot = Offset.Zero) {
            listOf<Path>(shaft, head).forEach { drawPath(it, tint, style = stroke) }
        }
    }
}

@FormFactorPreviews
@Composable
private fun ErrorContentPreview() {
    ProxmieTheme {
        ErrorContent(message = "Something went wrong.", onRetry = {})
    }
}
