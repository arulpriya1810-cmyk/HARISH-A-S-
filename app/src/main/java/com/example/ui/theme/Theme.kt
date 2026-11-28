package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightLumenColorScheme = lightColorScheme(
    primary = TerracottaPrimary,
    onPrimary = PurePaper,
    primaryContainer = TerracottaContainer,
    onPrimaryContainer = OnTerracottaContainer,
    secondary = SageSecondary,
    onSecondary = PurePaper,
    secondaryContainer = SageContainer,
    onSecondaryContainer = OnSageContainer,
    tertiary = WarmAmberTertiary,
    onTertiary = PurePaper,
    tertiaryContainer = WarmAmberContainer,
    onTertiaryContainer = OnWarmAmberContainer,
    background = AlabasterBg,
    onBackground = DeepSlateInk,
    surface = AlabasterBg,
    onSurface = DeepSlateInk,
    surfaceVariant = LinenSurface,
    onSurfaceVariant = MutedStoneInk,
    surfaceContainerLowest = PurePaper,
    surfaceContainerLow = LinenSurface,
    surfaceContainer = LinenSurface,
    surfaceContainerHigh = LinenContainerHigh,
    surfaceContainerHighest = LinenContainerHigh,
    outline = MutedStoneInk,
    outlineVariant = HairlineStone,
    error = ErrorLight,
    onError = Color.White,
    errorContainer = ErrorContainerLight,
    onErrorContainer = OnErrorContainerLight
)

private val DarkLumenColorScheme = darkColorScheme(
    primary = ApricotTerracottaDark,
    onPrimary = OnTerracottaDark,
    primaryContainer = TerracottaContainerDark,
    onPrimaryContainer = OnTerracottaContainerDark,
    secondary = SoftSageDark,
    onSecondary = OnSageDark,
    secondaryContainer = SageContainerDark,
    onSecondaryContainer = OnSageContainerDark,
    tertiary = WarmGoldDark,
    onTertiary = OnWarmGoldContainerDark,
    tertiaryContainer = WarmGoldContainerDark,
    onTertiaryContainer = OnWarmGoldContainerDark,
    background = ObsidianBg,
    onBackground = ParchmentInk,
    surface = ObsidianBg,
    onSurface = ParchmentInk,
    surfaceVariant = CharcoalSurface,
    onSurfaceVariant = WarmAshInk,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = CharcoalSurface,
    surfaceContainer = CharcoalElevated,
    surfaceContainerHigh = CharcoalContainerHigh,
    surfaceContainerHighest = CharcoalContainerHigh,
    outline = WarmAshInk,
    outlineVariant = HairlineCharcoal,
    error = ErrorDark,
    onError = Color(0xFF690005),
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark
)

val LumenShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun LumenTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkLumenColorScheme else LightLumenColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = LumenTypography,
        shapes = LumenShapes,
        content = content
    )
}
