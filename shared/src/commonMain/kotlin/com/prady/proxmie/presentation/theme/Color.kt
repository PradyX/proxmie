package com.prady.proxmie.presentation.theme

import androidx.compose.ui.graphics.Color

/**
 * Proxmie brand colours, taken from the supplied wordmark SVG and its rose
 * background reference (`lib/core/theme/theme.dart`, `ProxmieColors`).
 */
object BrandColors {
    val Brick = Color(0xFFBB3A29)
    val Rose = Color(0xFFCC768F)
    val Blush = Color(0xFFDBB4C8)
    val Ink = Color(0xFF301C24)
}

// Material 3 roles derived from the brick seed. Values are the ones the Flutter
// theme pins explicitly (`MaterialTheme._scheme`), so both apps paint the same
// surface stack, outline ramp and control colours. Secondary and tertiary are
// pinned to the brick family on purpose: the logo's rose/blush are decorative
// and never colour controls.
val primaryLight = BrandColors.Brick
val onPrimaryLight = Color(0xFFFFFFFF)
val primaryContainerLight = Color(0xFFFFDAD3)
val onPrimaryContainerLight = Color(0xFF4A160F)
val secondaryLight = primaryLight
val onSecondaryLight = onPrimaryLight
val secondaryContainerLight = primaryContainerLight
val onSecondaryContainerLight = onPrimaryContainerLight
val tertiaryLight = primaryLight
val onTertiaryLight = onPrimaryLight
val tertiaryContainerLight = primaryContainerLight
val onTertiaryContainerLight = onPrimaryContainerLight
val backgroundLight = Color(0xFFFFF8F7)
val onBackgroundLight = Color(0xFF302326)
val surfaceLight = Color(0xFFFFF8F7)
val onSurfaceLight = Color(0xFF302326)
val surfaceVariantLight = Color(0xFFEDDAE1)
val onSurfaceVariantLight = Color(0xFF6D555D)
val surfaceTintLight = primaryLight
val inverseSurfaceLight = Color(0xFF35282E)
val inverseOnSurfaceLight = Color(0xFFF6E6E9)
val inversePrimaryLight = Color(0xFFFFB4A8)
val errorLight = Color(0xFFBA1A1A)
val onErrorLight = Color(0xFFFFFFFF)
val errorContainerLight = Color(0xFFFFDAD6)
val onErrorContainerLight = Color(0xFF410002)
val outlineLight = Color(0xFF8D727B)
val outlineVariantLight = Color(0xFFE3CDD5)
val scrimLight = Color(0xFF000000)
val surfaceBrightLight = Color(0xFFFFF8F7)
val surfaceDimLight = Color(0xFFE9D9DE)
val surfaceContainerLowestLight = Color(0xFFFFFFFF)
val surfaceContainerLowLight = Color(0xFFFFF0F2)
val surfaceContainerLight = Color(0xFFF8ECEF)
val surfaceContainerHighLight = Color(0xFFF2E2E7)
val surfaceContainerHighestLight = Color(0xFFEDDAE1)

// Fixed roles are brightness-independent in Material 3; the Flutter theme takes
// them straight from the brick tonal ramp, so both schemes share these values.
val primaryFixed = Color(0xFFFFDAD3)
val primaryFixedDim = Color(0xFFFFB4A8)
val onPrimaryFixed = Color(0xFF4A160F)
val onPrimaryFixedVariant = Color(0xFF7A2419)

val primaryDark = Color(0xFFFFB4A8)
val onPrimaryDark = Color(0xFF5F150C)
val primaryContainerDark = Color(0xFF86271C)
val onPrimaryContainerDark = Color(0xFFFFDAD3)
val secondaryDark = primaryDark
val onSecondaryDark = onPrimaryDark
val secondaryContainerDark = primaryContainerDark
val onSecondaryContainerDark = onPrimaryContainerDark
val tertiaryDark = primaryDark
val onTertiaryDark = onPrimaryDark
val tertiaryContainerDark = primaryContainerDark
val onTertiaryContainerDark = onPrimaryContainerDark
val backgroundDark = Color(0xFF1D1417)
val onBackgroundDark = Color(0xFFF6E6E9)
val surfaceDark = Color(0xFF1D1417)
val onSurfaceDark = Color(0xFFF6E6E9)
val surfaceVariantDark = Color(0xFF423238)
val onSurfaceVariantDark = Color(0xFFD5BCC5)
val surfaceTintDark = primaryDark
val inverseSurfaceDark = Color(0xFFF6E6E9)
val inverseOnSurfaceDark = Color(0xFF302326)
val inversePrimaryDark = BrandColors.Brick
val errorDark = Color(0xFFFFB4AB)
val onErrorDark = Color(0xFF690005)
val errorContainerDark = Color(0xFF93000A)
val onErrorContainerDark = Color(0xFFFFDAD6)
val outlineDark = Color(0xFFA58A95)
val outlineVariantDark = Color(0xFF614B55)
val scrimDark = Color(0xFF000000)
val surfaceBrightDark = Color(0xFF49373F)
val surfaceDimDark = Color(0xFF1D1417)
val surfaceContainerLowestDark = Color(0xFF160F12)
val surfaceContainerLowDark = Color(0xFF241B1F)
val surfaceContainerDark = Color(0xFF2B2024)
val surfaceContainerHighDark = Color(0xFF35282E)
val surfaceContainerHighestDark = Color(0xFF423238)
