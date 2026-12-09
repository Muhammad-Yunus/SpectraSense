package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val SpectraSenseDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = ObsidianBg,
    primaryContainer = PillSurface,
    onPrimaryContainer = ElectricCyan,
    secondary = AmberGold,
    onSecondary = ObsidianBg,
    tertiary = LiveGreen,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = TechSlateSurface,
    onSurface = TextPrimary,
    surfaceVariant = PillSurface,
    onSurfaceVariant = TextSecondary,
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
