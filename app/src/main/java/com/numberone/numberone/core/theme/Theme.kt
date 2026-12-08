package com.numberone.numberone.core.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

// Deep black surfaces, warm gold accents. Every role is set so no default purple can leak in.
private val NumberOneDarkColorScheme = darkColorScheme(
    primary = NumberOneColors.Champagne,
    onPrimary = NumberOneColors.InkOnGold,
    primaryContainer = NumberOneColors.SchemeDarkPrimaryContainer,
    onPrimaryContainer = NumberOneColors.GoldLight,
    inversePrimary = NumberOneColors.Bronze,
    secondary = NumberOneColors.GoldMid,
    onSecondary = NumberOneColors.InkOnGold,
    secondaryContainer = NumberOneColors.WarmBlack,
    onSecondaryContainer = NumberOneColors.GoldLight,
    tertiary = NumberOneColors.Emerald,
    onTertiary = NumberOneColors.Obsidian,
    tertiaryContainer = NumberOneColors.EmeraldContainer,
    onTertiaryContainer = NumberOneColors.OnEmeraldContainer,
    background = NumberOneColors.DarkBackground,
    onBackground = NumberOneColors.DarkText,
    surface = NumberOneColors.DarkSurface,
    onSurface = NumberOneColors.DarkText,
    surfaceVariant = NumberOneColors.DarkSurfaceHigh,
    onSurfaceVariant = NumberOneColors.DarkMutedText,
    surfaceTint = NumberOneColors.GoldDeep,
    inverseSurface = NumberOneColors.Ivory,
    inverseOnSurface = NumberOneColors.Obsidian,
    surfaceBright = NumberOneColors.DarkSurfaceHighest,
    surfaceDim = NumberOneColors.DarkBackground,
    surfaceContainerLowest = NumberOneColors.DarkBackground,
    surfaceContainerLow = NumberOneColors.DarkSurfaceLow,
    surfaceContainer = NumberOneColors.DarkSurface,
    surfaceContainerHigh = NumberOneColors.DarkSurfaceHigh,
    surfaceContainerHighest = NumberOneColors.DarkSurfaceHighest,
    outline = NumberOneColors.SchemeDarkOutline,
    outlineVariant = NumberOneColors.DarkBorder,
    error = NumberOneColors.DarkError,
    onError = NumberOneColors.Obsidian,
    errorContainer = NumberOneColors.ErrorContainer,
    onErrorContainer = NumberOneColors.OnErrorContainer
)

// Generous, soft radii for a premium feel
private val NumberOneShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun NumberOneTheme(
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = true, // kept for callers; the app is dark only
    isArabic: Boolean = true,
    content: @Composable () -> Unit
) {
    val layoutDirection = if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        MaterialTheme(
            colorScheme = NumberOneDarkColorScheme,
            typography = getNumberOneTypography(isArabic),
            shapes = NumberOneShapes,
            content = content
        )
    }
}
