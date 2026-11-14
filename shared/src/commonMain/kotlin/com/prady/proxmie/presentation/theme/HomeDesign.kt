package com.prady.proxmie.presentation.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prady.proxmie.domain.appearance.HomeStyle

/**
 * Home's visual language, resolved once per style and shared by the shell and
 * every Home module — the Compose counterpart of Flutter's `HomeDesign`
 * ThemeExtension. Rack is an instrument panel (hairlines, mono labels, square
 * geometry); Bento is a warm editorial grid (soft tiles, display type,
 * generous radii). Both draw from the same accent scheme and surface setting,
 * so switching an accent or light/dark restyles Home without a rebuild.
 */
data class HomeDesign(
    val style: HomeStyle,
    val isDark: Boolean,
    val field: Color,
    val tile: Color,
    val tileMuted: Color,
    val inkTile: Color,
    val onInkTile: Color,
    val hairline: Color,
    val ink: Color,
    val inkMuted: Color,
    val signal: Color,
    val onSignal: Color,
    val track: Color,
    val positive: Color,
    val warning: Color,
    val negative: Color,
    val chrome: Color,
    val chromeInk: Color,
    val chromeMuted: Color,
    /** Rack 6dp / Bento 14dp controls, as Flutter's themes pin them. */
    val controlRadius: Dp,
    /** Bento's 24dp panel corner. */
    val panelCorner: Dp,
    /** Style geometry: Rack squares off (4dp tile, 2dp panel), Bento rounds. */
    val tileRadius: Dp,
    val panelRadius: Dp,
    val gap: Dp,
    val display: TextStyle,
    val title: TextStyle,
    val body: TextStyle,
    val label: TextStyle,
    val mono: TextStyle,
    val numeral: TextStyle,
    val unit: TextStyle,
) {
    val isRack: Boolean get() = style == HomeStyle.rack

    val tileShape get() = RoundedCornerShape(tileRadius)
    val panelShape get() = RoundedCornerShape(panelRadius)
    val controlShape get() = RoundedCornerShape(controlRadius)

    /** The signal tint used behind progress tracks. */
    val signalTrack: Color
        get() = lerp(track, signal, if (isDark) 0.22f else 0.14f)

    /** Panel fill honouring the solid/frosted surface setting. */
    fun fill(color: Color): Color = color
}

/** Typography supplied by the theme; kept separate so the resolver stays pure. */
data class HomeFonts(
    val bentoDisplay: FontFamily,
    val bentoBody: FontFamily,
    val rack: FontFamily,
    val mono: FontFamily,
)

