package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R

val ManropeFontFamily =
  FontFamily(
    Font(R.font.manrope, FontWeight.Normal),
    Font(R.font.manrope, FontWeight.Medium),
    Font(R.font.manrope, FontWeight.SemiBold),
  )

@Immutable
data class SheerTypographyTokens(
  val display: TextStyle,
  val headline: TextStyle,
  val title: TextStyle,
  val body: TextStyle,
  val label: TextStyle,
  val metadata: TextStyle,
  val wordmark: TextStyle,
)

val SheerTypography =
  SheerTypographyTokens(
    display =
      TextStyle(
        fontFamily = ManropeFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp,
      ),
    headline =
      TextStyle(
        fontFamily = ManropeFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.25).sp,
      ),
    title =
      TextStyle(
        fontFamily = ManropeFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = 0.sp,
      ),
    body =
      TextStyle(
        fontFamily = ManropeFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.15.sp,
      ),
    label =
      TextStyle(
        fontFamily = ManropeFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp,
      ),
    metadata =
      TextStyle(
        fontFamily = ManropeFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.8.sp,
        fontFeatureSettings = "tnum",
      ),
    wordmark =
      TextStyle(
        fontFamily = ManropeFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = 5.sp,
      ),
  )

val SheerMaterialTypography =
  Typography(
    displayMedium = SheerTypography.display,
    displaySmall = SheerTypography.display,
    headlineMedium = SheerTypography.headline,
    headlineSmall = SheerTypography.headline,
    titleLarge = SheerTypography.title,
    titleMedium = SheerTypography.title,
    bodyLarge = SheerTypography.body,
    bodyMedium = SheerTypography.body,
    labelLarge = SheerTypography.label,
    labelMedium = SheerTypography.label,
    labelSmall = SheerTypography.metadata,
  )

val LocalSheerTypography = staticCompositionLocalOf { SheerTypography }
