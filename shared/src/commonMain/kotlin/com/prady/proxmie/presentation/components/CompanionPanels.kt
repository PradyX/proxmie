package com.prady.proxmie.presentation.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import com.prady.proxmie.presentation.theme.PanelShape
import com.prady.proxmie.presentation.theme.homeDesign

/**
 * Flutter's `CompanionPanel`: a 24dp panel with a hairline outline, an
 * optional title and 24dp of padding. The card colour comes from the scheme's
 * lowest surface, exactly as the Flutter card theme pins it.
 */
@Composable
fun CompanionPanel(
    modifier: Modifier = Modifier,
    title: String? = null,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val design = homeDesign()
    val shape = if (design.isRack) design.tileShape else PanelShape
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(24.dp)) {
            if (title != null) {
                androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth()) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    action?.invoke()
                }
                Spacer(Modifier.height(18.dp))
            }
            content()
        }
    }
}

/** Flutter's `DetailLine`: a quiet label over a selectable value. */
@Composable
fun DetailLine(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        SelectionContainer {
            Text(value, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/**
 * Flutter's `MessagePanel`: an info glyph, a title and the message, all inside
 * a companion panel. Used for both failures and guidance.
 */
@Composable
fun MessagePanel(title: String, message: String, modifier: Modifier = Modifier) {
    CompanionPanel(modifier = modifier) {
        InfoGlyph()
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Lucide `info` at 32dp, drawn as path data (no icon artifact). */
@Composable
private fun InfoGlyph() {
    val bar = remember { PathParser().parsePathString("M12 16v-4").toPath() }
    val dot = remember { PathParser().parsePathString("M12 8h.01").toPath() }
    val tint = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(32.dp)) {
        val factor = size.minDimension / 24f
        val stroke = Stroke(width = 2f * factor, cap = StrokeCap.Round)
        drawCircle(
            color = tint,
            radius = 10f * factor,
            center = Offset(12f * factor, 12f * factor),
            style = stroke,
        )
        scale(factor, factor, pivot = Offset.Zero) {
            listOf(bar, dot).forEach { drawPath(it, tint, style = stroke) }
        }
    }
}
