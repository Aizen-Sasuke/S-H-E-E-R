package com.example.camera

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Range
import android.util.Rational
import android.view.Surface
import java.lang.ref.WeakReference
import java.util.concurrent.Executor
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.SheerGlPreviewProcessor
import com.example.imaging.SheerImagingProfiles
import com.example.imaging.SheerPreviewCameraEffect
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
    val previewEffectActive: Boolean = false,
  ) : CameraBindState

  data class Unavailable(val reason: String) : CameraBindState
}

data class CameraBindConfig(
  val lensFacing: CameraLensFacing,
  val aspectRatio: AspectRatioOption,
  val displayRotation: Int,
  val isLandscape: Boolean,
)

internal interface CameraSessionHandle {
  val minZoom: Float
  val maxZoom: Float
  val hasFlash: Boolean
  val exposureRange: Range<Int>
  val exposureStepEv: Float
  val previewEffectActive: Boolean

  fun setFlashMode(flashMode: FlashMode)

  fun setTargetRotation(rotation: Int)

  fun applyZoom(zoomRatio: Float)

  fun applyExposureEv(targetEv: Float)

  fun setImagingProfile(profile: ImagingProfileSpec)

  fun release()

  fun takePicture(
    outputOptions: ImageCapture.OutputFileOptions,
    onSuccess: (Uri?) -> Unit,
    onError: (String) -> Unit,
  )
}

internal interface CameraProviderHandle {
  fun hasCamera(lensFacing: CameraLensFacing): Boolean

  fun unbindAll()

  fun bind(
    lifecycleOwner: LifecycleOwner,
    surfaceProvider: Preview.SurfaceProvider?,
    config: CameraBindConfig,
    flashMode: FlashMode,
    imagingProfile: ImagingProfileSpec,
    usePreviewEffect: Boolean = true,
    onPreviewEffectError: (Throwable) -> Unit,
  ): CameraSessionHandle
}

internal interface CameraBackend {
  fun requestProvider(
    onSuccess: (CameraProviderHandle) -> Unit,
    onError: (Throwable) -> Unit,
  )
}

/**
 * Lifecycle-safe CameraX integration point for SHEER.
 * Guards against out-of-order async initialization, stale references, and disposal races,
 * and updates live-preview imaging profiles without restarting the physical camera.
 */
