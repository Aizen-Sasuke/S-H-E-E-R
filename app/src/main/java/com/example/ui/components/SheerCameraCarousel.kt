package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.CameraPreset
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme

/**
 * Tactile horizontal camera profile carousel inspired by early-2000s compact digital cameras.
 *
 * Uses Compose Foundation's LazyRow with center snap fling behavior and selectableGroup
 * semantics (informed conceptually by Apache-2.0 camera-mode carousel patterns without
 * importing external dependencies or copying third-party source code).
 */
@Composable
fun SheerCameraCarousel(
  presets: List<CameraPreset>,
  selectedPresetId: String,
  onPresetSelected: (CameraPreset) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  if (presets.isEmpty()) return

  val listState = rememberLazyListState()
  val snapBehavior =
    rememberSnapFlingBehavior(
      lazyListState = listState,
      snapPosition = SnapPosition.Center,
    )
  val selectedIndex =
    remember(presets, selectedPresetId) {
      presets.indexOfFirst { it.id == selectedPresetId }.coerceAtLeast(0)
    }

  LaunchedEffect(selectedIndex, presets.size) {
    if (selectedIndex in presets.indices) {
      val visible = listState.layoutInfo.visibleItemsInfo
      val isAlreadyFullyVisible =
        visible.any { item ->
          item.index == selectedIndex &&
            item.offset >= listState.layoutInfo.viewportStartOffset &&
            item.offset + item.size <= listState.layoutInfo.viewportEndOffset
        }
      if (!isAlreadyFullyVisible && visible.isNotEmpty()) {
        listState.animateScrollToItem(selectedIndex)
      }
    }
  }

  BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
    // Size cards adaptively so narrow phones remain comfortably scrollable without clipping,
    // while standard and wider screens show the full collection with clean visual balance.
    val spacing = SheerTheme.spacing.dp8
    val availableWidth = maxWidth
    val cardWidth =
      remember(availableWidth, presets.size) {
        val candidate = ((availableWidth - 24.dp - spacing * (presets.size - 1)) / presets.size)
        candidate.coerceIn(76.dp, 108.dp)
      }

    LazyRow(
      state = listState,
      flingBehavior = snapBehavior,
      contentPadding = PaddingValues(horizontal = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(spacing),
      verticalAlignment = Alignment.CenterVertically,
      modifier =
        Modifier
          .fillMaxWidth()
          .selectableGroup()
          .testTag("preset_selector"),
    ) {
      itemsIndexed(
        items = presets,
        key = { _, preset -> preset.id },
      ) { _, preset ->
        val isSelected = preset.id == selectedPresetId
        SheerCameraCarouselItem(
          preset = preset,
          isSelected = isSelected,
          enabled = enabled,
          onClick = { onPresetSelected(preset) },
          modifier = Modifier.width(cardWidth),
        )
      }
    }
  }
}

@Composable
private fun SheerCameraCarouselItem(
  preset: CameraPreset,
  isSelected: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()

  val scale by animateFloatAsState(
    targetValue =
      when {
        isPressed && enabled -> 0.94f
        isSelected -> 1.0f
        else -> 0.95f
      },
    animationSpec = tween(durationMillis = 150),
    label = "carousel_item_scale",
  )

  val containerColor by animateColorAsState(
    targetValue =
      when {
        !enabled -> SheerColors.DeepGraphite.copy(alpha = 0.65f)
        isSelected -> SheerColors.PrimaryGraphite
        isPressed -> SheerColors.PrimaryGraphite.copy(alpha = 0.85f)
        else -> SheerColors.DeepGraphite
      },
    animationSpec = tween(durationMillis = 150),
    label = "carousel_item_bg",
  )

  val borderColor by animateColorAsState(
    targetValue =
      when {
        !enabled -> SheerColors.Slate.copy(alpha = 0.35f)
        isSelected -> SheerColors.Champagne
        else -> SheerColors.Slate.copy(alpha = 0.72f)
      },
    animationSpec = tween(durationMillis = 150),
    label = "carousel_item_border",
  )

  val toneCaption =
    when (preset.id) {
      "sh_02" -> "Mono"
      else -> preset.toneLabel
    }

  val cdPresetText =
    if (preset.code.equals(preset.name, ignoreCase = true)) {
      "${preset.name}, ${preset.subtitle}"
    } else {
      "${preset.code} ${preset.name}, ${preset.subtitle}"
    }
  val cdPreset = stringResource(R.string.cd_preset_item, cdPresetText)

  Surface(
    onClick = onClick,
    enabled = enabled,
    interactionSource = interactionSource,
    shape = SheerTheme.radius.smallShape,
    color = containerColor,
    border =
      BorderStroke(
        width = if (isSelected) 1.2.dp else 0.75.dp,
        color = borderColor,
      ),
    modifier =
      modifier
        .minimumInteractiveComponentSize()
        .scale(scale)
        .alpha(if (enabled) 1f else 0.5f)
        .semantics(mergeDescendants = true) {
          this.contentDescription = cdPreset
          this.selected = isSelected
          this.role = Role.RadioButton
        }
        .testTag("preset_chip_${preset.id}"),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 6.dp, vertical = 7.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Box(
        modifier =
          Modifier
            .fillMaxWidth()
            .height(34.dp),
        contentAlignment = Alignment.Center,
      ) {
        CompactCameraGlyph(
          presetId = preset.id,
          isSelected = isSelected,
          modifier = Modifier.size(width = 50.dp, height = 32.dp),
        )
      }

      Spacer(modifier = Modifier.height(4.dp))

      Text(
        text = preset.name,
        style = SheerTheme.typography.label,
        color = if (isSelected) SheerColors.WarmIvory else SheerColors.IvoryShade.copy(alpha = 0.76f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )

      Text(
        text = toneCaption,
        style = SheerTheme.typography.metadata,
        color = if (isSelected) SheerColors.Champagne else SheerColors.MutedGrey,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )

      Spacer(modifier = Modifier.height(3.dp))

      Box(
        modifier =
          Modifier
            .size(width = if (isSelected) 12.dp else 4.dp, height = 2.dp)
            .clip(CircleShape)
            .background(
              if (isSelected) SheerColors.Champagne else Color.Transparent,
            ),
      )
    }
  }
}

