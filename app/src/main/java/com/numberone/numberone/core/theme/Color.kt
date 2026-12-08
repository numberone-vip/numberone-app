package com.numberone.numberone.core.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * Number One - Luxury Color System
 * Identity: Obsidian & Champagne Gold.
 * The app is dark only. Light* tokens stay because screens may still reference them.
 */
object NumberOneColors {

    // ==========================================
    // BRAND - OBSIDIAN & GOLD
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
    val Ivory = Color(0xFFEFE8D8)
    val Pearl = Color(0xFFFAF7F0)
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
    // LIGHT THEME
    // ==========================================

    val LightBackground = Pearl
    val LightSurface = Color(0xFFFFFFFF)
    val LightSurfaceLow = Color(0xFFFCFAF5)
    val LightSurfaceHigh = Color(0xFFF5F0E4)
    val LightSurfaceHighest = Color(0xFFEDE6D4)
    val LightBorder = Color(0xFFE2D9C4)
    val LightInk = Color(0xFF14120E)
    val LightPrimary = Bronze
    val LightMutedText = Color(0xFF6B655A)
    val LightError = Color(0xFFB3261E)
    val LightSuccess = EmeraldDeep

    // ==========================================
    // STATUS TONES (tuned for the black and gold identity)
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

    // Material 3 scheme roles
    val SchemeDarkPrimaryContainer = Color(0xFF2E2510)
    val SchemeDarkOutline = Color(0xFF807559)
    val SchemeLightPrimaryContainer = Color(0xFFF3E6C4)
    val SchemeLightOnPrimaryContainer = Color(0xFF3D2E0C)
    val SchemeLightSecondary = Color(0xFF6B5420)
    val SchemeLightSecondaryContainer = Color(0xFFF5ECD6)
    val SchemeLightOnSecondaryContainer = Color(0xFF2E2409)
    val SchemeLightOutline = Color(0xFFB9AE95)

    // Containers for success and error messages
    val EmeraldContainer = Color(0xFF12362A)
    val OnEmeraldContainer = Color(0xFFBDEBD7)
    val ErrorContainer = Color(0xFF3D1714)
    val OnErrorContainer = Color(0xFFFFD9D4)

    // ==========================================
    // GRADIENTS
    // ==========================================

    /** Full-screen background: deep black with a warm breath in the middle. */
    val BackgroundGradient = Brush.verticalGradient(listOf(Obsidian, Color(0xFF141008), Obsidian))
    /** Hero cards such as the wallet balance. */
    val CardGradient = Brush.linearGradient(listOf(Color(0xFF241D0F), Onyx))
    /** Primary gold surfaces; put [InkOnGold] on top. */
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
