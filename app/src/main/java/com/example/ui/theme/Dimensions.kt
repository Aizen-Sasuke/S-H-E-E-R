package com.example.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 4dp-based spacing system: 4, 8, 12, 16, 24, 32, 40dp.
 * Default screen horizontal padding: 20dp.
 */
@Immutable
data class SheerSpacingTokens(
  val dp4: Dp = 4.dp,
  val dp8: Dp = 8.dp,
  val dp12: Dp = 12.dp,
  val dp16: Dp = 16.dp,
  val screenHorizontal: Dp = 20.dp,
  val dp24: Dp = 24.dp,
  val dp32: Dp = 32.dp,
  val dp40: Dp = 40.dp,
  val minTouchTarget: Dp = 48.dp,
)

/**
 * Corner radii: 6dp, 12dp, 20dp, and circular.
 */
@Immutable
data class SheerRadiusTokens(
  val small: Dp = 6.dp,
  val medium: Dp = 12.dp,
  val large: Dp = 20.dp,
  val smallShape: RoundedCornerShape = RoundedCornerShape(6.dp),
  val mediumShape: RoundedCornerShape = RoundedCornerShape(12.dp),
  val largeShape: RoundedCornerShape = RoundedCornerShape(20.dp),
  val circleShape: RoundedCornerShape = CircleShape,
)

val SheerSpacing = SheerSpacingTokens()
val SheerRadius = SheerRadiusTokens()

val SheerShapes =
  Shapes(
    extraSmall = SheerRadius.smallShape,
    small = SheerRadius.smallShape,
    medium = SheerRadius.mediumShape,
    large = SheerRadius.largeShape,
    extraLarge = SheerRadius.largeShape,
  )

val LocalSheerSpacing = staticCompositionLocalOf { SheerSpacing }
val LocalSheerRadius = staticCompositionLocalOf { SheerRadius }
