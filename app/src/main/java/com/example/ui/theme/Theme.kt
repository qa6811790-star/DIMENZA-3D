package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val DimenzaDarkColorScheme = darkColorScheme(
    primary = DimenzaNeonCyan,
    onPrimary = DimenzaDeepNavy,
    primaryContainer = ForgeCyanTint,
    onPrimaryContainer = DimenzaNeonCyan,
    secondary = DimenzaViolet,
    onSecondary = IceWhite,
    secondaryContainer = BrandVioletTint,
    onSecondaryContainer = DimenzaMagenta,
    tertiary = DimenzaElectricBlue,
    onTertiary = IceWhite,
    tertiaryContainer = BrandBlueTint,
    onTertiaryContainer = DimenzaNeonCyan,
    error = CoralAlert,
    onError = IceWhite,
    errorContainer = CoralTint,
    onErrorContainer = CoralAlert,
    background = DimenzaDeepNavy,
    onBackground = IceWhite,
    surface = GraphiteSurface,
    onSurface = IceWhite,
    surfaceVariant = SteelSurface,
    onSurfaceVariant = SilverText,
    surfaceContainerLowest = DimenzaDeepNavy,
    surfaceContainerLow = GraphiteSurface,
    surfaceContainer = SteelSurface,
    surfaceContainerHigh = SlateContainer,
    surfaceContainerHighest = HairlineBorder,
    outline = HairlineBorder,
    outlineVariant = HairlineSubtle,
)

private val DimenzaShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(22.dp),
)

@Composable
fun PolyforgeScannerTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = DimenzaDarkColorScheme,
        typography = PolyforgeTypography,
        shapes = DimenzaShapes,
        content = content,
    )
}
