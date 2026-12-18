package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.ManropeFontFamily
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme

/**
 * Spaced typographic wordmark: S H E E R
 */
@Composable
fun SheerWordmark(
  modifier: Modifier = Modifier,
  showTagline: Boolean = false,
  color: Color = SheerTheme.palette.onSurface,
) {
  Column(
    modifier = modifier.semantics(mergeDescendants = true) {}.testTag("sheer_wordmark"),
    horizontalAlignment = Alignment.Start,
  ) {
    Text(
      text = stringResource(R.string.brand_wordmark),
      style = SheerTheme.typography.wordmark,
      color = color,
    )
    if (showTagline) {
      Text(
        text = stringResource(R.string.brand_tagline),
        style = SheerTheme.typography.label,
        color = SheerTheme.palette.onSurfaceSecondary,
      )
    }
  }
}

/**
 * SH. brand monogram icon.
 */
@Composable
fun SheerMonogramIcon(
  modifier: Modifier = Modifier,
  size: Dp = 40.dp,
  containerColor: Color = SheerColors.DeepGraphite,
  textColor: Color = SheerColors.WarmIvory,
  dotColor: Color = SheerColors.Champagne,
) {
  val fontSize = (size.value * 0.38f).sp
  Box(
    modifier =
      modifier
        .size(size)
        .clip(SheerTheme.radius.mediumShape)
        .background(containerColor)
        .border(1.dp, SheerColors.Slate, SheerTheme.radius.mediumShape)
        .testTag("sheer_monogram_icon"),
    contentAlignment = Alignment.Center,
  ) {
    Row(
      verticalAlignment = Alignment.Bottom,
      horizontalArrangement = Arrangement.Center,
    ) {
      Text(
        text = "SH",
        fontFamily = ManropeFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = fontSize,
        letterSpacing = (-0.5).sp,
        color = textColor,
      )
      Text(
        text = ".",
        fontFamily = ManropeFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = fontSize,
        color = dotColor,
      )
    }
  }
}
