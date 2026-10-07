package com.app.dectectarllamadas.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

// No dynamic color: the directory world is fixed, and the traffic light must be the only saturated hue.
private val LightColorScheme = lightColorScheme(
    primary = Ink, onPrimary = Paper,
    primaryContainer = Ink, onPrimaryContainer = Paper,
    inversePrimary = Paper,
    secondary = Ink, onSecondary = Paper,
    secondaryContainer = PaperShade, onSecondaryContainer = Ink,
    tertiary = Ink, onTertiary = Paper,
    tertiaryContainer = PaperShade, onTertiaryContainer = Ink,
    background = Paper, onBackground = Ink,
    surface = Paper, onSurface = Ink,
    surfaceVariant = PaperShade, onSurfaceVariant = InkMuted,
    surfaceTint = Paper,
    inverseSurface = Ink, inverseOnSurface = Paper,
    // Errors stay ink: they are carried by wording and an icon, not by a second accent color.
    error = Ink, onError = Paper, errorContainer = PaperShade, onErrorContainer = Ink,
    outline = Ink, outlineVariant = Ink.copy(alpha = 0.16f),
    scrim = Ink,
    surfaceBright = Paper, surfaceDim = PaperShade,
    surfaceContainerLowest = Paper, surfaceContainerLow = Paper, surfaceContainer = Paper,
    surfaceContainerHigh = Paper, surfaceContainerHighest = PaperShade,
)

private val DarkColorScheme = darkColorScheme(
    primary = NegativeInk, onPrimary = NegativeGround,
    primaryContainer = NegativeInk, onPrimaryContainer = NegativeGround,
    inversePrimary = NegativeGround,
    secondary = NegativeInk, onSecondary = NegativeGround,
    secondaryContainer = NegativeShade, onSecondaryContainer = NegativeInk,
    tertiary = NegativeInk, onTertiary = NegativeGround,
    tertiaryContainer = NegativeShade, onTertiaryContainer = NegativeInk,
    background = NegativeGround, onBackground = NegativeInk,
    surface = NegativeGround, onSurface = NegativeInk,
    surfaceVariant = NegativeShade, onSurfaceVariant = NegativeMuted,
    surfaceTint = NegativeGround,
    inverseSurface = NegativeInk, inverseOnSurface = NegativeGround,
    error = NegativeInk, onError = NegativeGround, errorContainer = NegativeShade, onErrorContainer = NegativeInk,
    outline = NegativeInk, outlineVariant = NegativeInk.copy(alpha = 0.18f),
    scrim = NegativeGround,
    surfaceBright = NegativeShade, surfaceDim = NegativeGround,
    surfaceContainerLowest = NegativeGround, surfaceContainerLow = NegativeGround, surfaceContainer = NegativeGround,
    surfaceContainerHigh = NegativeShade, surfaceContainerHighest = NegativeShade,
)

private val DirectoryShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(2.dp),
    medium = RoundedCornerShape(4.dp),
    large = RoundedCornerShape(4.dp),
    extraLarge = RoundedCornerShape(4.dp),
)

@Composable
fun DectectarLlamadasTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = Typography,
        shapes = DirectoryShapes,
        content = content,
    )
}
