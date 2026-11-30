package com.numberone.numberone.core.theme

import androidx.compose.ui.graphics.Color

/**
 * Number One - Luxury Color System
 * Identity: Obsidian & Champagne Gold.
 * Dark theme: obsidian surfaces with champagne accents.
 * Light theme: warm ivory surfaces with bronze accents.
 */
object NumberOneColors {

    // ==========================================
    // BRAND - OBSIDIAN & GOLD
    // ==========================================

    val Obsidian = Color(0xFF0A0A0C)
    val WarmBlack = Color(0xFF14110A)
    val Onyx = Color(0xFF141418)
    val Graphite = Color(0xFF1A1A20)
    val Champagne = Color(0xFFE8CD8A)
    val GoldLight = Color(0xFFF3DFA2)
    val GoldMid = Color(0xFFD9B26A)
    val GoldDeep = Color(0xFFB8903F)
    val Bronze = Color(0xFF9A7324)
    val Ivory = Color(0xFFF6F1E7)
    val Pearl = Color(0xFFFAF7F0)
    val Emerald = Color(0xFF5BBF9A)
    val EmeraldDeep = Color(0xFF1E7A5C)

    // ==========================================
    // DARK THEME
    // ==========================================

    val DarkBackground = Obsidian
    val DarkSurface = Onyx
    val DarkSurfaceLow = Color(0xFF0F0F13)
    val DarkSurfaceHigh = Graphite
    val DarkSurfaceHighest = Color(0xFF24242B)
    val DarkBorder = Color(0xFF2A2822)
    val DarkText = Ivory
    val DarkMutedText = Color(0xFF9A958A)
    val DarkError = Color(0xFFE57373)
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
    // STATUS TONES (same values as before; now named tokens)
    // ==========================================

    val SuccessOnDark = Color(0xFF34D399)
    val SuccessOnLight = Color(0xFF047857)
    val WarningOnDark = Color(0xFFFBBF24)
    val WarningOnLight = Color(0xFFB45309)
    val DangerOnDark = Color(0xFFF87171)
    val DangerOnLight = Color(0xFFB91C1C)
    val InkOnGold = Color(0xFF1F190C)

    // Service brand badge (VIP / WA / TG tags in checkout), same values as before
    val ServiceBadgeGold = Color(0xFFD4AF37)
    val ServiceBadgeInk = Color(0xFF171510)

    // Material 3 scheme roles (same values as before)
    val SchemeDarkPrimaryContainer = Color(0xFF2B2310)
    val SchemeDarkOutline = Color(0xFF4A4740)
    val SchemeLightPrimaryContainer = Color(0xFFF3E6C4)
    val SchemeLightOnPrimaryContainer = Color(0xFF3D2E0C)
    val SchemeLightSecondary = Color(0xFF6B5420)
    val SchemeLightSecondaryContainer = Color(0xFFF5ECD6)
    val SchemeLightOnSecondaryContainer = Color(0xFF2E2409)
    val SchemeLightOutline = Color(0xFFB9AE95)
}
