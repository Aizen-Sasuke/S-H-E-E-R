package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.feedback.AndroidViewHapticBackend
import com.example.feedback.SheerHapticFeedback
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.screens.CameraCollectionScreen
import com.example.ui.screens.CameraScreen
import com.example.ui.screens.GalleryScreen
import com.example.ui.screens.PhotoViewerScreen
import com.example.ui.screens.SettingsScreen
import com.example.viewmodel.SheerViewModel

object SheerRoutes {
  const val CAMERA = "camera"
  const val COLLECTION = "collection"
  const val GALLERY = "gallery"
  const val VIEWER = "viewer/{photoId}"
  const val SETTINGS = "settings"

  fun viewerRoute(photoId: Long): String = "viewer/$photoId"
}

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
    )
    setContent {
      SheerApp()
    }
  }
}

@Composable
fun SheerApp(sheerViewModel: SheerViewModel = viewModel()) {
  val navController = rememberNavController()
  val uiState by sheerViewModel.uiState.collectAsStateWithLifecycle()
  val settings by sheerViewModel.settings.collectAsStateWithLifecycle()
  val bindState by sheerViewModel.cameraBindState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val view = LocalView.current
  val hapticFeedback =
    remember(context, view) {
      SheerHapticFeedback(AndroidViewHapticBackend(context) { view })
    }

  LaunchedEffect(sheerViewModel, hapticFeedback, settings.tactileHaptics) {
    sheerViewModel.hapticEvents.collect { cue ->
      hapticFeedback.perform(cue, settings.tactileHaptics)
    }
  }

  NavHost(
    navController = navController,
    startDestination = SheerRoutes.CAMERA,
    enterTransition = { fadeIn(animationSpec = tween(160)) },
    exitTransition = { fadeOut(animationSpec = tween(140)) },
    popEnterTransition = { fadeIn(animationSpec = tween(160)) },
    popExitTransition = { fadeOut(animationSpec = tween(140)) },
  ) {
    composable(SheerRoutes.CAMERA) {
      CameraScreen(
        uiState = uiState,
        settings = settings,
        bindState = bindState,
        cameraController = sheerViewModel.cameraController,
        onPermissionResult = sheerViewModel::onCameraPermissionResult,
        onToggleFlashExpanded = sheerViewModel::toggleFlashExpanded,
        onSelectFlashMode = sheerViewModel::selectFlashMode,
        onToggleLensFacing = sheerViewModel::toggleLensFacing,
        onSelectPhysicalLens = sheerViewModel::selectPhysicalLens,
        onSelectPreset = sheerViewModel::selectPreset,
        onToggleSecondaryPanel = sheerViewModel::toggleSecondaryPanel,
        onZoomChange = { zoom -> sheerViewModel.setZoomRatio(zoom, force = true) },
        onPinchZoom = { zoom -> sheerViewModel.setZoomRatio(zoom, force = false) },
        onExposureChange = sheerViewModel::setExposureEv,
        onTimerSelected = sheerViewModel::setTimerOption,
        onAspectRatioSelected = sheerViewModel::setAspectRatio,
        onSelectCompositionGrid = sheerViewModel::updateCompositionGrid,
        onCycleGoldenSpiralOrientation = sheerViewModel::cycleGoldenSpiralOrientation,
        onSelectCaptureResolution = sheerViewModel::updatePreferredCaptureResolution,
        onViewfinderFocusTap = sheerViewModel::onViewfinderFocusTap,
        onViewfinderFocusLongPress = sheerViewModel::onViewfinderFocusLongPress,
        onSelectWhiteBalance = sheerViewModel::setWhiteBalance,
        onSelectManualIso = sheerViewModel::setManualIso,
        onSelectManualShutterSpeed = sheerViewModel::setManualShutterSpeed,
        onResetManualSettings = sheerViewModel::resetManualSettings,
        onShutterClick = sheerViewModel::onShutterPressed,
        onCancelPendingTimer = sheerViewModel::cancelPendingTimer,
        onClearStatus = sheerViewModel::clearStatusMessage,
        onOpenCollection = { navController.navigate(SheerRoutes.COLLECTION) },
        onOpenGallery = {
          sheerViewModel.refreshGallery()
          navController.navigate(SheerRoutes.GALLERY)
        },
        onOpenSettings = { navController.navigate(SheerRoutes.SETTINGS) },
      )
    }

    composable(SheerRoutes.COLLECTION) {
      CameraCollectionScreen(
        selectedPresetId = uiState.selectedPresetId,
        favoriteCameraIds = uiState.favoriteCameraIds,
        onToggleFavoriteCamera = sheerViewModel::toggleFavoriteCamera,
        onSelectPreset = { preset ->
          sheerViewModel.selectPreset(preset)
          navController.popBackStack()
        },
        onNavigateBack = { navController.popBackStack() },
      )
    }

    composable(SheerRoutes.GALLERY) {
      GalleryScreen(
        photos = uiState.photos,
        isLoading = uiState.isGalleryLoading,
        ivorySurface = settings.ivoryGallerySurface,
        favoritePhotoUris = uiState.favoritePhotoUris,
        selectedPhotoIds = uiState.selectedPhotoIds,
        isBulkDeleting = uiState.isBulkDeleting,
        galleryNotice = uiState.galleryNotice,
        onPhotoClick = { photo ->
          sheerViewModel.clearGalleryNotice()
          navController.navigate(SheerRoutes.viewerRoute(photo.id))
        },
        onPhotoLongClick = sheerViewModel::enterSelectionMode,
        onTogglePhotoSelection = sheerViewModel::togglePhotoSelection,
        onSelectAll = sheerViewModel::selectAllPhotos,
        onClearSelection = sheerViewModel::clearPhotoSelection,
        onBulkDeleteConfirm = sheerViewModel::deleteSelectedPhotos,
        onDismissNotice = sheerViewModel::clearGalleryNotice,
        onNavigateBack = {
          sheerViewModel.clearPhotoSelection()
          sheerViewModel.clearGalleryNotice()
          navController.popBackStack()
        },
      )
    }

    composable(
      route = SheerRoutes.VIEWER,
      arguments = listOf(navArgument("photoId") { type = NavType.LongType }),
    ) { backStackEntry ->
      val photoId = backStackEntry.arguments?.getLong("photoId")
      val photo = uiState.photos.firstOrNull { it.id == photoId }
      val isFavorite = photo != null && photo.uri.toString() in uiState.favoritePhotoUris
      val viewerState = uiState.viewerState

      LaunchedEffect(photo?.id) {
        sheerViewModel.loadViewerPhoto(photo)
      }
      DisposableEffect(Unit) {
        onDispose {
          sheerViewModel.clearViewerState()
        }
      }

      val comparisonError =
        if (viewerState.originalLoadFailed) {
          stringResource(R.string.viewer_original_load_error)
        } else {
          null
        }

      PhotoViewerScreen(
        photo = photo,
        ivorySurface = settings.ivoryGallerySurface,
        isFavorite = isFavorite,
        onToggleFavorite = sheerViewModel::toggleFavorite,
        errorMessage = uiState.galleryNotice,
        onDismissError = sheerViewModel::clearGalleryNotice,
        captureInfo = viewerState.captureInfo,
        selectedVersion = viewerState.selectedVersion,
        onSelectVersion = sheerViewModel::selectViewerVersion,
        onOriginalLoadFailed = sheerViewModel::onOriginalImageLoadFailed,
        comparisonErrorMessage = comparisonError,
        onDismissComparisonError = sheerViewModel::clearViewerComparisonNotice,
        onDeletePhoto = { target ->
          sheerViewModel.deletePhoto(target) {
            navController.popBackStack()
          }
        },
        onNavigateBack = {
          sheerViewModel.clearGalleryNotice()
          sheerViewModel.clearViewerState()
          navController.popBackStack()
        },
      )
    }

    composable(SheerRoutes.SETTINGS) {
      SettingsScreen(
        settings = settings,
        onUpdateShowGrid = sheerViewModel::updateShowGrid,
        onUpdateCompositionGrid = sheerViewModel::updateCompositionGrid,
        onUpdateGoldenSpiralOrientation = sheerViewModel::updateGoldenSpiralOrientation,
        onUpdatePreferredCaptureResolution = sheerViewModel::updatePreferredCaptureResolution,
        supportedResolutions =
          (bindState as? com.example.camera.CameraBindState.Bound)?.supportedResolutions.orEmpty(),
        activeAspectRatio = uiState.aspectRatio,
        onUpdateTactileHaptics = sheerViewModel::updateTactileHaptics,
        onUpdateShutterSound = sheerViewModel::updateShutterSound,
        isSystemShutterSoundMandatory = sheerViewModel.isSystemShutterSoundMandatory,
        onUpdateShutterBlink = sheerViewModel::updateShutterBlink,
        onUpdateAntiFlickerMode = sheerViewModel::updateAntiFlickerMode,
        onUpdatePhotoSavingMode = sheerViewModel::updatePhotoSavingMode,
        onUpdateDefaultAspectRatio = sheerViewModel::updateDefaultAspectRatio,
        onUpdateIvoryGallerySurface = sheerViewModel::updateIvoryGallerySurface,
        onNavigateBack = { navController.popBackStack() },
      )
    }
  }
}
