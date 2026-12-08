package com.numberone.numberone.core.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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

// Royal Ivory: pearl/ivory page, warm-white cards, deep warm ink, antique-gold accents.
// Gold text and buttons use the deeper Bronze/RoyalGold tones so they stay readable on ivory.
private val NumberOneLightColorScheme = lightColorScheme(
    primary = NumberOneColors.Bronze,
    onPrimary = NumberOneColors.WarmWhite,
    primaryContainer = NumberOneColors.SchemeLightPrimaryContainer,
    onPrimaryContainer = NumberOneColors.SchemeLightOnPrimaryContainer,
    inversePrimary = NumberOneColors.Champagne,
    secondary = NumberOneColors.RoyalGold,
    onSecondary = NumberOneColors.WarmWhite,
    secondaryContainer = NumberOneColors.SchemeLightSecondaryContainer,
    onSecondaryContainer = NumberOneColors.SchemeLightOnSecondaryContainer,
    tertiary = NumberOneColors.EmeraldDeep,
    onTertiary = NumberOneColors.WarmWhite,
    tertiaryContainer = NumberOneColors.LightEmeraldContainer,
    onTertiaryContainer = NumberOneColors.LightOnEmeraldContainer,
    background = NumberOneColors.LightBackground,
    onBackground = NumberOneColors.LightInk,
    surface = NumberOneColors.LightSurface,
    onSurface = NumberOneColors.LightInk,
    surfaceVariant = NumberOneColors.LightSurfaceHigh,
    onSurfaceVariant = NumberOneColors.LightMutedText,
    surfaceTint = NumberOneColors.GoldMid,
    inverseSurface = NumberOneColors.SchemeLightInverseSurface,
    inverseOnSurface = NumberOneColors.SchemeLightInverseOnSurface,
    surfaceBright = NumberOneColors.LightSurface,
    surfaceDim = NumberOneColors.LightSurfaceHighest,
    surfaceContainerLowest = NumberOneColors.WarmWhite,
    surfaceContainerLow = NumberOneColors.LightSurfaceLow,
    surfaceContainer = NumberOneColors.LightSurface,
    surfaceContainerHigh = NumberOneColors.LightSurfaceHigh,
    surfaceContainerHighest = NumberOneColors.LightSurfaceHighest,
    outline = NumberOneColors.SchemeLightOutline,
    outlineVariant = NumberOneColors.LightBorder,
    error = NumberOneColors.LightError,
    onError = NumberOneColors.WarmWhite,
    errorContainer = NumberOneColors.LightErrorContainer,
    onErrorContainer = NumberOneColors.LightOnErrorContainer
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
    darkTheme: Boolean = true,
    isArabic: Boolean = true,
    content: @Composable () -> Unit
) {
    // Set before the content composes so shared gradients match this frame's scheme (no flash).
    if (NumberOneThemeState.isDark != darkTheme) NumberOneThemeState.isDark = darkTheme

    val colorScheme = if (darkTheme) NumberOneDarkColorScheme else NumberOneLightColorScheme
    val layoutDirection = if (isArabic) LayoutDirection.Rtl else LayoutDirection.Ltr

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = getNumberOneTypography(isArabic),
            shapes = NumberOneShapes,
            content = content
        )
    }
}
