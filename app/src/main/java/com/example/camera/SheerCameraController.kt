package com.example.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Range
import android.util.Rational
import android.util.Size
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import com.example.imaging.ImagingProfileSpec
import com.example.imaging.SheerGlPreviewProcessor
import com.example.imaging.SheerImagingProfiles
import com.example.imaging.SheerPreviewCameraEffect
import com.example.model.AntiFlickerMode
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.FlashMode
import com.example.model.LensSwitchStrategy
import com.example.model.PhysicalLensClassifier
import com.example.model.PhysicalLensInfo
import com.example.model.PhysicalLensRole
import com.example.model.ResolvedCaptureResolution
import com.example.model.SheerResolutionResolver
import com.example.model.SupportedResolution
import java.lang.ref.WeakReference
import java.util.concurrent.Executor
import kotlin.math.abs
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
    val availableRearLenses: List<PhysicalLensInfo> = emptyList(),
    val activeLens: PhysicalLensInfo? = null,
    val supportedResolutions: List<SupportedResolution> = emptyList(),
    val resolvedCaptureResolution: ResolvedCaptureResolution? = null,
    val liveZoomRatio: Float = 1.0f,
    val hasLogicalSubCameraSwitch: Boolean = false,
  ) : CameraBindState

  data class Unavailable(val reason: String) : CameraBindState
}

data class CameraBindConfig(
  val lensFacing: CameraLensFacing,
  val aspectRatio: AspectRatioOption,
  val displayRotation: Int,
  val isLandscape: Boolean,
  val selectedRearCameraId: String? = null,
  val preferredCaptureResolutionKey: String = SheerResolutionResolver.PREF_AUTO,
)

internal interface CameraSessionHandle {
  val minZoom: Float
  val maxZoom: Float
  val hasFlash: Boolean
  val exposureRange: Range<Int>
  val exposureStepEv: Float
  val previewEffectActive: Boolean
  val availableRearLenses: List<PhysicalLensInfo>
    get() = emptyList()
  val activeLens: PhysicalLensInfo?
    get() = null
  val supportedResolutions: List<SupportedResolution>
    get() = emptyList()
  val resolvedCaptureResolution: ResolvedCaptureResolution?
    get() = null
  val currentZoomRatio: Float
    get() = 1.0f

  fun observeZoomState(onZoomChanged: (Float) -> Unit) {}

  fun setFlashMode(flashMode: FlashMode)

  fun setAntiFlickerMode(mode: AntiFlickerMode) {}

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
 * updates live-preview imaging profiles without restarting the physical camera, discovers
 * genuine Camera2 JPEG output sizes and rear physical/logical lenses, and synchronizes
 * live CameraX ZoomState back to UI.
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

  private val _liveZoomRatio = MutableStateFlow(1.0f)
  val liveZoomRatio: StateFlow<Float> = _liveZoomRatio.asStateFlow()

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
  private var latestAntiFlickerMode: AntiFlickerMode = AntiFlickerMode.AUTO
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
    selectedRearCameraId: String? = null,
    preferredCaptureResolutionKey: String = SheerResolutionResolver.PREF_AUTO,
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
        selectedRearCameraId = if (lensFacing == CameraLensFacing.REAR) selectedRearCameraId else null,
        preferredCaptureResolutionKey = preferredCaptureResolutionKey,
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

          finalizeBoundSession(session, config, requestGeneration)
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

