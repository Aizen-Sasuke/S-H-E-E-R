package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable

object SheerTheme {
  val palette: SheerPalette
    @Composable @ReadOnlyComposable get() = LocalSheerPalette.current

  val typography: SheerTypographyTokens
    @Composable @ReadOnlyComposable get() = LocalSheerTypography.current

  val spacing: SheerSpacingTokens
    @Composable @ReadOnlyComposable get() = LocalSheerSpacing.current

  val radius: SheerRadiusTokens
    @Composable @ReadOnlyComposable get() = LocalSheerRadius.current
}

@Composable
fun SheerTheme(
  ivorySurface: Boolean = false,
  content: @Composable () -> Unit,
) {
  val palette = if (ivorySurface) SheerIvoryPalette else SheerGraphitePalette
  val colorScheme = if (ivorySurface) SheerIvoryColorScheme else SheerDarkColorScheme

  CompositionLocalProvider(
    LocalSheerPalette provides palette,
    LocalSheerTypography provides SheerTypography,
    LocalSheerSpacing provides SheerSpacing,
    LocalSheerRadius provides SheerRadius,
  ) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = SheerMaterialTypography,
      shapes = SheerShapes,
      content = content,
    )
  }
}
