package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Centralized SHEER color tokens.
 * No arbitrary colors or gradients outside these tokens.
 */
object SheerColors {
  val PrimaryGraphite = Color(0xFF202226)
  val DeepGraphite = Color(0xFF161719)
  val WarmIvory = Color(0xFFF2EDE2)
  val IvoryShade = Color(0xFFD9D3C8)
  val Slate = Color(0xFF34373D)
  val MutedGrey = Color(0xFF85847F)
  val Champagne = Color(0xFFB8AA96)

  val Success = Color(0xFF78A88A)
  val Warning = Color(0xFFD4A46F)
  val Error = Color(0xFFCF7772)
}

@Immutable
data class SheerPalette(
  val background: Color,
  val surface: Color,
  val surfaceElevated: Color,
  val surfaceMuted: Color,
  val onSurface: Color,
  val onSurfaceSecondary: Color,
  val accent: Color,
  val onAccent: Color,
  val border: Color,
  val success: Color,
  val warning: Color,
  val error: Color,
  val isIvorySurface: Boolean,
)

val SheerGraphitePalette =
  SheerPalette(
    background = SheerColors.DeepGraphite,
    surface = SheerColors.PrimaryGraphite,
    surfaceElevated = SheerColors.Slate,
    surfaceMuted = SheerColors.Slate.copy(alpha = 0.6f),
    onSurface = SheerColors.WarmIvory,
    onSurfaceSecondary = SheerColors.MutedGrey,
    accent = SheerColors.Champagne,
    onAccent = SheerColors.DeepGraphite,
    border = SheerColors.Slate,
    success = SheerColors.Success,
    warning = SheerColors.Warning,
    error = SheerColors.Error,
    isIvorySurface = false,
  )

val SheerIvoryPalette =
  SheerPalette(
    background = SheerColors.WarmIvory,
    surface = SheerColors.WarmIvory,
    surfaceElevated = SheerColors.IvoryShade,
    surfaceMuted = SheerColors.IvoryShade.copy(alpha = 0.7f),
    onSurface = SheerColors.DeepGraphite,
    onSurfaceSecondary = SheerColors.MutedGrey,
    accent = SheerColors.Champagne,
    onAccent = SheerColors.DeepGraphite,
    border = SheerColors.IvoryShade,
    success = SheerColors.Success,
    warning = SheerColors.Warning,
    error = SheerColors.Error,
    isIvorySurface = true,
  )

val SheerDarkColorScheme: ColorScheme =
  darkColorScheme(
    primary = SheerColors.WarmIvory,
    onPrimary = SheerColors.DeepGraphite,
    primaryContainer = SheerColors.Slate,
    onPrimaryContainer = SheerColors.WarmIvory,
    secondary = SheerColors.Champagne,
    onSecondary = SheerColors.DeepGraphite,
    secondaryContainer = SheerColors.PrimaryGraphite,
    onSecondaryContainer = SheerColors.Champagne,
    tertiary = SheerColors.IvoryShade,
    onTertiary = SheerColors.DeepGraphite,
    background = SheerColors.DeepGraphite,
    onBackground = SheerColors.WarmIvory,
    surface = SheerColors.PrimaryGraphite,
    onSurface = SheerColors.WarmIvory,
    surfaceVariant = SheerColors.Slate,
    onSurfaceVariant = SheerColors.MutedGrey,
    outline = SheerColors.Slate,
    outlineVariant = SheerColors.MutedGrey.copy(alpha = 0.35f),
    error = SheerColors.Error,
    onError = SheerColors.DeepGraphite,
  )

val SheerIvoryColorScheme: ColorScheme =
  lightColorScheme(
    primary = SheerColors.DeepGraphite,
    onPrimary = SheerColors.WarmIvory,
    primaryContainer = SheerColors.IvoryShade,
    onPrimaryContainer = SheerColors.DeepGraphite,
    secondary = SheerColors.Champagne,
    onSecondary = SheerColors.DeepGraphite,
    secondaryContainer = SheerColors.IvoryShade,
    onSecondaryContainer = SheerColors.DeepGraphite,
    tertiary = SheerColors.PrimaryGraphite,
    onTertiary = SheerColors.WarmIvory,
    background = SheerColors.WarmIvory,
    onBackground = SheerColors.DeepGraphite,
    surface = SheerColors.WarmIvory,
    onSurface = SheerColors.DeepGraphite,
    surfaceVariant = SheerColors.IvoryShade,
    onSurfaceVariant = SheerColors.MutedGrey,
    outline = SheerColors.IvoryShade,
    outlineVariant = SheerColors.MutedGrey.copy(alpha = 0.35f),
    error = SheerColors.Error,
    onError = SheerColors.WarmIvory,
  )

val LocalSheerPalette = staticCompositionLocalOf { SheerGraphitePalette }
