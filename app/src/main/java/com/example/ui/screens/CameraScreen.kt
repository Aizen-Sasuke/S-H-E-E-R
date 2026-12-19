package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.camera.CameraBindState
import com.example.camera.SheerCameraController
import com.example.feedback.AndroidViewHapticBackend
import com.example.feedback.SheerHapticCue
import com.example.feedback.SheerHapticFeedback
import com.example.model.AspectRatioOption
import com.example.model.CameraPreset
import com.example.model.FlashMode
import com.example.model.SecondaryPanel
import com.example.model.SheerPresets
import com.example.model.SheerSettings
import com.example.model.TimerOption
import com.example.ui.components.SheerCameraCarousel
import com.example.ui.components.SheerControlButton
import com.example.ui.components.SheerFlashSelector
import com.example.ui.components.SheerMetadataOverlay
import com.example.ui.components.SheerPhotoThumbnail
import com.example.ui.components.SheerShutterButton
import com.example.ui.components.SheerWordmark
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme
import com.example.viewmodel.SheerUiState
import kotlinx.coroutines.delay

@Composable
fun CameraScreen(
  uiState: SheerUiState,
  settings: SheerSettings,
  bindState: CameraBindState,
  cameraController: SheerCameraController,
  onPermissionResult: (Boolean) -> Unit,
  onToggleFlashExpanded: () -> Unit,
  onSelectFlashMode: (FlashMode) -> Unit,
  onToggleLensFacing: () -> Unit,
  onSelectPreset: (CameraPreset) -> Unit,
  onToggleSecondaryPanel: (SecondaryPanel) -> Unit,
  onZoomChange: (Float) -> Unit,
  onExposureChange: (Float) -> Unit,
  onTimerSelected: (TimerOption) -> Unit,
  onAspectRatioSelected: (AspectRatioOption) -> Unit,
  onShutterClick: () -> Unit,
  onCancelPendingTimer: () -> Unit = {},
  onClearStatus: () -> Unit,
  onOpenCollection: () -> Unit,
  onOpenGallery: () -> Unit,
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val view = LocalView.current
  val haptics =
    remember(context, view) {
      SheerHapticFeedback(AndroidViewHapticBackend(context) { view })
    }

  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      onPermissionResult(granted)
    }

  LaunchedEffect(Unit) {
    val granted =
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    onPermissionResult(granted)
  }

  var showBlinkOverlay by remember { mutableStateOf(false) }
  LaunchedEffect(uiState.shutterBlinkTrigger) {
    if (uiState.shutterBlinkTrigger > 0 && settings.shutterBlink) {
      showBlinkOverlay = true
      delay(90L)
      showBlinkOverlay = false
    }
  }

  LaunchedEffect(uiState.statusMessage) {
    if (uiState.statusMessage != null) {
      delay(2200L)
      onClearStatus()
    }
  }

  SheerTheme(ivorySurface = false) {
    Box(
      modifier =
        modifier
          .fillMaxSize()
          .background(SheerColors.DeepGraphite)
          .windowInsetsPadding(WindowInsets.safeDrawing)
          .testTag("camera_screen"),
    ) {
      Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        CameraTopBar(
          flashMode = uiState.flashMode,
          isFlashExpanded = uiState.isFlashExpanded,
          flashEnabled = (bindState as? CameraBindState.Bound)?.hasFlash ?: false,
          onToggleFlashExpanded = onToggleFlashExpanded,
          onSelectFlashMode = onSelectFlashMode,
          onOpenSettings = onOpenSettings,
        )

        BoxWithConstraints(
          modifier =
            Modifier
              .weight(1f)
              .fillMaxWidth()
              .padding(horizontal = SheerTheme.spacing.dp8),
          contentAlignment = Alignment.Center,
        ) {
          val isLandscape = maxWidth > maxHeight
          val containerRatio = uiState.aspectRatio.targetRatioForOrientation(isLandscape)

          val viewfinderModifier =
            if (maxWidth / maxHeight > containerRatio) {
              Modifier.fillMaxSize().aspectRatio(containerRatio, matchHeightConstraintsFirst = true)
            } else {
              Modifier.fillMaxWidth().aspectRatio(containerRatio)
            }

          Box(
            modifier =
              viewfinderModifier
                .clip(SheerTheme.radius.smallShape)
                .background(SheerColors.PrimaryGraphite)
                .border(0.75.dp, SheerColors.Slate.copy(alpha = 0.65f), SheerTheme.radius.smallShape)
                .testTag("camera_viewfinder_container"),
            contentAlignment = Alignment.Center,
          ) {
            if (!uiState.hasCameraPermission) {
              CameraPermissionPrompt(
                onRequestPermission = {
                  permissionLauncher.launch(Manifest.permission.CAMERA)
                },
              )
            } else {
              CameraPreviewHost(
                cameraController = cameraController,
                uiState = uiState,
                isLandscape = isLandscape,
                onCancelPendingTimer = onCancelPendingTimer,
              )

              if (bindState is CameraBindState.Bound && settings.showGrid) {
                RuleOfThirdsOverlay(modifier = Modifier.fillMaxSize())
              }

              if (bindState is CameraBindState.Unavailable) {
                CameraUnavailablePlaceholder(reason = bindState.reason)
              } else if (bindState is CameraBindState.Idle || bindState is CameraBindState.Binding) {
                CameraBindingOverlay()
              }
            }

            androidx.compose.animation.AnimatedVisibility(
              visible = showBlinkOverlay,
              enter = fadeIn(tween(20)),
              exit = fadeOut(tween(90)),
            ) {
              Box(
                modifier =
                  Modifier
                    .fillMaxSize()
                    .background(SheerColors.DeepGraphite.copy(alpha = 0.72f)),
              )
            }

            if (uiState.countdownRemaining != null) {
              Text(
                text = uiState.countdownRemaining.toString(),
                style = SheerTheme.typography.display,
                color = SheerColors.WarmIvory,
                modifier = Modifier.testTag("countdown_overlay"),
              )
            }

            SheerMetadataOverlay(
              presetCode = uiState.selectedPreset.code,
              aspectRatioLabel = uiState.aspectRatio.label,
              zoomRatio = uiState.zoomRatio,
              exposureEv = uiState.exposureEv,
              timerLabel =
                if (uiState.timerOption != TimerOption.OFF) uiState.timerOption.label else null,
              modifier =
                Modifier
                  .align(Alignment.BottomCenter)
                  .padding(bottom = SheerTheme.spacing.dp12),
            )

            androidx.compose.animation.AnimatedVisibility(
              visible = uiState.statusMessage != null,
              enter = fadeIn(tween(120)),
              exit = fadeOut(tween(140)),
              modifier =
                Modifier
                  .align(Alignment.TopCenter)
                  .padding(top = SheerTheme.spacing.dp12),
            ) {
              val status = uiState.statusMessage.orEmpty()
              val borderColor =
                if (uiState.isStatusError) SheerTheme.palette.error.copy(alpha = 0.75f)
                else SheerColors.Champagne.copy(alpha = 0.6f)
              Surface(
                shape = SheerTheme.radius.smallShape,
                color = SheerColors.DeepGraphite.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier.testTag("camera_status_banner"),
              ) {
                Text(
                  text = status,
                  style = SheerTheme.typography.label,
                  color =
                    if (uiState.isStatusError) SheerTheme.palette.error
                    else SheerColors.WarmIvory,
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))

        HorizontalDivider(
          thickness = 0.5.dp,
          color = SheerColors.Slate.copy(alpha = 0.65f),
        )

        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .background(SheerColors.DeepGraphite)
              .padding(top = SheerTheme.spacing.dp4),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          SecondaryControlsBar(
            uiState = uiState,
            bindState = bindState,
            onToggleSecondaryPanel = onToggleSecondaryPanel,
            onZoomChange = onZoomChange,
            onExposureChange = onExposureChange,
            onTimerSelected = onTimerSelected,
            onAspectRatioSelected = onAspectRatioSelected,
          )

          Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))

          CameraBottomDock(
            uiState = uiState,
            isCameraBound = bindState is CameraBindState.Bound,
            onSelectPreset = onSelectPreset,
            onOpenCollection = onOpenCollection,
            onOpenGallery = onOpenGallery,
            onToggleLensFacing = onToggleLensFacing,
            onShutterClick = {
              haptics.perform(SheerHapticCue.SHUTTER_PRESS, settings.tactileHaptics)
              onShutterClick()
            },
          )
        }
      }
    }
  }
}

