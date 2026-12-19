package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FlashAuto
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.CameraPreset
import com.example.model.FlashMode
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme

/**
 * Tactile camera control button with Default, Selected, Pressed, Disabled, and Loading states.
 * Guarantees at least 48dp touch target.
 */
@Composable
fun SheerControlButton(
  onClick: () -> Unit,
  contentDescription: String,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  label: String? = null,
  selected: Boolean = false,
  enabled: Boolean = true,
  loading: Boolean = false,
  circular: Boolean = false,
  testTag: String = "sheer_control_button",
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by animateFloatAsState(
    targetValue = if (isPressed && enabled && !loading) 0.94f else 1f,
    animationSpec = tween(durationMillis = 90),
    label = "control_scale",
  )

  val backgroundColor by animateColorAsState(
    targetValue =
      when {
        !enabled -> SheerTheme.palette.surface.copy(alpha = 0.45f)
        selected -> SheerColors.Champagne.copy(alpha = 0.18f)
        isPressed -> SheerColors.Slate
        else -> SheerTheme.palette.surface
      },
    animationSpec = tween(durationMillis = 120),
    label = "control_bg",
  )

  val borderColor by animateColorAsState(
    targetValue =
      when {
        !enabled -> SheerColors.Slate.copy(alpha = 0.4f)
        selected -> SheerColors.Champagne
        else -> SheerColors.Slate
      },
    animationSpec = tween(durationMillis = 120),
    label = "control_border",
  )

  val contentColor =
    when {
      !enabled -> SheerColors.MutedGrey.copy(alpha = 0.5f)
      selected -> SheerColors.Champagne
      else -> SheerTheme.palette.onSurface
    }

  val shape = if (circular) CircleShape else SheerTheme.radius.mediumShape

  Surface(
    onClick = onClick,
    enabled = enabled && !loading,
    interactionSource = interactionSource,
    shape = shape,
    color = backgroundColor,
    border = BorderStroke(1.dp, borderColor),
    modifier =
      modifier
        .minimumInteractiveComponentSize()
        .scale(scale)
        .semantics(mergeDescendants = true) {
          this.contentDescription = contentDescription
        }
        .testTag(testTag),
  ) {
    Row(
      modifier =
        Modifier.padding(
          horizontal = if (label != null) 12.dp else 12.dp,
          vertical = 10.dp,
        ),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      if (loading) {
        CircularProgressIndicator(
          modifier = Modifier.size(18.dp),
          strokeWidth = 1.8.dp,
          color = contentColor,
        )
      } else {
        if (icon != null) {
          Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(20.dp),
          )
        }
        if (icon != null && label != null) {
          Spacer(modifier = Modifier.width(SheerTheme.spacing.dp8))
        }
        if (label != null) {
          Text(
            text = label,
            style = SheerTheme.typography.label,
            color = contentColor,
          )
        }
      }
    }
  }
}

/**
 * Large tactile shutter release button with Default, Pressed, Disabled, Loading, and Countdown states.
 */