/** Resolves the token set exactly as Flutter's `HomeDesign.resolve` does. */
fun homeDesignFor(
    colors: ColorScheme,
    style: HomeStyle,
    dark: Boolean,
    fonts: HomeFonts,
): HomeDesign {
    val rack = style == HomeStyle.rack
    val signal = colors.primary
    val positive = if (dark) Color(0xFF75D8A2) else Color(0xFF247B4F)
    val negative = if (dark) Color(0xFFFF747A) else Color(0xFFC62828)
    val warning = if (dark) Color(0xFFFFC24B) else Color(0xFF8A5200)
    val field = if (rack) {
        if (dark) Color(0xFF0C0E10) else Color(0xFFF2F3F5)
    } else {
        colors.surface
    }
    val tile = if (rack) {
        if (dark) Color(0xFF14181C) else Color.White
    } else {
        colors.surfaceContainerLow
    }
    val tileMuted = if (rack) {
        if (dark) Color(0xFF101317) else Color(0xFFF7F8FA)
    } else {
        colors.surfaceContainer
    }
    val hairline = if (dark) Color(0x1AFFFFFF) else Color(0x14000000)
    val chrome = if (rack) {
        if (dark) Color(0xFF08090A) else Color(0xFFECEEF1)
    } else {
        colors.surfaceContainerLow
    }
    val ink = colors.onSurface
    val inkMuted = colors.onSurfaceVariant
    val displayFamily = if (rack) fonts.rack else fonts.bentoDisplay
    val bodyFamily = if (rack) fonts.rack else fonts.bentoBody

    return HomeDesign(
        style = style,
        isDark = dark,
        field = field,
        tile = tile,
        tileMuted = tileMuted,
        inkTile = if (dark) Color(0xFF0F0A0C) else Color(0xFF241A1D),
        onInkTile = Color(0xFFFBF2F0),
        hairline = hairline,
        ink = ink,
        inkMuted = inkMuted,
        signal = signal,
        onSignal = colors.onPrimary,
        track = if (dark) Color(0x1FFFFFFF) else Color(0x14000000),
        positive = positive,
        warning = warning,
        negative = negative,
        chrome = chrome,
        chromeInk = if (rack) {
            if (dark) Color(0xFFF1EBED) else Color(0xFF2D2226)
        } else {
            colors.onSurface
        },
        chromeMuted = if (rack) {
            if (dark) Color(0xFFA99AA0) else Color(0xFF75646A)
        } else {
            colors.onSurfaceVariant
        },
        controlRadius = if (rack) 6.dp else 14.dp,
        panelCorner = 24.dp,
        tileRadius = if (rack) 4.dp else 18.dp,
        panelRadius = if (rack) 2.dp else 26.dp,
        gap = if (rack) 10.dp else 16.dp,
        display = TextStyle(
            fontFamily = displayFamily,
            fontSize = if (rack) 26.sp else 42.sp,
            lineHeight = if (rack) 29.sp else 44.sp,
            fontWeight = if (rack) FontWeight.Medium else FontWeight.SemiBold,
            letterSpacing = if (rack) (-0.5).sp else (-1.6).sp,
            color = ink,
        ),
        title = TextStyle(
            fontFamily = if (rack) bodyFamily else displayFamily,
            fontSize = if (rack) 14.sp else 18.sp,
            lineHeight = if (rack) 18.sp else 23.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = if (rack) 0.sp else (-0.3).sp,
            color = ink,
        ),
        body = TextStyle(
            fontFamily = bodyFamily,
            fontSize = if (rack) 13.sp else 13.5.sp,
            lineHeight = if (rack) 19.sp else 20.sp,
            fontWeight = FontWeight.Normal,
            color = ink,
        ),
        label = TextStyle(
            fontFamily = if (rack) fonts.mono else bodyFamily,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = if (rack) 1.5.sp else 1.2.sp,
            color = inkMuted,
        ),
        mono = TextStyle(
            fontFamily = fonts.mono,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Normal,
            color = inkMuted,
            fontFeatureSettings = "tnum",
        ),
        numeral = TextStyle(
            fontFamily = displayFamily,
            fontSize = if (rack) 28.sp else 30.sp,
            lineHeight = if (rack) 28.sp else 30.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = if (rack) (-0.8).sp else (-0.9).sp,
            color = ink,
            fontFeatureSettings = "tnum",
        ),
        unit = TextStyle(
            fontFamily = if (rack) fonts.mono else bodyFamily,
            fontSize = 10.5.sp,
            lineHeight = 13.sp,
            fontWeight = FontWeight.Medium,
            color = inkMuted,
        ),
    )
}

/** The active Home tokens; the theme always provides them. */
val LocalHomeDesign = staticCompositionLocalOf<HomeDesign> {
    error("HomeDesign is missing: compose Home inside ProxmieTheme")
}

@Composable
fun homeDesign(): HomeDesign = LocalHomeDesign.current

/** Resolves the token set from the current scheme and the persisted style. */
@Composable
fun rememberHomeDesign(colors: ColorScheme, style: HomeStyle, dark: Boolean): HomeDesign {
    val fonts = HomeFonts(
        bentoDisplay = bentoDisplayFamily(),
        bentoBody = bentoBodyFamily(),
        rack = rackFamily(),
        mono = monoFamily(),
    )
    return remember(colors, style, dark, fonts) {
        homeDesignFor(colors, style, dark, fonts)
    }
}
