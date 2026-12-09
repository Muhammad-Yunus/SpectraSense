package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val SpectraSenseDarkColorScheme = darkColorScheme(
    primary = SoftPeach,
    onPrimary = CharcoalBg,
    primaryContainer = WarmPillSurface,
    onPrimaryContainer = SoftPeach,
    secondary = TerracottaAccent,
    onSecondary = CharcoalBg,
    secondaryContainer = ElevatedControl,
    onSecondaryContainer = LightPeach,
    tertiary = LiveGreen,
    background = CharcoalBg,
    onBackground = TextPrimary,
    surface = MutedSlateSurface,
    onSurface = TextPrimary,
    surfaceVariant = WarmPillSurface,
    onSurfaceVariant = TextSecondary,
    inverseSurface = MutedSlateSurface,
    inverseOnSurface = TextPrimary,
    inversePrimary = SoftPeach,
    outline = CardBorder,
    error = AlertCrimson,
    onError = TextPrimary
)

@Composable
fun SpectraSenseTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = SpectraSenseDarkColorScheme,
        typography = Typography,
        content = content
    )
}