@Composable
private fun CameraTopBar(
  flashMode: FlashMode,
  isFlashExpanded: Boolean,
  flashEnabled: Boolean,
  onToggleFlashExpanded: () -> Unit,
  onSelectFlashMode: (FlashMode) -> Unit,
  onOpenSettings: () -> Unit,
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(
          horizontal = SheerTheme.spacing.dp16,
          vertical = SheerTheme.spacing.dp8,
        ),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    SheerWordmark()

    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8),
    ) {
      SheerFlashSelector(
        currentMode = flashMode,
        onModeSelected = onSelectFlashMode,
        expanded = isFlashExpanded,
        onToggleExpand = onToggleFlashExpanded,
        enabled = flashEnabled,
      )
      SheerControlButton(
        onClick = onOpenSettings,
        contentDescription = stringResource(R.string.cd_settings),
        icon = Icons.Outlined.Settings,
        circular = true,
        testTag = "settings_button",
      )
    }
  }
}

@Composable
private fun CameraPreviewHost(
  cameraController: SheerCameraController,
  uiState: SheerUiState,
  isLandscape: Boolean,
  onCancelPendingTimer: () -> Unit,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  val previewView =
    remember(context) {
      PreviewView(context).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FILL_CENTER
      }
    }

  LaunchedEffect(lifecycleOwner, uiState.lensFacing, uiState.aspectRatio, isLandscape) {
    cameraController.bindToLifecycle(
      lifecycleOwner = lifecycleOwner,
      previewView = previewView,
      lensFacing = uiState.lensFacing,
      aspectRatio = uiState.aspectRatio,
      flashMode = uiState.flashMode,
      zoomRatio = uiState.zoomRatio,
      exposureEv = uiState.exposureEv,
      displayRotation = previewView.display?.rotation ?: android.view.Surface.ROTATION_0,
      isLandscape = isLandscape,
    )
  }

  DisposableEffect(lifecycleOwner) {
    onDispose {
      onCancelPendingTimer()
      cameraController.unbind()
    }
  }

  AndroidView(
    factory = { previewView },
    modifier = Modifier.fillMaxSize().testTag("camerax_preview_view"),
  )
}

