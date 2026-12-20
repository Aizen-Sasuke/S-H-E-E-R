package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.camera.CameraBindState
import com.example.model.ActivePhysicalCameraState
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.CaptureResolutionPreset
import com.example.model.CompositionGridMode
import com.example.model.ExposureLimits
import com.example.model.ManualCameraCapabilities
import com.example.model.PhysicalLensClassifier
import com.example.model.PhysicalLensInfo
import com.example.model.SecondaryPanel
import com.example.model.SheerResolutionResolver
import com.example.model.SheerSettings
import com.example.model.TimerOption
import com.example.model.WhiteBalancePreset
import com.example.model.ZoomLimits
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme
import com.example.viewmodel.SheerUiState
import kotlin.math.abs

/**
 * Compact lens selector strip displayed inside the viewfinder bottom area when the rear camera
 * exposes more than one physical or logical multi-camera lens.
 */
@Composable
fun SheerPhysicalLensStrip(
  lenses: List<PhysicalLensInfo>,
  activeLensId: String?,
  currentZoomRatio: Float,
  lensFacing: CameraLensFacing,
  enabled: Boolean,
  onSelectLens: (PhysicalLensInfo) -> Unit,
  modifier: Modifier = Modifier,
  activePhysicalCamera: ActivePhysicalCameraState = ActivePhysicalCameraState(),
) {
  if (lensFacing != CameraLensFacing.REAR || lenses.size < 2) return

  Surface(
    shape = CircleShape,
    color = SheerColors.DeepGraphite.copy(alpha = 0.72f),
    border = BorderStroke(0.5.dp, SheerColors.Slate.copy(alpha = 0.7f)),
    modifier = modifier.testTag("physical_lens_strip"),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
      horizontalArrangement = Arrangement.spacedBy(2.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      lenses.forEach { lens ->
        val isSelected =
          when {
            lens.isLogicalSubCamera && activePhysicalCamera.isConfirmed ->
              lens.cameraId == activePhysicalCamera.matchedLensId
            lens.isLogicalSubCamera ->
              abs(currentZoomRatio - lens.zoomHint) < 0.2f
            activeLensId != null ->
              lens.cameraId == activeLensId
            else -> false
          }
        val cd =
          when {
            lens.isLogicalSubCamera && activePhysicalCamera.isConfirmed && isSelected ->
              stringResource(R.string.cd_physical_lens_confirmed, lens.role.displayName, lens.label)
            lens.isLogicalSubCamera ->
              stringResource(R.string.cd_zoom_target_button, lens.label)
            else ->
              stringResource(R.string.cd_physical_lens_button, lens.role.displayName, lens.label)
          }
        Surface(
          onClick = { onSelectLens(lens) },
          enabled = enabled,
          shape = CircleShape,
          color = if (isSelected) SheerColors.Champagne else Color.Transparent,
          modifier =
            Modifier
              .minimumInteractiveComponentSize()
              .semantics {
                this.contentDescription = cd
                this.selected = isSelected
              }
              .testTag("physical_lens_chip_${lens.cameraId}"),
        ) {
          Text(
            text = lens.label,
            style = SheerTheme.typography.metadata,
            color = if (isSelected) SheerColors.DeepGraphite else SheerColors.WarmIvory,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
          )
        }
      }
    }
  }
}

/**
 * Expandable secondary camera controls bar for Zoom (slider + quick stops), Exposure,
 * Timer, Aspect Ratio, Composition Grid (+ Golden Spiral rotation), and Capture Resolution.
 */
