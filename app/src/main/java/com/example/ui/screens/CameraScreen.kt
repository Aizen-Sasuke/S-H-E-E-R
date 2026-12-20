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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.camera.CameraBindState
import com.example.camera.SheerCameraController
import com.example.feedback.AndroidViewHapticBackend
import com.example.feedback.SheerHapticCue
import com.example.feedback.SheerHapticFeedback
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.CameraPreset
import com.example.model.CompositionGridMode
import com.example.model.EffectiveFlashState
import com.example.model.FlashMode
import com.example.model.PhysicalLensInfo
import com.example.model.SecondaryPanel
import com.example.model.SheerPresets
import com.example.model.SheerSettings
import com.example.model.TimerOption
import com.example.model.WhiteBalancePreset
import com.example.model.ZoomLimits
import com.example.ui.components.SheerCameraCarousel
import com.example.ui.components.SheerCompositionGridOverlay
import com.example.ui.components.SheerControlButton
import com.example.ui.components.SheerFlashSelector
import com.example.ui.components.SheerFocusReticleOverlay
import com.example.ui.components.SheerMetadataOverlay
import com.example.ui.components.SheerPhotoThumbnail
import com.example.ui.components.SheerPhysicalLensStrip
import com.example.ui.components.SheerSecondaryControlsBar
import com.example.ui.components.SheerShutterButton
import com.example.ui.components.SheerWordmark
import com.example.ui.theme.SheerColors
import com.example.ui.theme.SheerTheme
import com.example.viewmodel.SheerUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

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
  onSelectPhysicalLens: (PhysicalLensInfo) -> Unit = {},
  onPinchZoom: (Float) -> Unit = onZoomChange,
  onSelectCompositionGrid: (CompositionGridMode) -> Unit = {},
  onCycleGoldenSpiralOrientation: () -> Unit = {},
  onSelectCaptureResolution: (String) -> Unit = {},
  onViewfinderFocusTap: (viewX: Float, viewY: Float, normalizedX: Float, normalizedY: Float) -> Unit = { _, _, _, _ -> },
  onViewfinderFocusLongPress: (viewX: Float, viewY: Float, normalizedX: Float, normalizedY: Float) -> Unit = { _, _, _, _ -> },
  onSelectWhiteBalance: (WhiteBalancePreset) -> Unit = {},
  onSelectManualIso: (Int?) -> Unit = {},
  onSelectManualShutterSpeed: (Long?) -> Unit = {},
  onResetManualSettings: () -> Unit = {},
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
      delay(2400L)
      onClearStatus()
    }
  }

  val bound = bindState as? CameraBindState.Bound
  val availableLensFacings by cameraController.availableLensFacings.collectAsStateWithLifecycle()
  val oppositeFacing =
    if (uiState.lensFacing == CameraLensFacing.REAR) CameraLensFacing.FRONT
    else CameraLensFacing.REAR
  val isOppositeLensAvailable =
    when (bindState) {
      is CameraBindState.Bound -> oppositeFacing in bindState.availableLensFacings
      is CameraBindState.Unavailable -> oppositeFacing in availableLensFacings
      CameraBindState.Idle, CameraBindState.Binding -> false
    }
  val effectiveFlash = uiState.effectiveFlashState(bound?.effectiveHasFlash ?: false)
  val latestZoomRatio by rememberUpdatedState(uiState.zoomRatio)
  val latestOnPinchZoom by rememberUpdatedState(onPinchZoom)
  val latestOnZoomSettled by rememberUpdatedState(onZoomChange)
  val latestOnFocusTap by rememberUpdatedState(onViewfinderFocusTap)
  val latestOnFocusLongPress by rememberUpdatedState(onViewfinderFocusLongPress)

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
          effectiveFlash = effectiveFlash,
          isFlashExpanded = uiState.isFlashExpanded,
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

          val isBound = bound != null
          val zoomBounds =
            ZoomLimits.resolveBounds(
              reportedMinZoom = bound?.minZoom ?: ZoomLimits.DEFAULT_MIN_ZOOM,
              reportedMaxZoom = bound?.maxZoom ?: ZoomLimits.DEFAULT_MAX_ZOOM,
            )
          val minZoom = zoomBounds.minZoom
          val maxZoom = zoomBounds.maxZoom
          val zoomAdjustable = zoomBounds.isAdjustable

          Box(
            modifier =
              viewfinderModifier
                .clip(SheerTheme.radius.smallShape)
                .background(SheerColors.PrimaryGraphite)
                .border(0.75.dp, SheerColors.Slate.copy(alpha = 0.65f), SheerTheme.radius.smallShape)
                .pointerInput(isBound, minZoom, maxZoom, zoomAdjustable) {
                  if (!isBound) return@pointerInput
                  val touchSlop = viewConfiguration.touchSlop
                  val longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis
                  awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downPos = down.position
                    val downTimeMs = down.uptimeMillis
                    var lastEventTimeMs = downTimeMs
                    var gestureZoom = latestZoomRatio
                    var didPinch = false
                    var canceledAsMultiTouch = false
                    var canceledAsDrag = false
                    var longPressTriggered = false
                    var anyPressed = true

                    while (anyPressed) {
                      val elapsed = (lastEventTimeMs - downTimeMs).coerceAtLeast(0L)
                      val waitForLongPress =
                        !canceledAsMultiTouch && !canceledAsDrag && !longPressTriggered
                      val event =
                        if (waitForLongPress) {
                          val remaining = (longPressTimeoutMs - elapsed).coerceAtLeast(1L)
                          withTimeoutOrNull(remaining) { awaitPointerEvent() }
                        } else {
                          awaitPointerEvent()
                        }

                      if (event == null) {
                        if (waitForLongPress && size.width > 0 && size.height > 0) {
                          longPressTriggered = true
                          latestOnFocusLongPress(
                            downPos.x,
                            downPos.y,
                            (downPos.x / size.width).coerceIn(0f, 1f),
                            (downPos.y / size.height).coerceIn(0f, 1f),
                          )
                        }
                        continue
                      }
                      event.changes.firstOrNull()?.let { first ->
                        if (first.uptimeMillis > lastEventTimeMs) {
                          lastEventTimeMs = first.uptimeMillis
                        }
                      }

                      val pressedCount = event.changes.count { it.pressed }
                      anyPressed = pressedCount > 0
                      if (pressedCount >= 2) {
                        canceledAsMultiTouch = true
                        if (zoomAdjustable) {
                          val zoomFactor = event.calculateZoom()
                          if (zoomFactor != 1f && zoomFactor.isFinite()) {
                            didPinch = true
                            gestureZoom = (gestureZoom * zoomFactor).coerceIn(minZoom, maxZoom)
                            latestOnPinchZoom(gestureZoom)
                            event.changes.forEach { it.consume() }
                          }
                        }
                      } else if (pressedCount == 1 && !canceledAsMultiTouch && !canceledAsDrag) {
                        val moved = (event.changes.first().position - downPos).getDistance()
                        if (moved > touchSlop) {
                          canceledAsDrag = true
                        }
                      }
                    }

                    if (didPinch) {
                      latestOnZoomSettled(gestureZoom)
                    } else if (
                      !canceledAsMultiTouch &&
                      !canceledAsDrag &&
                      !longPressTriggered &&
                      size.width > 0 &&
                      size.height > 0
                    ) {
                      latestOnFocusTap(
                        downPos.x,
                        downPos.y,
                        (downPos.x / size.width).coerceIn(0f, 1f),
                        (downPos.y / size.height).coerceIn(0f, 1f),
                      )
                    }
                  }
                }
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
                preferredCaptureResolutionKey = settings.preferredCaptureResolution,
                isLandscape = isLandscape,
                onCancelPendingTimer = onCancelPendingTimer,
              )

              if (bound != null && settings.compositionGrid.isVisible) {
                SheerCompositionGridOverlay(
                  mode = settings.compositionGrid,
                  goldenSpiralOrientation = settings.goldenSpiralOrientation,
                  modifier = Modifier.fillMaxSize(),
                )
              }

              if (bound != null) {
                SheerFocusReticleOverlay(
                  focusState = uiState.focusIndicator,
                  modifier = Modifier.fillMaxSize(),
                )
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

            Column(
              modifier =
                Modifier
                  .align(Alignment.BottomCenter)
                  .padding(bottom = SheerTheme.spacing.dp12),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(SheerTheme.spacing.dp8),
            ) {
              if (bound != null && bound.availableRearLenses.size > 1) {
                SheerPhysicalLensStrip(
                  lenses = bound.availableRearLenses,
                  activeLensId =
                    if (bound.hasLogicalSubCameraSwitch) bound.activePhysicalCamera.matchedLensId
                    else bound.activeLens?.cameraId,
                  currentZoomRatio = uiState.zoomRatio,
                  lensFacing = uiState.lensFacing,
                  enabled = !uiState.isCapturing,
                  onSelectLens = onSelectPhysicalLens,
                  activePhysicalCamera = bound.activePhysicalCamera,
                )
              }
              SheerMetadataOverlay(
                presetCode = uiState.selectedPreset.code,
                aspectRatioLabel = uiState.aspectRatio.label,
                zoomRatio = uiState.zoomRatio,
                exposureEv = uiState.exposureEv,
                timerLabel =
                  if (uiState.timerOption != TimerOption.OFF) uiState.timerOption.label else null,
              )
            }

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
          SheerSecondaryControlsBar(
            uiState = uiState,
            settings = settings,
            bindState = bindState,
            onToggleSecondaryPanel = onToggleSecondaryPanel,
            onZoomChange = onZoomChange,
            onExposureChange = onExposureChange,
            onTimerSelected = onTimerSelected,
            onAspectRatioSelected = onAspectRatioSelected,
            onSelectCompositionGrid = onSelectCompositionGrid,
            onCycleGoldenSpiralOrientation = onCycleGoldenSpiralOrientation,
            onSelectCaptureResolution = onSelectCaptureResolution,
            onSelectWhiteBalance = onSelectWhiteBalance,
            onSelectManualIso = onSelectManualIso,
            onSelectManualShutterSpeed = onSelectManualShutterSpeed,
            onResetManualSettings = onResetManualSettings,
          )

          Spacer(modifier = Modifier.height(SheerTheme.spacing.dp8))

          CameraBottomDock(
            uiState = uiState,
            isCameraBound = bindState is CameraBindState.Bound,
            isOppositeLensAvailable = isOppositeLensAvailable,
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
  effectiveFlash: EffectiveFlashState,
  isFlashExpanded: Boolean,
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
        currentMode = effectiveFlash.effectiveMode,
        onModeSelected = onSelectFlashMode,
        expanded = isFlashExpanded && effectiveFlash.isControlEnabled,
        onToggleExpand = onToggleFlashExpanded,
        enabled = effectiveFlash.isControlEnabled,
        allowedModes = effectiveFlash.allowedModes,
        unavailableReason = effectiveFlash.unavailableReason,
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
  preferredCaptureResolutionKey: String,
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

  LaunchedEffect(
    lifecycleOwner,
    uiState.lensFacing,
    uiState.selectedRearCameraId,
    uiState.aspectRatio.cameraXAspectRatio,
    preferredCaptureResolutionKey,
    isLandscape,
  ) {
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
      selectedRearCameraId = uiState.selectedRearCameraId,
      preferredCaptureResolutionKey = preferredCaptureResolutionKey,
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
private fun CameraBottomDock(
  uiState: SheerUiState,
  isCameraBound: Boolean,
  isOppositeLensAvailable: Boolean,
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
        enabled = uiState.hasCameraPermission && !uiState.isCapturing && isOppositeLensAvailable,
        testTag = "switch_camera_button",
      )
    }
  }
}