/**
 * Original minimal compact-camera silhouettes drawn strictly with SHEER palette tokens.
 * No third-party logos, trademarks, or external image assets.
 */
@Composable
private fun CompactCameraGlyph(
  presetId: String,
  isSelected: Boolean,
  modifier: Modifier = Modifier,
) {
  Canvas(modifier = modifier) {
    val w = size.width
    val h = size.height
    val strokeW = 1.dp.toPx()

    when (presetId) {
      "june" -> drawJuneCompact(w, h, strokeW, isSelected)
      "mabel" -> drawMabelSnapshot(w, h, strokeW, isSelected)
      "frankie" -> drawFrankieLowLight(w, h, strokeW, isSelected)
      "sh_02" -> drawMonoRangefinder(w, h, strokeW, isSelected)
      else -> drawJuneCompact(w, h, strokeW, isSelected)
    }
  }
}

private fun DrawScope.drawJuneCompact(
  w: Float,
  h: Float,
  strokeW: Float,
  isSelected: Boolean,
) {
  // Daylight compact: warm ivory brushed body, crisp shutter nub, balanced centered lens.
  val bodyTop = h * 0.16f
  val bodyH = h * 0.80f
  val corner = CornerRadius(h * 0.18f, h * 0.18f)

  // Shutter release button
  drawRoundRect(
    color = SheerColors.Champagne,
    topLeft = Offset(w * 0.14f, h * 0.06f),
    size = Size(w * 0.18f, h * 0.12f),
    cornerRadius = CornerRadius(2f, 2f),
  )

  drawRoundRect(
    color = if (isSelected) SheerColors.IvoryShade else SheerColors.IvoryShade.copy(alpha = 0.68f),
    topLeft = Offset(0f, bodyTop),
    size = Size(w, bodyH),
    cornerRadius = corner,
  )
  // Soft top plate line
  drawRoundRect(
    color = SheerColors.WarmIvory.copy(alpha = if (isSelected) 0.55f else 0.30f),
    topLeft = Offset(0f, bodyTop),
    size = Size(w, bodyH * 0.28f),
    cornerRadius = corner,
  )
  // Viewfinder window
  drawRoundRect(
    color = SheerColors.DeepGraphite,
    topLeft = Offset(w * 0.14f, bodyTop + bodyH * 0.16f),
    size = Size(w * 0.18f, bodyH * 0.16f),
    cornerRadius = CornerRadius(2f, 2f),
  )
  // Warm accent flash dot
  drawRoundRect(
    color = SheerColors.Warning.copy(alpha = if (isSelected) 0.72f else 0.45f),
    topLeft = Offset(w * 0.72f, bodyTop + bodyH * 0.16f),
    size = Size(w * 0.15f, bodyH * 0.14f),
    cornerRadius = CornerRadius(2f, 2f),
  )
  // Lens barrel
  val center = Offset(w * 0.52f, bodyTop + bodyH * 0.58f)
  val outerR = bodyH * 0.34f
  drawCircle(color = SheerColors.DeepGraphite, radius = outerR, center = center)
  drawCircle(
    color = SheerColors.Champagne.copy(alpha = if (isSelected) 0.9f else 0.55f),
    radius = outerR * 0.78f,
    center = center,
    style = Stroke(width = strokeW),
  )
  drawCircle(color = SheerColors.PrimaryGraphite, radius = outerR * 0.56f, center = center)
  drawCircle(
    color = SheerColors.WarmIvory.copy(alpha = 0.55f),
    radius = outerR * 0.16f,
    center = Offset(center.x - outerR * 0.22f, center.y - outerR * 0.22f),
  )
}