@Composable
fun SheerSecondaryControlsBar(
  uiState: SheerUiState,
  settings: SheerSettings,
  bindState: CameraBindState,
  onToggleSecondaryPanel: (SecondaryPanel) -> Unit,
  onZoomChange: (Float) -> Unit,
  onExposureChange: (Float) -> Unit,
  onTimerSelected: (TimerOption) -> Unit,
  onAspectRatioSelected: (AspectRatioOption) -> Unit,
  onSelectCompositionGrid: (CompositionGridMode) -> Unit,
  onCycleGoldenSpiralOrientation: () -> Unit,
  onSelectCaptureResolution: (String) -> Unit,
  onSelectWhiteBalance: (WhiteBalancePreset) -> Unit = {},
  onSelectManualIso: (Int?) -> Unit = {},
  onSelectManualShutterSpeed: (Long?) -> Unit = {},
  onResetManualSettings: () -> Unit = {},
) {
  val isBound = bindState is CameraBindState.Bound
  val bound = bindState as? CameraBindState.Bound
  val manualCapabilities = bound?.manualCapabilities ?: ManualCameraCapabilities()
  val zoomBounds =
    ZoomLimits.resolveBounds(
      reportedMinZoom = bound?.minZoom ?: ZoomLimits.DEFAULT_MIN_ZOOM,
      reportedMaxZoom = bound?.maxZoom ?: ZoomLimits.DEFAULT_MAX_ZOOM,
    )
  val minZ = zoomBounds.minZoom
  val maxZ = zoomBounds.maxZoom
  val isZoomAdjustable = isBound && zoomBounds.isAdjustable
  val exposureBounds =
    remember(bound?.exposureRange, bound?.exposureStepEv) {
      ExposureLimits.resolve(
        range = bound?.exposureRange,
        stepEv = bound?.exposureStepEv ?: 0f,
      )
    }
  val isExposureSupported =
    isBound && exposureBounds.isSupported && !uiState.manualSettings.isManualExposureActive
  val zoomStops =
    remember(minZ, maxZ, bound?.availableRearLenses) {
      if (!zoomBounds.isAdjustable) {
        emptyList()
      } else {
        val hints =
          if (uiState.lensFacing == CameraLensFacing.REAR) {
            bound?.availableRearLenses?.map { it.zoomHint }.orEmpty()
          } else {
            emptyList()
          }
        PhysicalLensClassifier.computeZoomStops(minZ, maxZ, hints)
      }
    }
  val resolutionPresets =
    remember(bound?.supportedResolutions, uiState.aspectRatio) {
      SheerResolutionResolver.evaluatePresets(
        supportedSizes = bound?.supportedResolutions.orEmpty(),
        targetAspectRatio = uiState.aspectRatio,
      )
    }
  val resChipLabel =
    remember(bound?.resolvedCaptureResolution, settings.preferredCaptureResolution) {
      val selected = bound?.resolvedCaptureResolution?.selected
      if (selected != null) {
        SheerResolutionResolver.formatMpShort(selected.megapixels).replace(" ", "")
      } else {
        CaptureResolutionPreset.fromKey(settings.preferredCaptureResolution)?.shortLabel ?: "AUTO"
      }
    }

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .widthIn(max = 580.dp)
        .padding(horizontal = SheerTheme.spacing.screenHorizontal),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    AnimatedVisibility(
      visible = uiState.activeSecondaryPanel != SecondaryPanel.NONE,
      enter = fadeIn(tween(140)),
      exit = fadeOut(tween(120)),
    ) {
      Surface(
        shape = SheerTheme.radius.mediumShape,
        color = SheerColors.PrimaryGraphite,
        border = BorderStroke(1.dp, SheerColors.Slate),
        modifier =
          Modifier
            .fillMaxWidth()
            .padding(bottom = SheerTheme.spacing.dp8)
            .testTag("secondary_control_panel"),
      ) {
        when (uiState.activeSecondaryPanel) {
          SecondaryPanel.ZOOM -> {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                  text = PhysicalLensClassifier.formatZoomHint(uiState.zoomRatio),
                  style = SheerTheme.typography.metadata,
                  color = SheerColors.Champagne,
                  modifier = Modifier.width(42.dp),
                )
                Slider(
                  value = uiState.zoomRatio.coerceIn(minZ, maxZ),
                  onValueChange = onZoomChange,
                  valueRange =
                    if (zoomBounds.isAdjustable) minZ..maxZ
                    else minZ..(minZ + 0.1f),
                  enabled = isZoomAdjustable,
                  colors =
                    SliderDefaults.colors(
                      thumbColor = SheerColors.WarmIvory,
                      activeTrackColor = SheerColors.Champagne,
                      inactiveTrackColor = SheerColors.Slate,
                    ),
                  modifier = Modifier.weight(1f).testTag("zoom_slider"),
                )
              }
              if (isZoomAdjustable && zoomStops.size >= 2) {
                Row(
                  modifier =
                    Modifier
                      .fillMaxWidth()
                      .horizontalScroll(rememberScrollState())
                      .padding(top = 2.dp, bottom = 4.dp),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  zoomStops.forEach { stop ->
                    val label = PhysicalLensClassifier.formatZoomHint(stop)
                    SecondaryOptionPill(
                      text = label,
                      selected = abs(uiState.zoomRatio - stop) < 0.12f,
                      enabled = isZoomAdjustable,
                      onClick = { onZoomChange(stop) },
                      testTag = "zoom_stop_${label.replace('.', '_').replace("×", "x")}",
                    )
                  }
                }
              }
            }
          }
          SecondaryPanel.EXPOSURE -> {
            val displayEv =
              if (isExposureSupported) ExposureLimits.clampEv(uiState.exposureEv, exposureBounds)
              else 0f
            Row(
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              val sign = if (displayEv > 0f) "+" else ""
              Text(
                text = "$sign${String.format(java.util.Locale.US, "%.1f", displayEv)}",
                style = SheerTheme.typography.metadata,
                color = if (isExposureSupported) SheerColors.Champagne else SheerColors.MutedGrey,
                modifier = Modifier.width(42.dp),
              )
              Slider(
                value = displayEv,
                onValueChange = { raw ->
                  if (isExposureSupported) {
                    onExposureChange(ExposureLimits.clampEv(raw, exposureBounds))
                  }
                },
                valueRange =
                  if (exposureBounds.isSupported) exposureBounds.minEv..exposureBounds.maxEv
                  else -1.0f..1.0f,
                steps = exposureBounds.sliderSteps,
                enabled = isExposureSupported,
                colors =
                  SliderDefaults.colors(
                    thumbColor = SheerColors.WarmIvory,
                    activeTrackColor = SheerColors.Champagne,
                    inactiveTrackColor = SheerColors.Slate,
                  ),
                modifier = Modifier.weight(1f).testTag("exposure_slider"),
              )
            }
          }
          SecondaryPanel.TIMER -> {
            Row(
              modifier = Modifier.fillMaxWidth().padding(8.dp),
              horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
              TimerOption.entries.forEach { option ->
                SecondaryOptionPill(
                  text = option.label,
                  selected = option == uiState.timerOption,
                  onClick = { onTimerSelected(option) },
                  testTag = "timer_option_${option.name.lowercase()}",
                )
              }
            }
          }
          SecondaryPanel.RATIO -> {
            Row(
              modifier = Modifier.fillMaxWidth().padding(8.dp),
              horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
              AspectRatioOption.entries.forEach { option ->
                SecondaryOptionPill(
                  text = option.label,
                  selected = option == uiState.aspectRatio,
                  onClick = { onAspectRatioSelected(option) },
                  testTag = "ratio_option_${option.name.lowercase()}",
                )
              }
            }
          }
          SecondaryPanel.GRID -> {
            Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                CompositionGridMode.entries.forEach { mode ->
                  SecondaryOptionPill(
                    text = mode.shortLabel,
                    selected = mode == settings.compositionGrid,
                    onClick = { onSelectCompositionGrid(mode) },
                    testTag = "grid_option_${mode.key}",
                  )
                }
              }
              if (settings.compositionGrid == CompositionGridMode.GOLDEN_SPIRAL) {
                Row(
                  modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Text(
                    text = settings.goldenSpiralOrientation.label,
                    style = SheerTheme.typography.metadata,
                    color = SheerColors.MutedGrey,
                    modifier = Modifier.padding(start = 6.dp),
                  )
                  Surface(
                    onClick = onCycleGoldenSpiralOrientation,
                    shape = SheerTheme.radius.smallShape,
                    color = SheerColors.Slate,
                    modifier =
                      Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("grid_rotate_spiral_button"),
                  ) {
                    Row(
                      modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                      Icon(
                        imageVector = Icons.AutoMirrored.Outlined.RotateRight,
                        contentDescription = null,
                        tint = SheerColors.WarmIvory,
                        modifier = Modifier.size(16.dp),
                      )
                      Text(
                        text = stringResource(R.string.control_grid_rotate),
                        style = SheerTheme.typography.metadata,
                        color = SheerColors.WarmIvory,
                      )
                    }
                  }
                }
              }
            }
          }
          SecondaryPanel.RES -> {
            Column(
              modifier = Modifier.fillMaxWidth().padding(8.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                resolutionPresets.forEach { option ->
                  SecondaryOptionPill(
                    text = option.preset.shortLabel,
                    selected = settings.preferredCaptureResolution == option.preset.key,
                    enabled = option.isSupported,
                    onClick = { onSelectCaptureResolution(option.preset.key) },
                    testTag = "res_option_${option.preset.key}",
                  )
                }
              }
              val activeResLabel =
                bound?.resolvedCaptureResolution?.selected?.displayLabel()
                  ?: stringResource(R.string.resolution_no_sizes_yet)
              Text(
                text = activeResLabel,
                style = SheerTheme.typography.metadata,
                color = SheerColors.MutedGrey,
                modifier = Modifier.padding(horizontal = 6.dp).testTag("active_resolution_label"),
              )
            }
          }
          SecondaryPanel.MANUAL -> {
            ManualSensorControlsPanel(
              capabilities = manualCapabilities,
              settings = uiState.manualSettings,
              enabled = isBound && !uiState.isCapturing,
              onSelectWhiteBalance = onSelectWhiteBalance,
              onSelectIso = onSelectManualIso,
              onSelectShutterSpeed = onSelectManualShutterSpeed,
              onResetManualSettings = onResetManualSettings,
            )
          }
          SecondaryPanel.NONE -> Unit
        }
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp4),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      SecondaryToggleChip(
        label = "${stringResource(R.string.control_zoom)} ${String.format("%.1f×", uiState.zoomRatio)}",
        selected = uiState.activeSecondaryPanel == SecondaryPanel.ZOOM,
        enabled = isBound,
        onClick = { onToggleSecondaryPanel(SecondaryPanel.ZOOM) },
        testTag = "secondary_zoom_chip",
      )
      SecondaryToggleChip(
        label = "${stringResource(R.string.control_ev)} ${String.format(java.util.Locale.US, "%.1f", uiState.exposureEv)}",
        selected = uiState.activeSecondaryPanel == SecondaryPanel.EXPOSURE,
        enabled = isExposureSupported,
        onClick = { onToggleSecondaryPanel(SecondaryPanel.EXPOSURE) },
        testTag = "secondary_ev_chip",
      )
      SecondaryToggleChip(
        label = stringResource(R.string.control_pro),
        selected = uiState.activeSecondaryPanel == SecondaryPanel.MANUAL || uiState.manualSettings.isAnyManualActive,
        enabled = isBound && manualCapabilities.supportsAnyManualControl && !uiState.isCapturing,
        onClick = { onToggleSecondaryPanel(SecondaryPanel.MANUAL) },
        testTag = "secondary_pro_chip",
      )
      SecondaryToggleChip(
        label = "${stringResource(R.string.control_timer)} ${uiState.timerOption.label}",
        selected = uiState.activeSecondaryPanel == SecondaryPanel.TIMER || uiState.timerOption != TimerOption.OFF,
        enabled = true,
        onClick = { onToggleSecondaryPanel(SecondaryPanel.TIMER) },
        testTag = "secondary_timer_chip",
      )
      SecondaryToggleChip(
        label = "${stringResource(R.string.control_ratio)} ${uiState.aspectRatio.label}",
        selected = uiState.activeSecondaryPanel == SecondaryPanel.RATIO,
        enabled = !uiState.isCapturing,
        onClick = { onToggleSecondaryPanel(SecondaryPanel.RATIO) },
        testTag = "secondary_ratio_chip",
      )
      SecondaryToggleChip(
        label = "${stringResource(R.string.control_grid)} ${settings.compositionGrid.shortLabel}",
        selected = uiState.activeSecondaryPanel == SecondaryPanel.GRID || settings.compositionGrid.isVisible,
        enabled = true,
        onClick = { onToggleSecondaryPanel(SecondaryPanel.GRID) },
        testTag = "secondary_grid_chip",
      )
      SecondaryToggleChip(
        label = "${stringResource(R.string.control_res)} $resChipLabel",
        selected = uiState.activeSecondaryPanel == SecondaryPanel.RES,
        enabled = !uiState.isCapturing,
        onClick = { onToggleSecondaryPanel(SecondaryPanel.RES) },
        testTag = "secondary_res_chip",
      )
    }
  }
}

