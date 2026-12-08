package com.numberone.numberone.core.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * Tracks which theme NumberOneTheme is currently drawing, so the shared gradients below can
 * follow light/dark without changing any call site. Backed by Compose state: every screen that
 * reads a gradient recomposes automatically when the theme flips.
 */
object NumberOneThemeState {
    var isDark by mutableStateOf(true)
        internal set
}

/**
 * Number One - Luxury Color System
 * Dark: Obsidian & Champagne Gold.  Light: Royal Ivory & Pearl with antique-gold accents.
 */
object NumberOneColors {

    // ==========================================
    // BRAND - OBSIDIAN, IVORY & GOLD
    // ==========================================

    val Obsidian = Color(0xFF0B0A08)
    val WarmBlack = Color(0xFF1A150B)
    val Onyx = Color(0xFF15130F)
    val Graphite = Color(0xFF1F1C16)
    val Champagne = Color(0xFFE6CB8B)
    val GoldLight = Color(0xFFF2DFAE)
    val GoldMid = Color(0xFFD4B06A)
    val GoldDeep = Color(0xFFB38F47)
    val Bronze = Color(0xFF80601C)
    val RoyalGold = Color(0xFF9A7428)
    val Ivory = Color(0xFFEFE8D8)
    val Pearl = Color(0xFFFAF7F0)
    val SoftIvory = Color(0xFFF7F2E7)
    val WarmWhite = Color(0xFFFFFDF8)
    val Emerald = Color(0xFF6CC7A1)
    val EmeraldDeep = Color(0xFF1E7A5C)

    // ==========================================
    // DARK THEME
    // ==========================================

    val DarkBackground = Obsidian
    val DarkSurface = Onyx
    val DarkSurfaceLow = Color(0xFF100F0C)
    val DarkSurfaceHigh = Graphite
    val DarkSurfaceHighest = Color(0xFF2A261D)
    val DarkBorder = Color(0xFF3A3427)
    val DarkText = Ivory
    val DarkMutedText = Color(0xFFB7AF9D)
    val DarkError = Color(0xFFF08A80)
    val DarkSuccess = Emerald

    // ==========================================
    // LIGHT THEME - Royal Ivory
    // ==========================================

    /** Soft ivory page so warm-white cards stand out gently. */
    val LightBackground = SoftIvory
    /** Warm-white cards. */
    val LightSurface = WarmWhite
    val LightSurfaceLow = Pearl
    val LightSurfaceHigh = Color(0xFFF3ECDD)
    val LightSurfaceHighest = Color(0xFFEBE2CE)
    val LightBorder = Color(0xFFE4D9C1)
    /** Deep warm ink: crisp, readable, never pure black. */
    val LightInk = Color(0xFF1C1810)
    val LightPrimary = Bronze
    val LightMutedText = Color(0xFF6B6353)
    val LightError = Color(0xFFB3261E)
    val LightSuccess = EmeraldDeep

    // ==========================================
    // STATUS TONES
    // ==========================================

    val SuccessOnDark = Color(0xFF6CC7A1)
    val SuccessOnLight = Color(0xFF047857)
    val WarningOnDark = Color(0xFFE9B65A)
    val WarningOnLight = Color(0xFFB45309)
    val DangerOnDark = Color(0xFFF08A80)
    val DangerOnLight = Color(0xFFB91C1C)
    val InkOnGold = Color(0xFF171207)

    // Service brand badge (VIP / WA / TG tags in checkout)
    val ServiceBadgeGold = Color(0xFFD4B06A)
    val ServiceBadgeInk = Color(0xFF171207)

    // Material 3 scheme roles - dark
    val SchemeDarkPrimaryContainer = Color(0xFF2E2510)
    val SchemeDarkOutline = Color(0xFF807559)

    // Material 3 scheme roles - light
    val SchemeLightPrimaryContainer = Color(0xFFF3E6C4)
    val SchemeLightOnPrimaryContainer = Color(0xFF3D2E0C)
    val SchemeLightSecondary = Color(0xFF6B5420)
    val SchemeLightSecondaryContainer = Color(0xFFF5ECD6)
    val SchemeLightOnSecondaryContainer = Color(0xFF2E2409)
    val SchemeLightOutline = Color(0xFFB9AE95)
    val SchemeLightInverseSurface = Color(0xFF2B261C)
    val SchemeLightInverseOnSurface = Color(0xFFF6EFDF)

    // Containers for success and error messages - dark
    val EmeraldContainer = Color(0xFF12362A)
    val OnEmeraldContainer = Color(0xFFBDEBD7)
    val ErrorContainer = Color(0xFF3D1714)
    val OnErrorContainer = Color(0xFFFFD9D4)

    // Containers for success and error messages - light
    val LightEmeraldContainer = Color(0xFFD5F1E4)
    val LightOnEmeraldContainer = Color(0xFF0B3D2C)
    val LightErrorContainer = Color(0xFFFCE3DF)
    val LightOnErrorContainer = Color(0xFF410E0B)

    // ==========================================
    // GRADIENTS (theme-aware: same names, follow light/dark automatically)
    // ==========================================

    private val DarkBackgroundGradient = Brush.verticalGradient(listOf(Obsidian, Color(0xFF141008), Obsidian))
    private val LightBackgroundGradient = Brush.verticalGradient(listOf(Pearl, SoftIvory, Color(0xFFF4ECDA)))

    private val DarkCardGradient = Brush.linearGradient(listOf(Color(0xFF241D0F), Onyx))
    private val LightCardGradient = Brush.linearGradient(listOf(WarmWhite, Color(0xFFF8F0DD)))

    /** Full-screen background: deep black (dark) or soft pearl-to-ivory (light). */
    val BackgroundGradient: Brush
        get() = if (NumberOneThemeState.isDark) DarkBackgroundGradient else LightBackgroundGradient

    /** Hero cards such as the wallet balance. Put onSurface text on top, not a fixed color. */
    val CardGradient: Brush
        get() = if (NumberOneThemeState.isDark) DarkCardGradient else LightCardGradient

    /** Primary gold surfaces in both themes; put [InkOnGold] on top. */
    val GoldGradient = Brush.linearGradient(listOf(GoldLight, GoldMid, GoldDeep))

    // ==========================================
    // OLD NAVY / INDIGO NAMES, now mapped to the gold identity
    // ==========================================

    val NavyHeader = Obsidian
    val IndigoDeep = WarmBlack
    val IndigoRoyal = Bronze
    val ButtonPurple = Bronze
    val IndigoAccent = GoldMid
    val Gold = GoldMid
}