private fun DrawScope.drawMabelSnapshot(
  w: Float,
  h: Float,
  strokeW: Float,
  isSelected: Boolean,
) {
  // Direct-flash snapshot: slate body, crisp ivory top band, prominent xenon flash window.
  val bodyTop = h * 0.16f
  val bodyH = h * 0.80f
  val corner = CornerRadius(h * 0.14f, h * 0.14f)

  drawRoundRect(
    color = SheerColors.WarmIvory.copy(alpha = 0.85f),
    topLeft = Offset(w * 0.70f, h * 0.06f),
    size = Size(w * 0.16f, h * 0.12f),
    cornerRadius = CornerRadius(2f, 2f),
  )
  drawRoundRect(
    color = if (isSelected) SheerColors.Slate else SheerColors.Slate.copy(alpha = 0.75f),
    topLeft = Offset(0f, bodyTop),
    size = Size(w, bodyH),
    cornerRadius = corner,
  )
  // Crisp ivory faceplate bar across top
  drawRoundRect(
    color = SheerColors.WarmIvory.copy(alpha = if (isSelected) 0.9f else 0.58f),
    topLeft = Offset(w * 0.04f, bodyTop + bodyH * 0.08f),
    size = Size(w * 0.92f, bodyH * 0.24f),
    cornerRadius = CornerRadius(3f, 3f),
  )
  // Prominent direct-flash window
  drawRoundRect(
    color = SheerColors.Champagne.copy(alpha = if (isSelected) 0.95f else 0.65f),
    topLeft = Offset(w * 0.12f, bodyTop + bodyH * 0.12f),
    size = Size(w * 0.34f, bodyH * 0.16f),
    cornerRadius = CornerRadius(2f, 2f),
  )
  // Subtle flash glint line
  drawLine(
    color = SheerColors.WarmIvory,
    start = Offset(w * 0.18f, bodyTop + bodyH * 0.20f),
    end = Offset(w * 0.40f, bodyTop + bodyH * 0.20f),
    strokeWidth = strokeW,
  )
  // Dark right grip accent
  drawRoundRect(
    color = SheerColors.DeepGraphite.copy(alpha = 0.55f),
    topLeft = Offset(w * 0.80f, bodyTop + bodyH * 0.34f),
    size = Size(w * 0.16f, bodyH * 0.58f),
    cornerRadius = CornerRadius(3f, 3f),
  )
  // Offset snapshot lens
  val center = Offset(w * 0.48f, bodyTop + bodyH * 0.62f)
  val outerR = bodyH * 0.31f
  drawCircle(color = SheerColors.DeepGraphite, radius = outerR, center = center)
  drawCircle(
    color = SheerColors.IvoryShade.copy(alpha = if (isSelected) 0.78f else 0.45f),
    radius = outerR * 0.82f,
    center = center,
    style = Stroke(width = strokeW),
  )
  drawCircle(color = SheerColors.PrimaryGraphite, radius = outerR * 0.50f, center = center)
  drawCircle(
    color = SheerColors.WarmIvory.copy(alpha = 0.5f),
    radius = outerR * 0.15f,
    center = Offset(center.x - outerR * 0.18f, center.y - outerR * 0.20f),
  )
}