@Composable
private fun SecondaryToggleChip(
  label: String,
  selected: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
  testTag: String,
) {
  Surface(
    onClick = onClick,
    enabled = enabled,
    shape = SheerTheme.radius.smallShape,
    color = if (selected) SheerColors.PrimaryGraphite else Color.Transparent,
    border =
      BorderStroke(
        width = if (selected) 0.75.dp else 0.dp,
        color = if (selected) SheerColors.Champagne.copy(alpha = 0.7f) else Color.Transparent,
      ),
    modifier = Modifier.minimumInteractiveComponentSize().testTag(testTag),
  ) {
    Text(
      text = label,
      style = SheerTheme.typography.metadata,
      color =
        when {
          !enabled -> SheerColors.MutedGrey.copy(alpha = 0.45f)
          selected -> SheerColors.Champagne
          else -> SheerColors.IvoryShade.copy(alpha = 0.78f)
        },
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
    )
  }
}

@Composable
private fun SecondaryOptionPill(
  text: String,
  selected: Boolean,
  onClick: () -> Unit,
  testTag: String,
  enabled: Boolean = true,
) {
  Surface(
    onClick = onClick,
    enabled = enabled,
    shape = SheerTheme.radius.smallShape,
    color =
      when {
        !enabled -> SheerColors.Slate.copy(alpha = 0.4f)
        selected -> SheerColors.Champagne
        else -> SheerColors.Slate
      },
    modifier = Modifier.minimumInteractiveComponentSize().testTag(testTag),
  ) {
    Text(
      text = text,
      style = SheerTheme.typography.label,
      color =
        when {
          !enabled -> SheerColors.MutedGrey.copy(alpha = 0.55f)
          selected -> SheerColors.DeepGraphite
          else -> SheerColors.WarmIvory
        },
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
    )
  }
}