@Composable
private fun RuleOfThirdsOverlay(modifier: Modifier = Modifier) {
  Canvas(modifier = modifier) {
    val lineColor = SheerColors.WarmIvory.copy(alpha = 0.22f)
    val stroke = 0.8.dp.toPx()
    val thirdW = size.width / 3f
    val thirdH = size.height / 3f

    drawLine(lineColor, Offset(thirdW, 0f), Offset(thirdW, size.height), strokeWidth = stroke)
    drawLine(lineColor, Offset(thirdW * 2f, 0f), Offset(thirdW * 2f, size.height), strokeWidth = stroke)
    drawLine(lineColor, Offset(0f, thirdH), Offset(size.width, thirdH), strokeWidth = stroke)
    drawLine(lineColor, Offset(0f, thirdH * 2f), Offset(size.width, thirdH * 2f), strokeWidth = stroke)
  }
}

@Composable
private fun CameraPermissionPrompt(onRequestPermission: () -> Unit) {
  Column(
    modifier =
      Modifier
        .fillMaxSize()
        .padding(SheerTheme.spacing.dp24)
        .testTag("camera_permission_prompt"),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(
      imageVector = Icons.Outlined.CameraAlt,
      contentDescription = null,
      tint = SheerColors.Champagne,
      modifier = Modifier.size(32.dp),
    )
    Spacer(modifier = Modifier.height(SheerTheme.spacing.dp16))
    Text(
      text = stringResource(R.string.permission_camera_title),
      style = SheerTheme.typography.title,
      color = SheerColors.WarmIvory,
      textAlign = TextAlign.Center,
    )
    Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))
    Text(
      text = stringResource(R.string.permission_camera_body),
      style = SheerTheme.typography.body,
      color = SheerColors.MutedGrey,
      textAlign = TextAlign.Center,
      modifier = Modifier.widthIn(max = 320.dp),
    )
    Spacer(modifier = Modifier.height(SheerTheme.spacing.dp24))
    SheerControlButton(
      onClick = onRequestPermission,
      contentDescription = stringResource(R.string.permission_camera_action),
      label = stringResource(R.string.permission_camera_action),
      selected = true,
      testTag = "grant_camera_permission_button",
    )
  }
}

