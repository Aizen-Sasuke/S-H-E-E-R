package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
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
import com.example.model.SheerCameraCatalog
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme

/**
 * Compact horizontal virtual camera carousel for the live shooting screen.
 *
 * Pairs each real unbranded camera-body render with a crisp inset of its genuinely processed
 * SHEER sample frame so users immediately recognize camera character without crowding the
 * viewfinder.
 */
@Composable
fun SheerCameraCarousel(
  presets: List<CameraPreset>,
  selectedPresetId: String,
  onPresetSelected: (CameraPreset) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  favoriteCameraIds: Set<String> = emptySet(),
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
    val spacing = SheerTheme.spacing.dp8
    val availableWidth = maxWidth
    val cardWidth =
      remember(availableWidth, presets.size) {
        if (presets.size <= 4) {
          val candidate = ((availableWidth - 16.dp - spacing * (presets.size - 1)) / presets.size)
          candidate.coerceIn(82.dp, 118.dp)
        } else {
          ((availableWidth - 28.dp) / 3.4f).coerceIn(84.dp, 106.dp)
        }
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
        val isFavorite = preset.id in favoriteCameraIds
        SheerCameraCarouselItem(
          preset = preset,
          isSelected = isSelected,
          isFavorite = isFavorite,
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
  isFavorite: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val camera = remember(preset.id) { SheerCameraCatalog.findByPresetId(preset.id) }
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

  val cdPresetText =
    if (preset.code.equals(preset.name, ignoreCase = true)) {
      "${preset.name}, ${camera.shortSubtitle}"
    } else {
      "${preset.code} ${preset.name}, ${camera.shortSubtitle}"
    }
  val cdFavoriteSuffix =
    if (isFavorite) ", ${stringResource(R.string.cd_camera_favorited)}" else ""
  val cdPreset = stringResource(R.string.cd_preset_item, cdPresetText) + cdFavoriteSuffix

  Surface(
    onClick = onClick,
    enabled = enabled,
    interactionSource = interactionSource,
    shape = SheerTheme.radius.smallShape,
    color = containerColor,
    border =
      BorderStroke(
        width = if (isSelected) 1.25.dp else 0.75.dp,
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
      modifier = Modifier.padding(horizontal = 5.dp, vertical = 5.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Box(
        modifier =
          Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(SheerColors.DeepGraphite),
      ) {
        Image(
          painter = painterResource(id = camera.cameraBodyRes),
          contentDescription = null,
          contentScale = ContentScale.Fit,
          modifier =
            Modifier
              .fillMaxSize()
              .padding(horizontal = 2.dp, vertical = 1.dp)
              .alpha(if (isSelected) 1f else 0.82f),
        )

        // Miniature real sample-photo inset proving the camera's true imaging tone.
        Image(
          painter = painterResource(id = camera.samplePhotoRes),
          contentDescription = null,
          contentScale = ContentScale.Crop,
          modifier =
            Modifier
              .align(Alignment.BottomEnd)
              .padding(3.dp)
              .size(width = 24.dp, height = 18.dp)
              .clip(RoundedCornerShape(3.dp))
              .border(
                width = 0.75.dp,
                color =
                  if (isSelected) SheerColors.Champagne
                  else SheerColors.WarmIvory.copy(alpha = 0.65f),
                shape = RoundedCornerShape(3.dp),
              ),
        )

        if (isFavorite) {
          Box(
            modifier =
              Modifier
                .align(Alignment.TopStart)
                .padding(3.dp)
                .size(14.dp)
                .clip(CircleShape)
                .background(SheerColors.DeepGraphite.copy(alpha = 0.82f)),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = Icons.Filled.Favorite,
              contentDescription = null,
              tint = SheerColors.Champagne,
              modifier = Modifier.size(9.dp),
            )
          }
        }

        if (camera.isFlagship) {
          Box(
            modifier =
              Modifier
                .align(Alignment.TopEnd)
                .padding(3.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(SheerColors.Champagne.copy(alpha = 0.92f))
                .padding(horizontal = 3.dp, vertical = 1.dp)
                .testTag("carousel_flagship_tag_${preset.id}"),
          ) {
            Text(
              text = "TOP",
              style = SheerTheme.typography.metadata,
              color = SheerColors.DeepGraphite,
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(4.dp))

      Text(
        text = preset.name,
        style = SheerTheme.typography.label,
        color = if (isSelected) SheerColors.WarmIvory else SheerColors.IvoryShade.copy(alpha = 0.78f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )

      Text(
        text = if (preset.id == "sh_02") "Mono" else preset.toneLabel,
        style = SheerTheme.typography.metadata,
        color = if (isSelected) SheerColors.Champagne else SheerColors.MutedGrey,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )

      Spacer(modifier = Modifier.height(2.dp))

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