@Composable
fun SheerShutterButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  isCapturing: Boolean = false,
  countdownSeconds: Int? = null,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()

  val innerScale by animateFloatAsState(
    targetValue =
      when {
        !enabled -> 0.92f
        isPressed || isCapturing -> 0.86f
        else -> 1f
      },
    animationSpec = tween(durationMillis = 100),
    label = "shutter_scale",
  )

  val cdShutter = stringResource(R.string.cd_shutter)
  val outerRingColor =
    when {
      !enabled -> SheerColors.MutedGrey.copy(alpha = 0.35f)
      isCapturing -> SheerColors.Champagne
      else -> SheerColors.WarmIvory.copy(alpha = 0.92f)
    }
  val coreColor =
    when {
      !enabled -> SheerColors.Slate
      countdownSeconds != null -> SheerColors.Champagne
      else -> SheerColors.WarmIvory
    }

  Box(
    modifier =
      modifier
        .size(80.dp)
        .clip(CircleShape)
        .background(SheerColors.PrimaryGraphite.copy(alpha = 0.65f))
        .border(width = 2.dp, color = outerRingColor, shape = CircleShape)
        .clickable(
          enabled = enabled && !isCapturing,
          interactionSource = interactionSource,
          indication = null,
          role = Role.Button,
          onClickLabel = cdShutter,
          onClick = onClick,
        )
        .semantics { contentDescription = cdShutter }
        .testTag("shutter_button"),
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier =
        Modifier
          .size(64.dp)
          .scale(innerScale)
          .clip(CircleShape)
          .border(width = 1.dp, color = SheerColors.DeepGraphite.copy(alpha = 0.45f), shape = CircleShape)
          .background(coreColor),
      contentAlignment = Alignment.Center,
    ) {
      when {
        isCapturing -> {
          CircularProgressIndicator(
            modifier = Modifier.size(24.dp),
            strokeWidth = 2.dp,
            color = SheerColors.DeepGraphite,
          )
        }
        countdownSeconds != null -> {
          Text(
            text = countdownSeconds.toString(),
            style = SheerTheme.typography.title,
            color = SheerColors.DeepGraphite,
          )
        }
      }
    }
  }
}

/**
 * Flash mode selector supporting OFF, AUTO, ON states with clear active highlight and disabled support.
 */
@Composable
fun SheerFlashSelector(
  currentMode: FlashMode,
  onModeSelected: (FlashMode) -> Unit,
  modifier: Modifier = Modifier,
  expanded: Boolean = false,
  onToggleExpand: () -> Unit = {},
  enabled: Boolean = true,
  allowedModes: List<FlashMode> = FlashMode.entries,
  unavailableReason: String? = null,
) {
  val flashIcon =
    when (currentMode) {
      FlashMode.OFF -> Icons.Outlined.FlashOff
      FlashMode.AUTO -> Icons.Outlined.FlashAuto
      FlashMode.ON -> Icons.Outlined.FlashOn
    }
  val cdFlash =
    if (!enabled && unavailableReason != null) {
      stringResource(R.string.cd_flash_unavailable, unavailableReason)
    } else {
      stringResource(R.string.cd_flash_mode, currentMode.label)
    }

  if (!expanded) {
    SheerControlButton(
      onClick = onToggleExpand,
      contentDescription = cdFlash,
      icon = flashIcon,
      label = currentMode.label,
      selected = enabled && currentMode != FlashMode.OFF,
      enabled = enabled,
      testTag = "flash_selector_button",
      modifier = modifier,
    )
  } else {
    Surface(
      shape = SheerTheme.radius.mediumShape,
      color = SheerTheme.palette.surface,
      border = BorderStroke(1.dp, SheerColors.Slate),
      modifier = modifier.testTag("flash_selector_expanded"),
    ) {
      Row(
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        allowedModes.forEach { mode ->
          val isSelected = mode == currentMode
          val icon =
            when (mode) {
              FlashMode.OFF -> Icons.Outlined.FlashOff
              FlashMode.AUTO -> Icons.Outlined.FlashAuto
              FlashMode.ON -> Icons.Outlined.FlashOn
            }
          Surface(
            onClick = { onModeSelected(mode) },
            enabled = enabled,
            shape = SheerTheme.radius.smallShape,
            color =
              if (isSelected) SheerColors.Champagne.copy(alpha = 0.22f)
              else Color.Transparent,
            modifier =
              Modifier
                .minimumInteractiveComponentSize()
                .testTag("flash_option_${mode.name.lowercase()}"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Icon(
                imageVector = icon,
                contentDescription = null,
                tint =
                  if (isSelected) SheerColors.Champagne
                  else SheerTheme.palette.onSurface,
                modifier = Modifier.size(16.dp),
              )
              Text(
                text = mode.label,
                style = SheerTheme.typography.metadata,
                color =
                  if (isSelected) SheerColors.Champagne
                  else SheerTheme.palette.onSurface,
              )
            }
          }
        }
      }
    }
  }
}