@Composable
private fun CameraUnavailablePlaceholder(reason: String) {
  Column(
    modifier =
      Modifier
        .fillMaxSize()
        .background(SheerColors.PrimaryGraphite.copy(alpha = 0.92f))
        .padding(SheerTheme.spacing.dp24)
        .testTag("camera_unavailable_placeholder"),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(
      imageVector = Icons.Outlined.CameraAlt,
      contentDescription = null,
      tint = SheerColors.Champagne,
      modifier = Modifier.size(28.dp),
    )
    Spacer(modifier = Modifier.height(SheerTheme.spacing.dp12))
    Text(
      text = stringResource(R.string.camera_placeholder_title),
      style = SheerTheme.typography.title,
      color = SheerColors.WarmIvory,
      textAlign = TextAlign.Center,
    )
    Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))
    Text(
      text = stringResource(R.string.camera_placeholder_body),
      style = SheerTheme.typography.body,
      color = SheerColors.MutedGrey,
      textAlign = TextAlign.Center,
      modifier = Modifier.widthIn(max = 320.dp),
    )
    Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))
    Text(
      text = reason,
      style = SheerTheme.typography.metadata,
      color = SheerColors.Champagne,
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun CameraBindingOverlay() {
  Box(
    modifier =
      Modifier
        .fillMaxSize()
        .background(SheerColors.PrimaryGraphite.copy(alpha = 0.65f))
        .testTag("camera_binding_overlay"),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = stringResource(R.string.camera_binding_status),
      style = SheerTheme.typography.label,
      color = SheerColors.MutedGrey,
    )
  }
}

