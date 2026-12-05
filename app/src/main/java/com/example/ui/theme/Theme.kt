package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val VnixDarkColorScheme = darkColorScheme(
    primary = VnixPrimary,
    onPrimary = VnixOnPrimary,
    primaryContainer = VnixPrimaryContainer,
    onPrimaryContainer = VnixText,
    secondary = VnixCyan,
    onSecondary = VnixOnCyan,
    secondaryContainer = VnixCyanContainer,
    onSecondaryContainer = VnixText,
    tertiary = VnixEmerald,
    onTertiary = VnixBg,
    background = VnixBg,
    onBackground = VnixText,
    surface = VnixSurface,
    onSurface = VnixText,
    surfaceVariant = VnixCard,
    onSurfaceVariant = VnixMuted,
    surfaceContainerLow = VnixSurface,
    surfaceContainer = VnixCard,
    surfaceContainerHigh = VnixCardSoft,
    outline = VnixBorder,
    outlineVariant = VnixBorder,
    error = VnixCoral,
    onError = VnixOnPrimary,
    errorContainer = VnixCoralContainer,
    onErrorContainer = VnixText
)

val VnixShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun VnixClipadorTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = VnixDarkColorScheme,
        typography = AppTypography,
        shapes = VnixShapes,
        content = content
    )
}
