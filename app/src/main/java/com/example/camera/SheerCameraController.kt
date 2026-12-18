package com.example.camera

import android.content.Context
import android.net.Uri
import android.util.Range
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.FlashMode
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface CameraBindState {
  data object Idle : CameraBindState

  data object Binding : CameraBindState

  data class Bound(
    val minZoom: Float,
    val maxZoom: Float,
    val hasFlash: Boolean,
    val exposureRange: Range<Int>,
    val exposureStepEv: Float,
  ) : CameraBindState

  data class Unavailable(val reason: String) : CameraBindState
}

/**
 * Lifecycle-safe CameraX integration point for SHEER.
 * Never simulates capture or generates fake preview frames when hardware is unavailable.
 */
class SheerCameraController(private val context: Context) {

  private val _bindState = MutableStateFlow<CameraBindState>(CameraBindState.Idle)
  val bindState: StateFlow<CameraBindState> = _bindState.asStateFlow()

  private var cameraProvider: ProcessCameraProvider? = null
  private var boundCamera: Camera? = null
  private var imageCapture: ImageCapture? = null

  fun bindToLifecycle(
    lifecycleOwner: LifecycleOwner,
    previewView: PreviewView,
    lensFacing: CameraLensFacing,
    aspectRatio: AspectRatioOption,
    flashMode: FlashMode,
    zoomRatio: Float,
    exposureEv: Float,
  ) {
    _bindState.value = CameraBindState.Binding
    val providerFuture = ProcessCameraProvider.getInstance(context)
    providerFuture.addListener(
      {
        try {
          val provider = providerFuture.get()
          cameraProvider = provider

          val selector =
            when (lensFacing) {
              CameraLensFacing.REAR -> CameraSelector.DEFAULT_BACK_CAMERA
              CameraLensFacing.FRONT -> CameraSelector.DEFAULT_FRONT_CAMERA
            }

          if (!provider.hasCamera(selector)) {
            _bindState.value =
              CameraBindState.Unavailable("No matching camera hardware available on this device.")
            return@addListener
          }

          val resolutionSelector =
            ResolutionSelector.Builder()
              .setAspectRatioStrategy(
                AspectRatioStrategy(
                  aspectRatio.cameraXAspectRatio,
                  AspectRatioStrategy.FALLBACK_RULE_AUTO,
                ),
              )
              .build()

          val preview =
            Preview.Builder()
              .setResolutionSelector(resolutionSelector)
              .build()
              .also { it.surfaceProvider = previewView.surfaceProvider }

          val rotation = previewView.display?.rotation ?: android.view.Surface.ROTATION_0
          val capture =
            ImageCapture.Builder()
              .setResolutionSelector(resolutionSelector)
              .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
              .setFlashMode(flashMode.cameraXMode)
              .setTargetRotation(rotation)
              .build()

          provider.unbindAll()
          val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, capture)
          boundCamera = camera
          imageCapture = capture

          val zoomState = camera.cameraInfo.zoomState.value
          val minZoom = zoomState?.minZoomRatio ?: 1f
          val maxZoom = zoomState?.maxZoomRatio ?: 4f
          val exposureState = camera.cameraInfo.exposureState
          val expRange =
            if (exposureState.isExposureCompensationSupported) {
              exposureState.exposureCompensationRange
            } else {
              Range(0, 0)
            }
          val expStep = exposureState.exposureCompensationStep.toFloat()

          applyZoom(zoomRatio.coerceIn(minZoom, maxZoom))
          applyExposureEv(exposureEv)

          _bindState.value =
            CameraBindState.Bound(
              minZoom = minZoom,
              maxZoom = maxZoom,
              hasFlash = camera.cameraInfo.hasFlashUnit(),
              exposureRange = expRange,
              exposureStepEv = expStep,
            )
        } catch (t: Throwable) {
          _bindState.value =
            CameraBindState.Unavailable(
              t.localizedMessage ?: "CameraX initialization unavailable.",
            )
        }
      },
      ContextCompat.getMainExecutor(context),
    )
  }

  fun setFlashMode(flashMode: FlashMode) {
    imageCapture?.flashMode = flashMode.cameraXMode
  }

  fun applyZoom(zoomRatio: Float) {
    val camera = boundCamera ?: return
    val zoomState = camera.cameraInfo.zoomState.value
    val min = zoomState?.minZoomRatio ?: 1f
    val max = zoomState?.maxZoomRatio ?: 4f
    camera.cameraControl.setZoomRatio(zoomRatio.coerceIn(min, max))
  }

  fun applyExposureEv(targetEv: Float) {
    val camera = boundCamera ?: return
    val exposureState = camera.cameraInfo.exposureState
    if (!exposureState.isExposureCompensationSupported) return
    val step = exposureState.exposureCompensationStep.toFloat()
    if (step <= 0f) return
    val range = exposureState.exposureCompensationRange
    val index = (targetEv / step).roundToInt().coerceIn(range.lower, range.upper)
    camera.cameraControl.setExposureCompensationIndex(index)
  }

  fun capturePhoto(
    outputOptions: ImageCapture.OutputFileOptions,
    onSuccess: (Uri?) -> Unit,
    onError: (String) -> Unit,
  ) {
    val capture = imageCapture
    if (capture == null) {
      onError("Camera capture pipeline is not bound.")
      return
    }
    capture.takePicture(
      outputOptions,
      ContextCompat.getMainExecutor(context),
      object : ImageCapture.OnImageSavedCallback {
        override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
          onSuccess(outputFileResults.savedUri)
        }

        override fun onError(exception: ImageCaptureException) {
          onError(exception.localizedMessage ?: "Capture failed")
        }
      },
    )
  }

  fun unbind() {
    cameraProvider?.unbindAll()
    boundCamera = null
    imageCapture = null
    _bindState.value = CameraBindState.Idle
  }
}