private fun DrawScope.drawFrankieLowLight(
  w: Float,
  h: Float,
  strokeW: Float,
  isSelected: Boolean,
) {
  // Warm low-light tungsten: deep anodized graphite, warm champagne grip strip, wider fast lens.
  val bodyTop = h * 0.14f
  val bodyH = h * 0.82f
  val corner = CornerRadius(h * 0.16f, h * 0.16f)

  drawRoundRect(
    color = SheerColors.Warning.copy(alpha = if (isSelected) 0.85f else 0.55f),
    topLeft = Offset(w * 0.12f, h * 0.05f),
    size = Size(w * 0.20f, h * 0.11f),
    cornerRadius = CornerRadius(2f, 2f),
  )
  drawRoundRect(
    color = SheerColors.DeepGraphite,
    topLeft = Offset(0f, bodyTop),
    size = Size(w, bodyH),
    cornerRadius = corner,
  )
  drawRoundRect(
    color = SheerColors.Slate.copy(alpha = if (isSelected) 0.9f else 0.6f),
    topLeft = Offset(0f, bodyTop),
    size = Size(w, bodyH),
    cornerRadius = corner,
    style = Stroke(width = strokeW),
  )
  // Warm vertical grip strip
  drawRoundRect(
    color = SheerColors.Warning.copy(alpha = if (isSelected) 0.42f else 0.22f),
    topLeft = Offset(w * 0.08f, bodyTop + bodyH * 0.18f),
    size = Size(w * 0.11f, bodyH * 0.68f),
    cornerRadius = CornerRadius(3f, 3f),
  )
  // Amber indicator dot
  drawCircle(
    color = SheerColors.Warning.copy(alpha = if (isSelected) 0.95f else 0.55f),
    radius = h * 0.06f,
    center = Offset(w * 0.84f, bodyTop + bodyH * 0.22f),
  )
  // Large fast-aperture lens barrel
  val center = Offset(w * 0.56f, bodyTop + bodyH * 0.54f)
  val outerR = bodyH * 0.39f
  drawCircle(color = SheerColors.PrimaryGraphite, radius = outerR, center = center)
  drawCircle(
    color = SheerColors.Warning.copy(alpha = if (isSelected) 0.72f else 0.38f),
    radius = outerR * 0.88f,
    center = center,
    style = Stroke(width = strokeW * 1.1f),
  )
  drawCircle(color = SheerColors.DeepGraphite, radius = outerR * 0.62f, center = center)
  drawCircle(
    color = SheerColors.Champagne.copy(alpha = 0.5f),
    radius = outerR * 0.18f,
    center = Offset(center.x - outerR * 0.24f, center.y - outerR * 0.24f),
  )
}

private fun DrawScope.drawMonoRangefinder(
  w: Float,
  h: Float,
  strokeW: Float,
  isSelected: Boolean,
) {
  // Mono 400: high-contrast matte charcoal + crisp ivory top rail, dual-ring monochrome lens.
  val bodyTop = h * 0.14f
  val bodyH = h * 0.82f
  val corner = CornerRadius(h * 0.10f, h * 0.10f)

  // Raised top dial
  drawRoundRect(
    color = SheerColors.IvoryShade.copy(alpha = if (isSelected) 0.92f else 0.6f),
    topLeft = Offset(w * 0.14f, h * 0.04f),
    size = Size(w * 0.16f, h * 0.12f),
    cornerRadius = CornerRadius(2f, 2f),
  )
  // Matte dark body
  drawRoundRect(
    color = SheerColors.PrimaryGraphite,
    topLeft = Offset(0f, bodyTop),
    size = Size(w, bodyH),
    cornerRadius = corner,
  )
  // Crisp silver-ivory top plate
  drawRoundRect(
    color = SheerColors.MutedGrey.copy(alpha = if (isSelected) 0.88f else 0.52f),
    topLeft = Offset(0f, bodyTop),
    size = Size(w, bodyH * 0.30f),
    cornerRadius = corner,
  )
  // Rangefinder window pair
  drawRoundRect(
    color = SheerColors.DeepGraphite,
    topLeft = Offset(w * 0.14f, bodyTop + bodyH * 0.09f),
    size = Size(w * 0.22f, bodyH * 0.13f),
    cornerRadius = CornerRadius(2f, 2f),
  )
  drawRoundRect(
    color = SheerColors.WarmIvory.copy(alpha = if (isSelected) 0.72f else 0.42f),
    topLeft = Offset(w * 0.42f, bodyTop + bodyH * 0.10f),
    size = Size(w * 0.08f, bodyH * 0.11f),
    cornerRadius = CornerRadius(1.5f, 1.5f),
  )
  // Subtle film-body divider
  drawLine(
    color = SheerColors.WarmIvory.copy(alpha = if (isSelected) 0.55f else 0.25f),
    start = Offset(0f, bodyTop + bodyH * 0.30f),
    end = Offset(w, bodyTop + bodyH * 0.30f),
    strokeWidth = strokeW,
  )
  // Classic dual-ring silver gelatin lens
  val center = Offset(w * 0.56f, bodyTop + bodyH * 0.63f)
  val outerR = bodyH * 0.34f
  drawCircle(color = SheerColors.DeepGraphite, radius = outerR, center = center)
  drawCircle(
    color = SheerColors.WarmIvory.copy(alpha = if (isSelected) 0.9f else 0.55f),
    radius = outerR * 0.9f,
    center = center,
    style = Stroke(width = strokeW),
  )
  drawCircle(
    color = SheerColors.MutedGrey.copy(alpha = 0.7f),
    radius = outerR * 0.66f,
    center = center,
    style = Stroke(width = strokeW * 0.8f),
  )
  drawCircle(color = SheerColors.DeepGraphite, radius = outerR * 0.44f, center = center)
  drawCircle(
    color = SheerColors.WarmIvory.copy(alpha = 0.68f),
    radius = outerR * 0.15f,
    center = Offset(center.x - outerR * 0.18f, center.y - outerR * 0.20f),
  )
}