  private fun finalizeBoundSession(
    session: CameraSessionHandle,
    config: CameraBindConfig,
    generation: Long,
  ) {
    activeSession = session
    activeConfig = config
    pendingConfig = null

    session.setFlashMode(latestFlashMode)
    session.setAntiFlickerMode(latestAntiFlickerMode)
    session.setImagingProfile(latestImagingProfile)
    val clampedZoom = latestZoomRatio.coerceIn(session.minZoom, session.maxZoom)
    latestZoomRatio = clampedZoom
    session.applyZoom(clampedZoom)
    session.applyExposureEv(latestExposureEv)
    _liveZoomRatio.value = clampedZoom

    session.observeZoomState { reportedZoom ->
      if (generation == bindGeneration) {
        val safeZoom = reportedZoom.coerceIn(session.minZoom, session.maxZoom)
        _liveZoomRatio.value = safeZoom
        val current = _bindState.value
        if (current is CameraBindState.Bound && abs(current.liveZoomRatio - safeZoom) > 0.005f) {
          _bindState.value = current.copy(liveZoomRatio = safeZoom)
        }
      }
    }

    val lenses = session.availableRearLenses
    _bindState.value =
      CameraBindState.Bound(
        minZoom = session.minZoom,
        maxZoom = session.maxZoom,
        hasFlash = session.hasFlash,
        exposureRange = session.exposureRange,
        exposureStepEv = session.exposureStepEv,
        previewEffectActive = session.previewEffectActive,
        availableRearLenses = lenses,
        activeLens = session.activeLens,
        supportedResolutions = session.supportedResolutions,
        resolvedCaptureResolution = session.resolvedCaptureResolution,
        liveZoomRatio = clampedZoom,
        hasLogicalSubCameraSwitch = lenses.any { it.isLogicalSubCamera },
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
      finalizeBoundSession(fallbackSession, config, expectedGeneration)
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

  fun setAntiFlickerMode(mode: AntiFlickerMode) {
    latestAntiFlickerMode = mode
    activeSession?.setAntiFlickerMode(mode)
  }

  fun updateTargetRotation(rotation: Int) {
    activeSession?.setTargetRotation(rotation)
  }

  fun applyZoom(zoomRatio: Float) {
    latestZoomRatio = zoomRatio
    val session = activeSession ?: return
    val clamped = zoomRatio.coerceIn(session.minZoom, session.maxZoom)
    session.applyZoom(clamped)
    _liveZoomRatio.value = clamped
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

@OptIn(ExperimentalCamera2Interop::class)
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
    val discoveredRearLenses = discoverRearLenses()
    val targetLens =
      if (config.lensFacing == CameraLensFacing.REAR && config.selectedRearCameraId != null) {
        discoveredRearLenses.firstOrNull { it.cameraId == config.selectedRearCameraId }
      } else {
        null
      }

    val selectedSelector =
      if (config.lensFacing == CameraLensFacing.REAR &&
        targetLens != null &&
        targetLens.switchStrategy == LensSwitchStrategy.CAMERA_SELECTOR
      ) {
        selectorForCameraId(targetLens.cameraId)
      } else {
        config.lensFacing.toSelector()
      }

    val selectedCameraInfo =
      runCatching {
        val matches = selectedSelector.filter(provider.availableCameraInfos)
        matches.firstOrNull()
      }.getOrNull()

    val supportedResolutions =
      selectedCameraInfo?.let { querySupportedJpegSizes(it) } ?: emptyList()

    val resolvedResolution =
      SheerResolutionResolver.resolvePreference(
        preferredKey = config.preferredCaptureResolutionKey,
        supportedSizes = supportedResolutions,
        targetAspectRatio = config.aspectRatio,
      )

    // Keep preview resolution decoupled from capture resolution so high-res stills don't bloat preview.
    val previewResolutionSelector =
      ResolutionSelector.Builder()
        .setAspectRatioStrategy(
          AspectRatioStrategy(
            config.aspectRatio.cameraXAspectRatio,
            AspectRatioStrategy.FALLBACK_RULE_AUTO,
          ),
        )
        .build()

    val captureResolutionSelector =
      ResolutionSelector.Builder()
        .setAspectRatioStrategy(
          AspectRatioStrategy(
            config.aspectRatio.cameraXAspectRatio,
            AspectRatioStrategy.FALLBACK_RULE_AUTO,
          ),
        )
        .apply {
          resolvedResolution.selected?.let { chosen ->
            setResolutionStrategy(
              ResolutionStrategy(
                Size(chosen.width, chosen.height),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
              ),
            )
          }
        }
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
        .setResolutionSelector(previewResolutionSelector)
        .setTargetRotation(config.displayRotation)
        .build()
        .also { it.surfaceProvider = surfaceProvider }

    fun buildImageCapture(): ImageCapture =
      ImageCapture.Builder()
        .setResolutionSelector(captureResolutionSelector)
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
        .setFlashMode(flashMode.cameraXMode)
        .setTargetRotation(config.displayRotation)
        .build()

    val activeLens =
      if (config.lensFacing == CameraLensFacing.REAR) {
        targetLens
          ?: discoveredRearLenses.firstOrNull { it.role == PhysicalLensRole.WIDE }
          ?: discoveredRearLenses.firstOrNull()
      } else {
        null
      }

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
        try {
          provider.bindToLifecycle(lifecycleOwner, selectedSelector, fallbackGroup)
        } catch (selectorFailure: Throwable) {
          if (selectedSelector != config.lensFacing.toSelector()) {
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, config.lensFacing.toSelector(), fallbackGroup)
          } else {
            throw selectorFailure
          }
        }
      return CameraXSessionHandle(
        appContext = appContext,
        camera = camera,
        imageCapture = imageCapture,
        previewProcessor = null,
        availableRearLenses = discoveredRearLenses,
        activeLens = activeLens,
        supportedResolutions = supportedResolutions,
        resolvedCaptureResolution = resolvedResolution,
      )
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
          selectedSelector,
          groupWithEffect,
        )
      CameraXSessionHandle(
        appContext = appContext,
        camera = camera,
        imageCapture = imageCapture,
        previewProcessor = glProcessor,
        availableRearLenses = discoveredRearLenses,
        activeLens = activeLens,
        supportedResolutions = supportedResolutions,
        resolvedCaptureResolution = resolvedResolution,
      )
    } catch (effectFailure: Throwable) {
      // Graceful GPU / CameraEffect fallback so camera remains operational on unsupported devices.
      glProcessor.notifyExternalError(effectFailure)
      provider.unbindAll()
      bindWithoutEffect()
    }
  }

  private fun selectorForCameraId(cameraId: String): CameraSelector =
    CameraSelector.Builder()
      .addCameraFilter { infos ->
        infos.filter { info ->
          runCatching { Camera2CameraInfo.from(info).cameraId == cameraId }.getOrDefault(false)
        }
      }
      .build()

  private fun discoverRearLenses(): List<PhysicalLensInfo> {
    val rearInfos =
      provider.availableCameraInfos.filter { info ->
        runCatching {
          val c2 = Camera2CameraInfo.from(info)
          c2.getCameraCharacteristic(CameraCharacteristics.LENS_FACING) ==
            CameraCharacteristics.LENS_FACING_BACK
        }.getOrDefault(false)
      }
    if (rearInfos.isEmpty()) return emptyList()

    val cameraManager =
      appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager

    data class RawLens(
      val id: String,
      val focalMm: Float?,
      val eqFocalMm: Float?,
      val minFocusDiopters: Float?,
      val hasFlash: Boolean,
      val strategy: LensSwitchStrategy,
    )

    val rawLenses = mutableListOf<RawLens>()
    val seenIds = mutableSetOf<String>()

    // 1. Standalone CameraX rear cameras (direct CameraSelector switching)
    for (info in rearInfos) {
      val c2 = Camera2CameraInfo.from(info)
      val id = c2.cameraId
      if (!seenIds.add(id)) continue
      val focal = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
      val sensorSize = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
      val eq = PhysicalLensClassifier.equivalentFocalLengthMm(focal, sensorSize?.width)
      val minFocus = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
      val hasFlash = c2.getCameraCharacteristic(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
      rawLenses.add(
        RawLens(
          id = id,
          focalMm = focal,
          eqFocalMm = eq,
          minFocusDiopters = minFocus,
          hasFlash = hasFlash,
          strategy = LensSwitchStrategy.CAMERA_SELECTOR,
        ),
      )
    }

    // 2. If only 1 standalone rear camera is exposed on API 28+, inspect logical multi-camera sub-cameras
    if (rawLenses.size == 1 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && cameraManager != null) {
      val logicalInfo = rearInfos.first()
      val logicalId = Camera2CameraInfo.from(logicalInfo).cameraId
      val logicalChars = runCatching { cameraManager.getCameraCharacteristics(logicalId) }.getOrNull()
      val logicalHasFlash = logicalInfo.hasFlashUnit()
      val physicalIds =
        runCatching { logicalChars?.physicalCameraIds ?: emptySet() }.getOrDefault(emptySet())
      if (physicalIds.size >= 2) {
        val logicalZoomRange = logicalInfo.zoomState.value
        val minZoom = logicalZoomRange?.minZoomRatio ?: 0.5f
        val maxZoom = logicalZoomRange?.maxZoomRatio ?: 8.0f
        if (minZoom > maxZoom) {
          // Skip sub-camera expansion if camera reports an inverted zoom range.
        } else {
          rawLenses.clear()
          for (physId in physicalIds) {
            val physChars = runCatching { cameraManager.getCameraCharacteristics(physId) }.getOrNull() ?: continue
            val focal = physChars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            val sensorSize = physChars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val eq = PhysicalLensClassifier.equivalentFocalLengthMm(focal, sensorSize?.width)
            val minFocus = physChars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
            val hasFlash =
              physChars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) ?: logicalHasFlash
            if (eq == null && focal == null) continue
            rawLenses.add(
              RawLens(
                id = physId,
                focalMm = focal,
                eqFocalMm = eq,
                minFocusDiopters = minFocus,
                hasFlash = hasFlash,
                strategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET,
              ),
            )
          }
        }
        // Fallback back to single logical camera if sub-camera query failed
        if (rawLenses.isEmpty()) {
          val c2 = Camera2CameraInfo.from(logicalInfo)
          val focal = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
          val sensorSize = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
          val eq = PhysicalLensClassifier.equivalentFocalLengthMm(focal, sensorSize?.width)
          rawLenses.add(
            RawLens(
              id = logicalId,
              focalMm = focal,
              eqFocalMm = eq,
              minFocusDiopters = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE),
              hasFlash = logicalHasFlash,
              strategy = LensSwitchStrategy.CAMERA_SELECTOR,
            ),
          )
        }
      }
    }

    // Determine wide baseline (prefer ~24–28mm equivalent, else median/first available).
    val wideBaselineEq =
      rawLenses
        .mapNotNull { it.eqFocalMm }
        .minByOrNull { abs(it - 26f) }

    val classified =
      rawLenses
        .map { raw ->
          val role =
            PhysicalLensClassifier.classifyRearLens(
              focalLengthMm = raw.focalMm,
              equivalentFocalLengthMm = raw.eqFocalMm,
              baseWideEquivalentMm = wideBaselineEq,
              minFocusDistanceDiopters = raw.minFocusDiopters,
              isDedicatedMacroCandidate = rawLenses.size >= 3 && raw.eqFocalMm != null && raw.eqFocalMm in 22f..40f,
            )
          val hint =
            if (raw.eqFocalMm != null && wideBaselineEq != null && wideBaselineEq > 0f) {
              (raw.eqFocalMm / wideBaselineEq).coerceIn(0.4f, 10.0f)
            } else {
              1.0f
            }
          val label =
            if (role == PhysicalLensRole.MACRO) {
              role.shortLabel
            } else {
              PhysicalLensClassifier.formatZoomHint(hint)
            }
          PhysicalLensInfo(
            cameraId = raw.id,
            role = role,
            label = label,
            zoomHint = (hint * 10f).roundToInt() / 10f,
            focalLengthMm = raw.focalMm,
            equivalentFocalLengthMm = raw.eqFocalMm,
            hasFlash = raw.hasFlash,
            switchStrategy = raw.strategy,
          )
        }
        .sortedWith(compareBy<PhysicalLensInfo> { it.role.sortOrder }.thenBy { it.zoomHint })

    // Deduplicate identical roles with nearly identical zoom hints so UI stays honest and uncluttered.
    val result = mutableListOf<PhysicalLensInfo>()
    for (lens in classified) {
      if (result.none { it.role == lens.role && abs(it.zoomHint - lens.zoomHint) < 0.15f }) {
        result.add(lens)
      }
    }
    return result
  }

  private fun querySupportedJpegSizes(info: CameraInfo): List<SupportedResolution> =
    runCatching {
      val map =
        Camera2CameraInfo.from(info)
          .getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
          ?: return emptyList()
      val sizes = mutableListOf<SupportedResolution>()
      map.getOutputSizes(ImageFormat.JPEG)?.forEach { size ->
        sizes.add(SupportedResolution(size.width, size.height, isHighResolutionStream = false))
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        map.getHighResolutionOutputSizes(ImageFormat.JPEG)?.forEach { size ->
          sizes.add(SupportedResolution(size.width, size.height, isHighResolutionStream = true))
        }
      }
      SheerResolutionResolver.sanitizeSupportedSizes(sizes)
    }.getOrDefault(emptyList())

  private fun CameraLensFacing.toSelector(): CameraSelector =
    when (this) {
      CameraLensFacing.REAR -> CameraSelector.DEFAULT_BACK_CAMERA
      CameraLensFacing.FRONT -> CameraSelector.DEFAULT_FRONT_CAMERA
    }
}

