package com.example.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Official DIMENZA 3D / NEXORA Labs Brand Palette
val DimenzaDeepNavy = Color(0xFF080B1C)
val DimenzaElectricBlue = Color(0xFF1677FF)
val DimenzaNeonCyan = Color(0xFF42D9FF)
val DimenzaViolet = Color(0xFF774DFF)
val DimenzaMagenta = Color(0xFFE65BCE)

// Core Surfaces derived from Deep Navy #080B1C
val ObsidianBg = DimenzaDeepNavy
val GraphiteSurface = Color(0xFF0F142B)
val SteelSurface = Color(0xFF161D3A)
val SlateContainer = Color(0xFF1E274B)
val HairlineBorder = Color(0xFF28345F)
val HairlineSubtle = Color(0xFF1B2344)

// Brand Accents (keeping legacy token names mapped cleanly for full compatibility)
val ForgeCyan = DimenzaNeonCyan
val ForgeCyanMuted = Color(0xFF1A84A8)
val ForgeCyanTint = Color(0xFF0E2942)
val ForgeCyanOnDark = Color(0xFF051324)

val BrandBlueTint = Color(0xFF0D234D)
val BrandVioletTint = Color(0xFF21174A)
val BrandMagentaTint = Color(0xFF331538)

val MoltenAmber = Color(0xFFF59E0B)
val MoltenAmberTint = Color(0xFF2E220D)

val EmeraldVerified = Color(0xFF10B981)
val EmeraldTint = Color(0xFF0B2A22)

val CoralAlert = Color(0xFFEF4444)
val CoralTint = Color(0xFF311419)

val IceWhite = Color(0xFFF2F6FF)
val SilverText = Color(0xFFB5C2DC)
val MutedSteel = Color(0xFF7D8CAE)

// Official Multi-Stop Brand Gradients
val DimenzaBrandGradient = Brush.linearGradient(
    colors = listOf(DimenzaElectricBlue, DimenzaNeonCyan, DimenzaViolet, DimenzaMagenta),
)

val DimenzaAccentBarGradient = Brush.horizontalGradient(
    colors = listOf(DimenzaElectricBlue, DimenzaNeonCyan, DimenzaViolet, DimenzaMagenta),
)
