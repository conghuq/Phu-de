package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val CinemaDarkColorScheme = darkColorScheme(
    primary = AmberGold,
    onPrimary = ObsidianBlack,
    primaryContainer = AmberGoldSoft,
    onPrimaryContainer = AmberGoldLight,
    secondary = IceCyan,
    onSecondary = ObsidianBlack,
    secondaryContainer = IceCyanSoft,
    onSecondaryContainer = IceCyan,
    tertiary = EmeraldLive,
    onTertiary = ObsidianBlack,
    tertiaryContainer = EmeraldLiveSoft,
    onTertiaryContainer = EmeraldLive,
    background = ObsidianBlack,
    onBackground = IvoryText,
    surface = CinemaSurface,
    onSurface = IvoryText,
    surfaceVariant = CinemaSurfaceHigh,
    onSurfaceVariant = SlateMuted,
    surfaceContainerLow = CinemaSurface,
    surfaceContainer = CinemaSurfaceHigh,
    surfaceContainerHigh = CinemaSurfaceHighest,
    outline = SlateBorder,
    error = CoralError,
    onError = IvoryText,
    errorContainer = CoralErrorSoft,
    onErrorContainer = CoralError
)

private val CinemaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun PhuDeAiTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = CinemaDarkColorScheme,
        typography = AppTypography,
        shapes = CinemaShapes,
        content = content
    )
}