class SheerCameraController internal constructor(
  private val backend: CameraBackend,
  private val mainExecutor: Executor = defaultMainExecutor(),
) {

  constructor(context: Context) : this(CameraXBackend(context.applicationContext))

  private val _bindState = MutableStateFlow<CameraBindState>(CameraBindState.Idle)
  val bindState: StateFlow<CameraBindState> = _bindState.asStateFlow()

  private val _previewEffectNotice = MutableStateFlow<String?>(null)
  val previewEffectNotice: StateFlow<String?> = _previewEffectNotice.asStateFlow()

  private var bindGeneration: Long = 0L
  private var activeConfig: CameraBindConfig? = null
  private var pendingConfig: CameraBindConfig? = null
  private var activeProvider: CameraProviderHandle? = null
  private var activeSession: CameraSessionHandle? = null
  private var previewEffectDisabled: Boolean = false
  private var lastLifecycleOwnerRef: WeakReference<LifecycleOwner>? = null
  private var lastPreviewViewRef: WeakReference<PreviewView?>? = null

  private var observedLifecycle: Lifecycle? = null
  private val lifecycleObserver = LifecycleEventObserver { _, event ->
    if (event == Lifecycle.Event.ON_DESTROY) {
      unbind()
    }
  }

  private var latestFlashMode: FlashMode = FlashMode.OFF
  private var latestZoomRatio: Float = 1.0f
  private var latestExposureEv: Float = 0.0f
  private var latestImagingProfile: ImagingProfileSpec = SheerImagingProfiles.Neutral

  fun bindToLifecycle(
    lifecycleOwner: LifecycleOwner,
    previewView: PreviewView?,
    lensFacing: CameraLensFacing,
    aspectRatio: AspectRatioOption,
    flashMode: FlashMode,
    zoomRatio: Float,
    exposureEv: Float,
    displayRotation: Int = previewView?.display?.rotation ?: Surface.ROTATION_0,
    isLandscape: Boolean = false,
  ) {
    latestFlashMode = flashMode
    latestZoomRatio = zoomRatio
    latestExposureEv = exposureEv

    val config =
      CameraBindConfig(
        lensFacing = lensFacing,
        aspectRatio = aspectRatio,
        displayRotation = displayRotation,
        isLandscape = isLandscape,
      )

    if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) {
      unbind()
      return
    }

    val currentState = _bindState.value
    val sameLifecycle = observedLifecycle === lifecycleOwner.lifecycle
    if (sameLifecycle &&
      ((currentState is CameraBindState.Bound && activeConfig == config && activeSession != null) ||
        (currentState is CameraBindState.Binding && pendingConfig == config))
    ) {
      return
    }

    attachLifecycleObserver(lifecycleOwner.lifecycle)
    lastLifecycleOwnerRef = WeakReference(lifecycleOwner)
    lastPreviewViewRef = WeakReference(previewView)

    val requestGeneration = ++bindGeneration
    val requestedPreviewEffect = !previewEffectDisabled
    pendingConfig = config
    activeConfig = null
    activeSession?.release()
    activeSession = null
    _bindState.value = CameraBindState.Binding

    backend.requestProvider(
      onSuccess = { provider ->
        if (requestGeneration != bindGeneration) {
          return@requestProvider
        }
        if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) {
          pendingConfig = null
          _bindState.value = CameraBindState.Idle
          return@requestProvider
        }

        try {
          activeProvider = provider
          if (!provider.hasCamera(config.lensFacing)) {
            pendingConfig = null
            _bindState.value =
              CameraBindState.Unavailable("No matching camera hardware available on this device.")
            return@requestProvider
          }

          provider.unbindAll()
          var isBindCallInProgress = true
          var deferredBindTimeError: Throwable? = null
          val session =
            provider.bind(
              lifecycleOwner = lifecycleOwner,
              surfaceProvider = previewView?.surfaceProvider,
              config = config,
              flashMode = latestFlashMode,
              imagingProfile = latestImagingProfile,
              usePreviewEffect = requestedPreviewEffect,
              onPreviewEffectError = { error ->
                if (isBindCallInProgress) {
                  deferredBindTimeError = error
                } else {
                  mainExecutor.execute {
                    handleAsyncPreviewEffectFailure(
                      failedGeneration = requestGeneration,
                      error = error,
                    )
                  }
                }
              },
            )
          isBindCallInProgress = false

          if (requestGeneration != bindGeneration) {
            session.release()
            provider.unbindAll()
            return@requestProvider
          }

          val syncError = deferredBindTimeError
          if (syncError != null) {
            previewEffectDisabled = true
            _previewEffectNotice.value =
              syncError.localizedMessage ?: "Live preview effect unavailable on this GPU."
            if (session.previewEffectActive) {
              session.release()
              val fallbackGeneration = ++bindGeneration
              bindFallbackSessionOnProvider(
                provider = provider,
                lifecycleOwner = lifecycleOwner,
                previewView = previewView,
                config = config,
                expectedGeneration = fallbackGeneration,
              )
              return@requestProvider
            }
          } else if (requestedPreviewEffect && !session.previewEffectActive) {
            previewEffectDisabled = true
          }

          finalizeBoundSession(session, config)
        } catch (t: Throwable) {
          if (requestGeneration == bindGeneration) {
            pendingConfig = null
            activeConfig = null
            activeSession?.release()
            activeSession = null
            _bindState.value =
              CameraBindState.Unavailable(
                t.localizedMessage ?: "CameraX initialization unavailable.",
              )
          }
        }
      },
      onError = { t ->
        if (requestGeneration == bindGeneration) {
          pendingConfig = null
          activeConfig = null
          activeSession?.release()
          activeSession = null
          _bindState.value =
            CameraBindState.Unavailable(
              t.localizedMessage ?: "CameraX initialization unavailable.",
            )
        }
      },
    )
  }

  private fun finalizeBoundSession(session: CameraSessionHandle, config: CameraBindConfig) {
    activeSession = session
    activeConfig = config
    pendingConfig = null

    session.setFlashMode(latestFlashMode)
    session.setImagingProfile(latestImagingProfile)
    session.applyZoom(latestZoomRatio.coerceIn(session.minZoom, session.maxZoom))
    session.applyExposureEv(latestExposureEv)

    _bindState.value =
      CameraBindState.Bound(
        minZoom = session.minZoom,
        maxZoom = session.maxZoom,
        hasFlash = session.hasFlash,
        exposureRange = session.exposureRange,
        exposureStepEv = session.exposureStepEv,
        previewEffectActive = session.previewEffectActive,
      )
  }

  private fun handleAsyncPreviewEffectFailure(
    failedGeneration: Long,
    error: Throwable,
  ) {
    if (failedGeneration != bindGeneration) {
      return
    }
    val currentConfig = activeConfig ?: pendingConfig
    val currentProvider = activeProvider
    val lifecycleOwner = lastLifecycleOwnerRef?.get()
    val previewView = lastPreviewViewRef?.get()

    previewEffectDisabled = true
    _previewEffectNotice.value =
      error.localizedMessage ?: "Live preview effect unavailable on this GPU."

    activeSession?.release()
    activeSession = null
    activeConfig = null

    if (lifecycleOwner == null ||
      lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED ||
      currentConfig == null ||
      currentProvider == null
    ) {
      unbind()
      return
    }

    val fallbackGeneration = ++bindGeneration
    pendingConfig = currentConfig
    _bindState.value = CameraBindState.Binding

    bindFallbackSessionOnProvider(
      provider = currentProvider,
      lifecycleOwner = lifecycleOwner,
      previewView = previewView,
      config = currentConfig,
      expectedGeneration = fallbackGeneration,
    )
  }

  private fun bindFallbackSessionOnProvider(
    provider: CameraProviderHandle,
    lifecycleOwner: LifecycleOwner,
    previewView: PreviewView?,
    config: CameraBindConfig,
    expectedGeneration: Long,
  ) {
    try {
      if (expectedGeneration != bindGeneration) return
      if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) {
        pendingConfig = null
        _bindState.value = CameraBindState.Idle
        return
      }
      provider.unbindAll()
      val fallbackSession =
        provider.bind(
          lifecycleOwner = lifecycleOwner,
          surfaceProvider = previewView?.surfaceProvider,
          config = config,
          flashMode = latestFlashMode,
          imagingProfile = latestImagingProfile,
          usePreviewEffect = false,
          onPreviewEffectError = {},
        )
      if (expectedGeneration != bindGeneration) {
        fallbackSession.release()
        provider.unbindAll()
        return
      }
      finalizeBoundSession(fallbackSession, config)
    } catch (t: Throwable) {
      if (expectedGeneration == bindGeneration) {
        pendingConfig = null
        activeConfig = null
        activeSession?.release()
        activeSession = null
        _bindState.value =
          CameraBindState.Unavailable(
            t.localizedMessage ?: "CameraX initialization unavailable.",
          )
      }
    }
  }

  fun setImagingProfile(profile: ImagingProfileSpec) {
    latestImagingProfile = profile
    activeSession?.setImagingProfile(profile)
  }

  fun currentImagingProfile(): ImagingProfileSpec = latestImagingProfile

  fun setFlashMode(flashMode: FlashMode) {
    latestFlashMode = flashMode
    activeSession?.setFlashMode(flashMode)
  }

  fun updateTargetRotation(rotation: Int) {
    activeSession?.setTargetRotation(rotation)
  }

  fun applyZoom(zoomRatio: Float) {
    latestZoomRatio = zoomRatio
    val session = activeSession ?: return
    session.applyZoom(zoomRatio.coerceIn(session.minZoom, session.maxZoom))
  }

  fun applyExposureEv(targetEv: Float) {
    latestExposureEv = targetEv
    activeSession?.applyExposureEv(targetEv)
  }

  fun capturePhoto(
    outputOptions: ImageCapture.OutputFileOptions,
    onSuccess: (Uri?) -> Unit,
    onError: (String) -> Unit,
  ) {
    val session = activeSession
    if (session == null || _bindState.value !is CameraBindState.Bound) {
      onError("Camera is not ready for capture.")
      return
    }
    session.takePicture(outputOptions, onSuccess, onError)
  }

  fun unbind() {
    bindGeneration++
    pendingConfig = null
    activeConfig = null
    activeSession?.release()
    activeSession = null
    lastLifecycleOwnerRef = null
    lastPreviewViewRef = null
    observedLifecycle?.removeObserver(lifecycleObserver)
    observedLifecycle = null
    runCatching { activeProvider?.unbindAll() }
    _bindState.value = CameraBindState.Idle
  }

  private fun attachLifecycleObserver(lifecycle: Lifecycle) {
    if (observedLifecycle === lifecycle) return
    observedLifecycle?.removeObserver(lifecycleObserver)
    observedLifecycle = lifecycle
    lifecycle.addObserver(lifecycleObserver)
  }
}

