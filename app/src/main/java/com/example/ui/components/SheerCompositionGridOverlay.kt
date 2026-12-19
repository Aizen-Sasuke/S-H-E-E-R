package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.CompositionGridGeometry
import com.example.model.CompositionGridMode
import com.example.model.GoldenSpiralOrientation
import com.example.ui.theme.SheerColors

/**
 * Pure non-interactive viewfinder composition guide overlay.
 * Consumes [CompositionGridGeometry] so lines align accurately across 4:3, 1:1, and 16:9 frames.
 * Never attaches pointer or click modifiers and is never drawn into captured photos.
 */
@Composable
fun SheerCompositionGridOverlay(
  mode: CompositionGridMode,
  modifier: Modifier = Modifier,
  goldenSpiralOrientation: GoldenSpiralOrientation = GoldenSpiralOrientation.BOTTOM_RIGHT,
) {
  if (mode == CompositionGridMode.OFF) return

  Canvas(
    modifier = modifier.testTag("composition_grid_overlay_${mode.key}"),
  ) {
    val primaryColor = SheerColors.WarmIvory.copy(alpha = 0.28f)
    val secondaryColor = SheerColors.WarmIvory.copy(alpha = 0.16f)
    val primaryStroke = 0.85.dp.toPx()
    val secondaryStroke = 0.65.dp.toPx()

    if (mode == CompositionGridMode.GOLDEN_SPIRAL) {
      val spec = CompositionGridGeometry.goldenSpiral(orientation = goldenSpiralOrientation)
      spec.dividerSegments.forEach { segment ->
        drawLine(
          color = secondaryColor,
          start = Offset(segment.start.x * size.width, segment.start.y * size.height),
          end = Offset(segment.end.x * size.width, segment.end.y * size.height),
          strokeWidth = secondaryStroke,
          cap = StrokeCap.Round,
        )
      }
      if (spec.arcPoints.size >= 2) {
        val path = Path().apply {
          val first = spec.arcPoints.first()
          moveTo(first.x * size.width, first.y * size.height)
          for (i in 1 until spec.arcPoints.size) {
            val pt = spec.arcPoints[i]
            lineTo(pt.x * size.width, pt.y * size.height)
          }
        }
        drawPath(
          path = path,
          color = primaryColor,
          style = Stroke(width = primaryStroke * 1.25f, cap = StrokeCap.Round),
        )
      }
      drawCircle(
        color = SheerColors.Champagne.copy(alpha = 0.42f),
        radius = 2.5.dp.toPx(),
        center = Offset(spec.focalPoint.x * size.width, spec.focalPoint.y * size.height),
      )
    } else {
      val segments = CompositionGridGeometry.gridSegments(mode)
      segments.forEach { segment ->
        drawLine(
          color = primaryColor,
          start = Offset(segment.start.x * size.width, segment.start.y * size.height),
          end = Offset(segment.end.x * size.width, segment.end.y * size.height),
          strokeWidth = primaryStroke,
          cap = StrokeCap.Round,
        )
      }
      if (mode == CompositionGridMode.CENTER_CROSS) {
        drawCircle(
          color = SheerColors.Champagne.copy(alpha = 0.35f),
          radius = 3.dp.toPx(),
          center = Offset(size.width * 0.5f, size.height * 0.5f),
          style = Stroke(width = primaryStroke),
        )
      }
    }
  }
}
