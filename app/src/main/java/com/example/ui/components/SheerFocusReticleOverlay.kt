package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.FocusIndicatorState
import com.example.model.FocusReticlePhase
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme
import kotlin.math.roundToInt

/**
 * Minimal, restrained graphite/ivory/champagne focus reticle and AF/AE lock badge.
 * Never intercepts pointer events so tapping, pinching, and shutter capture stay unobstructed.
 */
@Composable
fun SheerFocusReticleOverlay(
  focusState: FocusIndicatorState,
  modifier: Modifier = Modifier,
) {
  val density = LocalDensity.current
  val reticleSizeDp = 56.dp
  val reticleSizePx = with(density) { reticleSizeDp.toPx() }

  val targetScale =
    when (focusState.phase) {
      FocusReticlePhase.FOCUSING -> 1.18f
      FocusReticlePhase.FOCUSED -> 0.96f
      FocusReticlePhase.LOCKED -> 0.92f
      FocusReticlePhase.FAILED -> 1.04f
      FocusReticlePhase.IDLE -> 1.2f
    }
  val scale by
    animateFloatAsState(
      targetValue = targetScale,
      animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
      label = "focus_reticle_scale",
    )

  val reticleColor =
    when (focusState.phase) {
      FocusReticlePhase.FOCUSING -> SheerColors.WarmIvory.copy(alpha = 0.9f)
      FocusReticlePhase.FOCUSED, FocusReticlePhase.LOCKED -> SheerColors.Champagne
      FocusReticlePhase.FAILED -> SheerColors.Slate.copy(alpha = 0.85f)
      FocusReticlePhase.IDLE -> SheerColors.WarmIvory.copy(alpha = 0f)
    }

  BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val widthPx = with(density) { maxWidth.toPx() }
    val heightPx = with(density) { maxHeight.toPx() }

    AnimatedVisibility(
      visible = focusState.isVisible,
      enter = fadeIn(tween(110)),
      exit = fadeOut(tween(240)),
      modifier =
        Modifier.offset {
          val rawX = (focusState.normalizedX * widthPx) - (reticleSizePx / 2f)
          val rawY = (focusState.normalizedY * heightPx) - (reticleSizePx / 2f)
          val maxOffsetX = (widthPx - reticleSizePx).coerceAtLeast(0f)
          val maxOffsetY = (heightPx - reticleSizePx).coerceAtLeast(0f)
          IntOffset(
            x = rawX.coerceIn(0f, maxOffsetX).roundToInt(),
            y = rawY.coerceIn(0f, maxOffsetY).roundToInt(),
          )
        },
    ) {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Canvas(
          modifier =
            Modifier
              .size(reticleSizeDp)
              .graphicsLayer {
                scaleX = scale
                scaleY = scale
              }
              .testTag("focus_reticle"),
        ) {
          val strokePx = if (focusState.phase == FocusReticlePhase.LOCKED) 2.dp.toPx() else 1.25.dp.toPx()
          val inset = strokePx / 2f
          drawRoundRect(
            color = reticleColor,
            topLeft = Offset(inset, inset),
            size = Size(size.width - strokePx, size.height - strokePx),
            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
            style = Stroke(width = strokePx),
          )
          // Subtle inner center ticks
          val tick = 5.dp.toPx()
          val cx = size.width / 2f
          val cy = size.height / 2f
          drawLine(reticleColor, Offset(cx, inset), Offset(cx, inset + tick), strokeWidth = strokePx)
          drawLine(
            reticleColor,
            Offset(cx, size.height - inset),
            Offset(cx, size.height - inset - tick),
            strokeWidth = strokePx,
          )
          drawLine(reticleColor, Offset(inset, cy), Offset(inset + tick, cy), strokeWidth = strokePx)
          drawLine(
            reticleColor,
            Offset(size.width - inset, cy),
            Offset(size.width - inset - tick, cy),
            strokeWidth = strokePx,
          )
          if (focusState.phase == FocusReticlePhase.LOCKED) {
            drawCircle(
              color = reticleColor,
              radius = 2.dp.toPx(),
              center = Offset(cx, cy),
            )
          }
        }

        if (focusState.isAfAeLocked || focusState.phase == FocusReticlePhase.FAILED) {
          Surface(
            shape = CircleShape,
            color = SheerColors.DeepGraphite.copy(alpha = 0.85f),
            border =
              BorderStroke(
                width = 0.75.dp,
                color =
                  if (focusState.isAfAeLocked) SheerColors.Champagne.copy(alpha = 0.75f)
                  else SheerColors.Slate.copy(alpha = 0.75f),
              ),
            modifier =
              Modifier.testTag(
                if (focusState.isAfAeLocked) "focus_lock_badge" else "focus_status_badge",
              ),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              if (focusState.isAfAeLocked) {
                Icon(
                  imageVector = Icons.Outlined.Lock,
                  contentDescription = null,
                  tint = SheerColors.Champagne,
                  modifier = Modifier.size(11.dp),
                )
              }
              Text(
                text =
                  if (focusState.isAfAeLocked) stringResource(R.string.focus_ae_af_locked)
                  else stringResource(R.string.focus_failed),
                style = SheerTheme.typography.metadata,
                color =
                  if (focusState.isAfAeLocked) SheerColors.Champagne
                  else SheerColors.WarmIvory.copy(alpha = 0.8f),
              )
            }
          }
        }
      }
    }
  }
}