private fun defaultMainExecutor(): Executor = Executor { runnable ->
  if (Looper.myLooper() == Looper.getMainLooper()) {
    runnable.run()
  } else {
    Handler(Looper.getMainLooper()).post(runnable)
  }
}

private class CameraXBackend(private val appContext: Context) : CameraBackend {
  override fun requestProvider(
    onSuccess: (CameraProviderHandle) -> Unit,
    onError: (Throwable) -> Unit,
  ) {
    val providerFuture = ProcessCameraProvider.getInstance(appContext)
    providerFuture.addListener(
      {
        try {
          val provider = providerFuture.get()
          onSuccess(CameraXProviderHandle(appContext, provider))
        } catch (t: Throwable) {
          onError(t)
        }
      },
      ContextCompat.getMainExecutor(appContext),
    )
  }
}

private class CameraXProviderHandle(
  private val appContext: Context,
  private val provider: ProcessCameraProvider,
) : CameraProviderHandle {

  override fun hasCamera(lensFacing: CameraLensFacing): Boolean =
    provider.hasCamera(lensFacing.toSelector())

  override fun unbindAll() {
    provider.unbindAll()
  }

  override fun bind(
    lifecycleOwner: LifecycleOwner,
    surfaceProvider: Preview.SurfaceProvider?,
    config: CameraBindConfig,
    flashMode: FlashMode,
    imagingProfile: ImagingProfileSpec,
    usePreviewEffect: Boolean,
    onPreviewEffectError: (Throwable) -> Unit,
  ): CameraSessionHandle {
    val resolutionSelector =
      ResolutionSelector.Builder()
        .setAspectRatioStrategy(
          AspectRatioStrategy(
            config.aspectRatio.cameraXAspectRatio,
            AspectRatioStrategy.FALLBACK_RULE_AUTO,
          ),
        )
        .build()

    val viewPortRational =
      if (config.aspectRatio == AspectRatioOption.RATIO_1_1) {
        Rational(1, 1)
      } else if (config.isLandscape) {
        Rational(config.aspectRatio.portraitHeightUnits, config.aspectRatio.portraitWidthUnits)
      } else {
        Rational(config.aspectRatio.portraitWidthUnits, config.aspectRatio.portraitHeightUnits)
      }

    val viewPort =
      ViewPort.Builder(viewPortRational, config.displayRotation)
        .setScaleType(ViewPort.FILL_CENTER)
        .build()

    fun buildPreview(): Preview =
      Preview.Builder()
        .setResolutionSelector(resolutionSelector)
        .setTargetRotation(config.displayRotation)
        .build()
        .also { it.surfaceProvider = surfaceProvider }

    fun buildImageCapture(): ImageCapture =
      ImageCapture.Builder()
        .setResolutionSelector(resolutionSelector)
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
        .setFlashMode(flashMode.cameraXMode)
        .setTargetRotation(config.displayRotation)
        .build()

    fun bindWithoutEffect(): CameraSessionHandle {
      val preview = buildPreview()
      val imageCapture = buildImageCapture()
      val fallbackGroup =
        UseCaseGroup.Builder()
          .addUseCase(preview)
          .addUseCase(imageCapture)
          .setViewPort(viewPort)
          .build()

      val camera =
        provider.bindToLifecycle(
          lifecycleOwner,
          config.lensFacing.toSelector(),
          fallbackGroup,
        )
      return CameraXSessionHandle(appContext, camera, imageCapture, previewProcessor = null)
    }

    if (!usePreviewEffect) {
      return bindWithoutEffect()
    }

    val glProcessor = SheerGlPreviewProcessor(imagingProfile, onPreviewEffectError)
    val previewEffect = SheerPreviewCameraEffect(glProcessor)

    return try {
      val preview = buildPreview()
      val imageCapture = buildImageCapture()
      val groupWithEffect =
        UseCaseGroup.Builder()
          .addUseCase(preview)
          .addUseCase(imageCapture)
          .setViewPort(viewPort)
          .addEffect(previewEffect)
          .build()

      val camera =
        provider.bindToLifecycle(
          lifecycleOwner,
          config.lensFacing.toSelector(),
          groupWithEffect,
        )
      CameraXSessionHandle(appContext, camera, imageCapture, glProcessor)
    } catch (effectFailure: Throwable) {
      // Graceful GPU / CameraEffect fallback so camera remains operational on unsupported devices.
      glProcessor.notifyExternalError(effectFailure)
      provider.unbindAll()
      bindWithoutEffect()
    }
  }

  private fun CameraLensFacing.toSelector(): CameraSelector =
    when (this) {
      CameraLensFacing.REAR -> CameraSelector.DEFAULT_BACK_CAMERA
      CameraLensFacing.FRONT -> CameraSelector.DEFAULT_FRONT_CAMERA
    }
}

