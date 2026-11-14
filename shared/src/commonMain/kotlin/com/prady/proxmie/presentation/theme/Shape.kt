package com.prady.proxmie.presentation.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/** Flutter's control corners (`BorderRadius.circular(14)` in Bento). */
val ControlShape = RoundedCornerShape(14.dp)

/** Flutter's panel corners (`BorderRadius.circular(24)` in Bento). */
val PanelShape = RoundedCornerShape(24.dp)

/**
 * Material 3 shape scale from the Flutter theme: 14dp controls and 24dp
 * panels. Text fields take `extraSmall` in Compose, buttons take `full` (passed
 * explicitly as [ControlShape]), and cards take `medium`.
 */
val AppShapes = Shapes(
    extraSmall = ControlShape,
    small = ControlShape,
    medium = PanelShape,
    large = PanelShape,
    extraLarge = PanelShape,
)

/** Rack's tighter corners: 6dp controls and 4dp panels. */
val RackShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(4.dp),
    large = RoundedCornerShape(4.dp),
    extraLarge = RoundedCornerShape(4.dp),
)
