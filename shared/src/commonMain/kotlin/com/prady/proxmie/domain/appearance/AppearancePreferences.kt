package com.prady.proxmie.domain.appearance

import androidx.compose.ui.graphics.Color

/** System / Light / Dark, as the Flutter theme-mode record stores it. */
enum class ThemeMode { system, light, dark }

/** Solid or Frosted surfaces, as the Flutter appearance record stores it. */
enum class SurfaceStyle { solid, frosted }

/** Home's two visual languages, as the Flutter appearance record stores them. */
enum class HomeStyle { bento, rack }

/**
 * The accent collection, 1:1 with Flutter's `AccentColor`: nine plain seeds plus
 * the 23 Omarchy palettes, each as a colour only — no fonts, artwork or palette
 * files are imported.
 */
enum class Accent(val seed: Color, val label: String, val storageId: String) {
    proxmie(Color(0xFFBB3A29), "Proxmie brick", "proxmie"),
    green(Color(0xFF4C662B), "Green", "green"),
    blue(Color(0xFF3568C0), "Blue", "blue"),
    purple(Color(0xFF7952B3), "Purple", "purple"),
    teal(Color(0xFF008577), "Teal", "teal"),
    pink(Color(0xFFB74786), "Pink", "pink"),
    orange(Color(0xFFBD651C), "Orange", "orange"),
    amber(Color(0xFFA47716), "Amber", "amber"),
    grey(Color(0xFF60636A), "Grey", "grey"),
    omarchyCatppuccin(Color(0xFF89B4FA), "Catppuccin", "omarchy.catppuccin"),
    omarchyCatppuccinLatte(Color(0xFF1E66F5), "Catppuccin Latte", "omarchy.catppuccin-latte"),
    omarchyEthereal(Color(0xFF7D82D9), "Ethereal", "omarchy.ethereal"),
    omarchyEverforest(Color(0xFF7FBBB3), "Everforest", "omarchy.everforest"),
    omarchyFlexokiLight(Color(0xFF205EA6), "Flexoki Light", "omarchy.flexoki-light"),
    omarchyGruvbox(Color(0xFF7DAEA3), "Gruvbox", "omarchy.gruvbox"),
    omarchyHackerman(Color(0xFF82FB9C), "Hackerman", "omarchy.hackerman"),
    omarchyKanagawa(Color(0xFFDCD7BA), "Kanagawa", "omarchy.kanagawa"),
    omarchyLastHorizon(Color(0xFFB59790), "Last Horizon", "omarchy.last-horizon"),
    omarchyLumon(Color(0xFF8BC9EB), "Lumon", "omarchy.lumon"),
    omarchyLupine(Color(0xFF3264EB), "Lupine", "omarchy.lupine"),
    omarchyMatteBlack(Color(0xFFE68E0D), "Matte Black", "omarchy.matte-black"),
    omarchyMiasma(Color(0xFF78824B), "Miasma", "omarchy.miasma"),
    omarchyNord(Color(0xFF81A1C1), "Nord", "omarchy.nord"),
    omarchyOsakaJade(Color(0xFF509475), "Osaka Jade", "omarchy.osaka-jade"),
    omarchyRetro82(Color(0xFFFAA968), "Retro 82", "omarchy.retro-82"),
    omarchyRistretto(Color(0xFFF38D70), "Ristretto", "omarchy.ristretto"),
    omarchyRosePine(Color(0xFF56949F), "Rosé Pine", "omarchy.rose-pine"),
    omarchySolitude(Color(0xFF798186), "Solitude", "omarchy.solitude"),
    omarchyStarship(Color(0xFFFF9F0A), "Starship", "omarchy.starship"),
    omarchyTokyoNight(Color(0xFF7AA2F7), "Tokyo Night", "omarchy.tokyo-night"),
    omarchyVantablack(Color(0xFF8D8D8D), "Vantablack", "omarchy.vantablack"),
    omarchyWhite(Color(0xFF6E6E6E), "White", "omarchy.white"),
    ;

    companion object {
        /** Legacy records stay byte-for-byte compatible with schema 1. */
        fun byStorageId(id: String?): Accent =
            entries.firstOrNull { it.storageId == id } ?: proxmie
    }
}

/**
 * Everything the appearance service persists. Ranges match Flutter's appearance
 * record (contrast 1–2, glass 0.5–1) so a record written by either app reads
 * the same; mode and text scale live here too so one screen owns the whole
 * appearance contract.
 */
data class AppearancePreferences(
    val mode: ThemeMode = ThemeMode.system,
    val accent: Accent = Accent.proxmie,
    val surface: SurfaceStyle = SurfaceStyle.solid,
    val homeStyle: HomeStyle = HomeStyle.bento,
    val contrast: Float = DefaultContrast,
    val glassOpacity: Float = DefaultGlassOpacity,
    val textScale: Float = 1f,
) {
    /** Out-of-range values fall back, never crash the theme. */
    fun normalised(): AppearancePreferences = copy(
        contrast = if (contrast.isFinite()) contrast.coerceIn(MinContrast, MaxContrast) else DefaultContrast,
        glassOpacity = if (glassOpacity.isFinite()) {
            glassOpacity.coerceIn(MinGlassOpacity, MaxGlassOpacity)
        } else {
            DefaultGlassOpacity
        },
        textScale = if (textScale.isFinite()) textScale.coerceIn(1f, MaxTextScale) else 1f,
    )

    /** 200% text is allowed; beyond that Material 3 does not scale predictably. */
    val effectiveTextScale: Float get() = normalised().textScale

    companion object {
        const val DefaultContrast = 1f
        const val MinContrast = 1f
        const val MaxContrast = 2f
        const val DefaultGlassOpacity = 0.78f
        const val MinGlassOpacity = 0.5f
        const val MaxGlassOpacity = 1f

        /** 200% text. */
        const val MaxTextScale = 2f

        val Default = AppearancePreferences()
        val Accents: List<Accent> = Accent.entries
        val Count: Int get() = Accent.entries.size
    }
}

/**
 * Whether the app renders dark: an explicit setting wins and `system` follows
 * the platform. The theme and any surface that picks theme-dependent artwork
 * must use this same answer.
 */
fun AppearancePreferences.isDark(systemDark: Boolean): Boolean =
    when (normalised().mode) {
        ThemeMode.dark -> true
        ThemeMode.light -> false
        ThemeMode.system -> systemDark
    }