@OptIn(ExperimentalCamera2Interop::class)
private class CameraXSessionHandle(
  private val appContext: Context,
  private val camera: Camera,
  private val imageCapture: ImageCapture,
  private val previewProcessor: SheerGlPreviewProcessor?,
  override val availableRearLenses: List<PhysicalLensInfo>,
  override val activeLens: PhysicalLensInfo?,
  override val supportedResolutions: List<SupportedResolution>,
  override val resolvedCaptureResolution: ResolvedCaptureResolution?,
) : CameraSessionHandle {

  private var zoomObserver: Observer<ZoomState>? = null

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

  override val currentZoomRatio: Float
    get() = camera.cameraInfo.zoomState.value?.zoomRatio ?: 1f

  override fun observeZoomState(onZoomChanged: (Float) -> Unit) {
    zoomObserver?.let { existing ->
      runCatching { camera.cameraInfo.zoomState.removeObserver(existing) }
    }
    val observer = Observer<ZoomState> { state ->
      if (state != null) {
        onZoomChanged(state.zoomRatio)
      }
    }
    zoomObserver = observer
    runCatching { camera.cameraInfo.zoomState.observeForever(observer) }
  }

  override fun setFlashMode(flashMode: FlashMode) {
    imageCapture.flashMode = flashMode.cameraXMode
  }

  override fun setAntiFlickerMode(mode: AntiFlickerMode) {
    runCatching {
      val options =
        CaptureRequestOptions.Builder()
          .setCaptureRequestOption(
            CaptureRequest.CONTROL_AE_ANTIBANDING_MODE,
            mode.camera2Mode,
          )
          .build()
      Camera2CameraControl.from(camera.cameraControl).addCaptureRequestOptions(options)
    }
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
    zoomObserver?.let { existing ->
      runCatching { camera.cameraInfo.zoomState.removeObserver(existing) }
    }
    zoomObserver = null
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