private class CameraXSessionHandle(
  private val appContext: Context,
  private val camera: Camera,
  private val imageCapture: ImageCapture,
  private val previewProcessor: SheerGlPreviewProcessor?,
) : CameraSessionHandle {

  override val minZoom: Float
    get() = camera.cameraInfo.zoomState.value?.minZoomRatio ?: 1f

  override val maxZoom: Float
    get() = camera.cameraInfo.zoomState.value?.maxZoomRatio ?: 4f

  override val hasFlash: Boolean
    get() = camera.cameraInfo.hasFlashUnit()

  override val exposureRange: Range<Int>
    get() {
      val state = camera.cameraInfo.exposureState
      return if (state.isExposureCompensationSupported) state.exposureCompensationRange else Range(0, 0)
    }

  override val exposureStepEv: Float
    get() = camera.cameraInfo.exposureState.exposureCompensationStep.toFloat()

  override val previewEffectActive: Boolean
    get() = previewProcessor?.isActiveAndHealthy() == true

  override fun setFlashMode(flashMode: FlashMode) {
    imageCapture.flashMode = flashMode.cameraXMode
  }

  override fun setTargetRotation(rotation: Int) {
    imageCapture.targetRotation = rotation
  }

  override fun applyZoom(zoomRatio: Float) {
    camera.cameraControl.setZoomRatio(zoomRatio.coerceIn(minZoom, maxZoom))
  }

  override fun applyExposureEv(targetEv: Float) {
    val exposureState = camera.cameraInfo.exposureState
    if (!exposureState.isExposureCompensationSupported) return
    val step = exposureState.exposureCompensationStep.toFloat()
    if (step <= 0f) return
    val range = exposureState.exposureCompensationRange
    val index = (targetEv / step).roundToInt().coerceIn(range.lower, range.upper)
    camera.cameraControl.setExposureCompensationIndex(index)
  }

  override fun setImagingProfile(profile: ImagingProfileSpec) {
    previewProcessor?.updateProfile(profile)
  }

  override fun release() {
    previewProcessor?.release()
  }

  override fun takePicture(
    outputOptions: ImageCapture.OutputFileOptions,
    onSuccess: (Uri?) -> Unit,
    onError: (String) -> Unit,
  ) {
    imageCapture.takePicture(
      outputOptions,
      ContextCompat.getMainExecutor(appContext),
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
}