@Composable
private fun SecondaryControlsBar(
  uiState: SheerUiState,
  bindState: CameraBindState,
  onToggleSecondaryPanel: (SecondaryPanel) -> Unit,
  onZoomChange: (Float) -> Unit,
  onExposureChange: (Float) -> Unit,
  onTimerSelected: (TimerOption) -> Unit,
  onAspectRatioSelected: (AspectRatioOption) -> Unit,
) {
  val isBound = bindState is CameraBindState.Bound
  val bound = bindState as? CameraBindState.Bound

  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .widthIn(max = 560.dp)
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
            val minZ = bound?.minZoom ?: 1.0f
            val maxZ = (bound?.maxZoom ?: 4.0f).coerceAtMost(8.0f)
            Row(
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = String.format("%.1f×", uiState.zoomRatio),
                style = SheerTheme.typography.metadata,
                color = SheerColors.Champagne,
                modifier = Modifier.width(40.dp),
              )
              Slider(
                value = uiState.zoomRatio.coerceIn(minZ, maxZ),
                onValueChange = onZoomChange,
                valueRange = minZ..maxZ.coerceAtLeast(minZ + 0.1f),
                enabled = isBound,
                colors =
                  SliderDefaults.colors(
                    thumbColor = SheerColors.WarmIvory,
                    activeTrackColor = SheerColors.Champagne,
                    inactiveTrackColor = SheerColors.Slate,
                  ),
                modifier = Modifier.weight(1f).testTag("zoom_slider"),
              )
            }
          }
          SecondaryPanel.EXPOSURE -> {
            Row(
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              val sign = if (uiState.exposureEv > 0f) "+" else ""
              Text(
                text = "$sign${String.format("%.1f", uiState.exposureEv)}",
                style = SheerTheme.typography.metadata,
                color = SheerColors.Champagne,
                modifier = Modifier.width(40.dp),
              )
              Slider(
                value = uiState.exposureEv,
                onValueChange = onExposureChange,
                valueRange = -2.0f..2.0f,
                steps = 7,
                enabled = isBound,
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
          SecondaryPanel.NONE -> Unit
        }
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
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
        label = "${stringResource(R.string.control_ev)} ${String.format("%.1f", uiState.exposureEv)}",
        selected = uiState.activeSecondaryPanel == SecondaryPanel.EXPOSURE,
        enabled = isBound,
        onClick = { onToggleSecondaryPanel(SecondaryPanel.EXPOSURE) },
        testTag = "secondary_ev_chip",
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
) {
  Surface(
    onClick = onClick,
    shape = SheerTheme.radius.smallShape,
    color = if (selected) SheerColors.Champagne else SheerColors.Slate,
    modifier = Modifier.minimumInteractiveComponentSize().testTag(testTag),
  ) {
    Text(
      text = text,
      style = SheerTheme.typography.label,
      color = if (selected) SheerColors.DeepGraphite else SheerColors.WarmIvory,
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
  }
}

@Composable
private fun CameraBottomDock(
  uiState: SheerUiState,
  isCameraBound: Boolean,
  onSelectPreset: (CameraPreset) -> Unit,
  onOpenCollection: () -> Unit,
  onOpenGallery: () -> Unit,
  onToggleLensFacing: () -> Unit,
  onShutterClick: () -> Unit,
) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .widthIn(max = 600.dp)
        .padding(bottom = SheerTheme.spacing.dp12),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(horizontal = SheerTheme.spacing.dp12),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8),
    ) {
      SheerCameraCarousel(
        presets = SheerPresets.all,
        selectedPresetId = uiState.selectedPresetId,
        favoriteCameraIds = uiState.favoriteCameraIds,
        onPresetSelected = onSelectPreset,
        enabled = !uiState.isCapturing,
        modifier = Modifier.weight(1f),
      )
      SheerControlButton(
        onClick = onOpenCollection,
        contentDescription = stringResource(R.string.cd_collection),
        icon = Icons.Outlined.Collections,
        circular = true,
        testTag = "open_collection_button",
      )
    }

    Spacer(modifier = Modifier.height(SheerTheme.spacing.dp12))

    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .widthIn(max = 420.dp)
          .padding(horizontal = SheerTheme.spacing.dp32),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      SheerPhotoThumbnail(
        photoUri = uiState.latestPhotoUri,
        isLoading = uiState.isGalleryLoading,
        onClick = onOpenGallery,
      )

      SheerShutterButton(
        onClick = onShutterClick,
        enabled = isCameraBound,
        isCapturing = uiState.isCapturing,
        countdownSeconds = uiState.countdownRemaining,
      )

      SheerControlButton(
        onClick = onToggleLensFacing,
        contentDescription = stringResource(R.string.cd_switch_camera),
        icon = Icons.Outlined.Cameraswitch,
        circular = true,
        enabled = uiState.hasCameraPermission && !uiState.isCapturing,
        testTag = "switch_camera_button",
      )
    }
  }
}
