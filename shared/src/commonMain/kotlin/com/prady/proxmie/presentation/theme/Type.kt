package com.prady.proxmie.presentation.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.prady.proxmie.resources.Res
import com.prady.proxmie.resources.archivo
import com.prady.proxmie.resources.bricolage
import com.prady.proxmie.resources.hanken_grotesk
import com.prady.proxmie.resources.ibm_plex_mono_medium
import com.prady.proxmie.resources.ibm_plex_mono_regular
import com.prady.proxmie.resources.ibm_plex_mono_semibold
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.FontResource

/**
 * The Flutter app's bundled faces (`assets/fonts` on `main`): Bricolage
 * Grotesque for display and headings, Hanken Grotesk for body copy, and
 * Archivo plus IBM Plex Mono for the rack Home style. This is the Bento
 * branch of Flutter's `ProxmieTheme.theme`, which is the app's default.
 *
 * Each face is declared at every weight the scale asks for, so Compose picks
 * the same outline instead of synthesising a bolder cut.
 */
@Composable
fun proxmieTypography(rack: Boolean = false): Typography {
    val body = if (rack) faces(Res.font.archivo) else faces(Res.font.hanken_grotesk)
    val display = if (rack) faces(Res.font.archivo) else faces(Res.font.bricolage)
    val label = if (rack) monoFamily() else body
    return Typography(
        displayLarge = TextStyle(
            fontFamily = display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 57.sp,
            lineHeight = 64.sp,
            letterSpacing = (if (rack) -1.2 else -2.2).sp,
        ),
        displayMedium = TextStyle(
            fontFamily = display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 45.sp,
            lineHeight = 52.sp,
            letterSpacing = (if (rack) -1.0 else -1.8).sp,
        ),
        displaySmall = TextStyle(
            fontFamily = display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 36.sp,
            lineHeight = 44.sp,
            letterSpacing = (if (rack) -0.8 else -1.4).sp,
        ),
        headlineLarge = TextStyle(
            fontFamily = display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 32.sp,
            lineHeight = 40.sp,
            letterSpacing = (if (rack) -0.6 else -1.2).sp,
        ),
        headlineMedium = TextStyle(
            fontFamily = display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 28.sp,
            lineHeight = 36.sp,
            letterSpacing = (if (rack) -0.5 else -1.0).sp,
        ),
        headlineSmall = TextStyle(
            fontFamily = display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 24.sp,
            lineHeight = 32.sp,
        ),
        titleLarge = TextStyle(
            fontFamily = display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 22.sp,
            lineHeight = 28.sp,
            letterSpacing = (-0.3).sp,
        ),
        titleMedium = TextStyle(
            fontFamily = display,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            letterSpacing = 0.15.sp,
        ),
        titleSmall = TextStyle(
            fontFamily = body,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.1.sp,
        ),
        bodyLarge = TextStyle(
            fontFamily = body,
            fontWeight = FontWeight.Normal,
            fontSize = 16.sp,
            lineHeight = 24.sp,
            letterSpacing = 0.5.sp,
        ),
        bodyMedium = TextStyle(
            fontFamily = body,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.25.sp,
        ),
        bodySmall = TextStyle(
            fontFamily = body,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.4.sp,
        ),
        labelLarge = TextStyle(
            fontFamily = body,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.1.sp,
        ),
        labelMedium = TextStyle(
            fontFamily = body,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            letterSpacing = 0.5.sp,
        ),
        labelSmall = TextStyle(
            fontFamily = label,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            letterSpacing = if (rack) 1.1.sp else 0.9.sp,
        ),
    )
}

/** One file, every weight the scale requests: no synthetic emboldening. */
@Composable
private fun faces(resource: FontResource): FontFamily = FontFamily(
    Font(resource, FontWeight.Normal),
    Font(resource, FontWeight.Medium),
    Font(resource, FontWeight.SemiBold),
    Font(resource, FontWeight.Bold),
)

/** Bento's display face (Bricolage Grotesque). */
@Composable
internal fun bentoDisplayFamily(): FontFamily = faces(Res.font.bricolage)

/** Bento's body face (Hanken Grotesk). */
@Composable
internal fun bentoBodyFamily(): FontFamily = faces(Res.font.hanken_grotesk)

/** Rack's display and body face (Archivo). */
@Composable
internal fun rackFamily(): FontFamily = faces(Res.font.archivo)

/** Instrument labels and numerals (IBM Plex Mono), shared by both styles. */
@Composable
internal fun monoFamily(): FontFamily = FontFamily(
    Font(Res.font.ibm_plex_mono_regular, FontWeight.Normal),
    Font(Res.font.ibm_plex_mono_medium, FontWeight.Medium),
    Font(Res.font.ibm_plex_mono_semibold, FontWeight.SemiBold),
)
