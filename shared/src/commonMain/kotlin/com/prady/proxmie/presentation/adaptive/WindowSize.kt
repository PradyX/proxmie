package com.prady.proxmie.presentation.adaptive

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Material 3 window width breakpoints, dependency-free (no window-size-class lib).
 * Compact: phones portrait (< 600dp). Medium: foldables/tablets portrait, phones
 * landscape (600–839dp). Expanded: tablets landscape, desktop (840dp+).
 */
enum class WindowWidthClass { Compact, Medium, Expanded }

val LocalWindowWidthClass = compositionLocalOf { WindowWidthClass.Compact }

/** Provides [LocalWindowWidthClass] to everything below it. Place above NavHost. */
@Composable
fun WindowSizeProvider(content: @Composable () -> Unit) {
    BoxWithConstraints {
        val widthClass = when {
            maxWidth < 600.dp -> WindowWidthClass.Compact
            maxWidth < 840.dp -> WindowWidthClass.Medium
            else -> WindowWidthClass.Expanded
        }
        CompositionLocalProvider(LocalWindowWidthClass provides widthClass) {
            content()
        }
    }
}

/** Max content width per class — keeps wide screens from stretching full-bleed. */
fun WindowWidthClass.contentMaxWidth(): Dp = when (this) {
    WindowWidthClass.Compact -> Dp.Infinity
    WindowWidthClass.Medium -> 640.dp
    WindowWidthClass.Expanded -> 720.dp
}