/**
 * Horizontal tactile virtual-camera preset selector.
 */
@Composable
fun SheerPresetSelector(
  presets: List<CameraPreset>,
  selectedPresetId: String,
  onPresetSelected: (CameraPreset) -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
) {
  Row(
    modifier =
      modifier
        .horizontalScroll(rememberScrollState())
        .testTag("preset_selector"),
    horizontalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    presets.forEach { preset ->
      val isSelected = preset.id == selectedPresetId
      val interactionSource = remember { MutableInteractionSource() }
      val isPressed by interactionSource.collectIsPressedAsState()
      val eyebrowLabel =
        if (preset.code.equals(preset.name, ignoreCase = true)) preset.toneLabel.uppercase()
        else preset.code
      val cdPresetText =
        if (preset.code.equals(preset.name, ignoreCase = true)) preset.name
        else "${preset.code} ${preset.name}"
      val cdPreset = stringResource(R.string.cd_preset_item, cdPresetText)

      Surface(
        onClick = { onPresetSelected(preset) },
        enabled = enabled,
        interactionSource = interactionSource,
        shape = SheerTheme.radius.smallShape,
        color =
          when {
            !enabled -> SheerColors.PrimaryGraphite.copy(alpha = 0.4f)
            isSelected -> SheerColors.Champagne.copy(alpha = 0.16f)
            isPressed -> SheerColors.Slate
            else -> SheerColors.PrimaryGraphite
          },
        border =
          BorderStroke(
            width = 1.dp,
            color = if (isSelected) SheerColors.Champagne else SheerColors.Slate,
          ),
        modifier =
          Modifier
            .minimumInteractiveComponentSize()
            .alpha(if (enabled) 1f else 0.5f)
            .semantics(mergeDescendants = true) { contentDescription = cdPreset }
            .testTag("preset_chip_${preset.id}"),
      ) {
        Column(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
          horizontalAlignment = Alignment.Start,
        ) {
          Text(
            text = eyebrowLabel,
            style = SheerTheme.typography.metadata,
            color = if (isSelected) SheerColors.Champagne else SheerColors.MutedGrey,
          )
          Text(
            text = preset.name,
            style = SheerTheme.typography.label,
            color = if (isSelected) SheerColors.WarmIvory else SheerColors.IvoryShade,
          )
        }
      }
    }
  }
}

/**
 * Minimal tabular-numeral camera metadata readout overlay.
 */
@Composable
fun SheerMetadataOverlay(
  presetCode: String,
  aspectRatioLabel: String,
  zoomRatio: Float,
  exposureEv: Float,
  timerLabel: String?,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = SheerTheme.radius.smallShape,
    color = SheerColors.DeepGraphite.copy(alpha = 0.64f),
    border = BorderStroke(0.5.dp, SheerColors.Slate.copy(alpha = 0.6f)),
    modifier = modifier.testTag("camera_metadata_overlay"),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
      horizontalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp12),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      SheerMetadataToken(text = presetCode, highlighted = true)
      SheerMetadataToken(text = aspectRatioLabel)
      SheerMetadataToken(text = String.format("%.1f×", zoomRatio))
      val evSign = if (exposureEv > 0f) "+" else ""
      SheerMetadataToken(text = "EV ${evSign}${String.format("%.1f", exposureEv)}")
      if (timerLabel != null) {
        SheerMetadataToken(text = timerLabel, highlighted = true)
      }
    }
  }
}

@Composable
private fun SheerMetadataToken(
  text: String,
  highlighted: Boolean = false,
) {
  Text(
    text = text,
    style = SheerTheme.typography.metadata,
    color = if (highlighted) SheerColors.Champagne else SheerColors.WarmIvory,
  )
}
