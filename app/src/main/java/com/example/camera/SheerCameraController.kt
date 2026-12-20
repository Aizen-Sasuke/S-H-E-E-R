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
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.MeteringPointFactory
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
import com.example.model.ActivePhysicalCameraState
import com.example.model.AntiFlickerMode
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.ExposureLimits
import com.example.model.FlashMode
import com.example.model.FocusMeteringOutcome
import com.example.model.FocusMeteringRequest
import com.example.model.LensSwitchStrategy
import com.example.model.ManualCameraCapabilities
import com.example.model.ManualCameraCapabilitiesResolver
import com.example.model.ManualCameraSettings
import com.example.model.ManualExposureMath
import com.example.model.PhysicalLensInfo
import com.example.model.PhysicalLensRole
import com.example.model.PhysicalSensorConfirmation
import com.example.model.ResolvedCaptureResolution
import com.example.model.SheerResolutionResolver
import com.example.model.SupportedResolution
import com.example.model.ZoomLimits
import java.lang.ref.WeakReference
import java.util.concurrent.CancellationException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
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
    val activePhysicalCamera: ActivePhysicalCameraState = ActivePhysicalCameraState(),
    val lensFallbackNotice: String? = null,
    val availableLensFacings: Set<CameraLensFacing> =
      setOf(CameraLensFacing.REAR, CameraLensFacing.FRONT),
    val manualCapabilities: ManualCameraCapabilities = ManualCameraCapabilities(),
  ) : CameraBindState {
    /**
     * Effective hardware flash capability for the currently bound lens.
     * Standalone rear lenses must report [PhysicalLensInfo.hasFlash] == true in addition to
     * CameraInfo.hasFlashUnit() so a flashless lens never exposes an active flash toggle.
     */
    val effectiveHasFlash: Boolean
      get() {
        val lens = activeLens
        return if (lens != null && !lens.isLogicalSubCamera) {
          hasFlash && lens.hasFlash
        } else {
          hasFlash
        }
      }
  }

  data class Unavailable(val reason: String) : CameraBindState
}

data class CameraBindConfig(
  val lensFacing: CameraLensFacing,
  val aspectRatio: AspectRatioOption,
  val displayRotation: Int,
  val isLandscape: Boolean,
  val selectedRearCameraId: String? = null,
  val preferredCaptureResolutionKey: String = SheerResolutionResolver.PREF_AUTO,
) {
  /** Underlying CameraX stream aspect ratio (4:3 for both 4:3 and 1:1, 16:9 for 16:9). */
  val streamAspectRatio: Int
    get() = aspectRatio.cameraXAspectRatio

  /** Returns true only when binding parameters require restarting CameraX use cases. */
  internal fun requiresRebindComparedTo(other: CameraBindConfig?): Boolean =
    other == null ||
      lensFacing != other.lensFacing ||
      streamAspectRatio != other.streamAspectRatio ||
      displayRotation != other.displayRotation ||
      isLandscape != other.isLandscape ||
      selectedRearCameraId != other.selectedRearCameraId ||
      preferredCaptureResolutionKey != other.preferredCaptureResolutionKey
}

internal data class ZoomStateSnapshot(
  val zoomRatio: Float,
  val minZoomRatio: Float,
  val maxZoomRatio: Float,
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
  val activePhysicalCameraState: ActivePhysicalCameraState
    get() = ActivePhysicalCameraState()
  val lensFallbackNotice: String?
    get() = null
  val manualCapabilities: ManualCameraCapabilities
    get() = ManualCameraCapabilities()

  fun observeZoomState(onZoomChanged: (Float) -> Unit) {}

  fun observeZoomStateDetails(onZoomChanged: (ZoomStateSnapshot) -> Unit) {
    observeZoomState { ratio ->
      onZoomChanged(
        ZoomStateSnapshot(
          zoomRatio = ratio,
          minZoomRatio = minZoom,
          maxZoomRatio = maxZoom,
        ),
      )
    }
  }

  fun observeActivePhysicalCamera(onChanged: (ActivePhysicalCameraState) -> Unit) {}

  fun setFlashMode(flashMode: FlashMode)

  fun setAntiFlickerMode(mode: AntiFlickerMode) {}

  fun applyManualSettings(settings: ManualCameraSettings) {}

  fun startFocusAndMetering(
    request: FocusMeteringRequest,
    onResult: (FocusMeteringOutcome) -> Unit,
  ) {
    onResult(FocusMeteringOutcome.UNSUPPORTED)
  }

  fun cancelFocusAndMetering() {}

  fun setTargetRotation(rotation: Int)

  fun applyZoom(zoomRatio: Float)

  fun applyZoomWithResult(
    zoomRatio: Float,
    onResult: (Result<Unit>) -> Unit,
  ) {
    applyZoom(zoomRatio)
    onResult(Result.success(Unit))
  }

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

  fun bindWithMetering(
    lifecycleOwner: LifecycleOwner,
    surfaceProvider: Preview.SurfaceProvider?,
    meteringPointFactoryProvider: () -> MeteringPointFactory?,
    config: CameraBindConfig,
    flashMode: FlashMode,
    imagingProfile: ImagingProfileSpec,
    usePreviewEffect: Boolean = true,
    onPreviewEffectError: (Throwable) -> Unit,
  ): CameraSessionHandle =
    bind(
      lifecycleOwner = lifecycleOwner,
      surfaceProvider = surfaceProvider,
      config = config,
      flashMode = flashMode,
      imagingProfile = imagingProfile,
      usePreviewEffect = usePreviewEffect,
      onPreviewEffectError = onPreviewEffectError,
    )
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

  constructor(context: Context) :
    this(
      backend = CameraXBackend(context.applicationContext, defaultMainExecutor()),
      mainExecutor = defaultMainExecutor(),
    )

  private val _bindState = MutableStateFlow<CameraBindState>(CameraBindState.Idle)
  val bindState: StateFlow<CameraBindState> = _bindState.asStateFlow()

  private val _previewEffectNotice = MutableStateFlow<String?>(null)
  val previewEffectNotice: StateFlow<String?> = _previewEffectNotice.asStateFlow()

  private val _liveZoomRatio = MutableStateFlow(1.0f)
  val liveZoomRatio: StateFlow<Float> = _liveZoomRatio.asStateFlow()

  private val _availableLensFacings = MutableStateFlow<Set<CameraLensFacing>>(emptySet())
  val availableLensFacings: StateFlow<Set<CameraLensFacing>> = _availableLensFacings.asStateFlow()

  private val _zoomFailureRollback =
    MutableSharedFlow<Float>(
      extraBufferCapacity = 4,
      onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
  val zoomFailureRollback: SharedFlow<Float> = _zoomFailureRollback.asSharedFlow()

  private var bindGeneration: Long = 0L
  private var zoomRequestGeneration: Long = 0L
  private var focusRequestGeneration: Long = 0L
  private var lastConfirmedZoomRatio: Float = 1.0f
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
  private var latestManualSettings: ManualCameraSettings = ManualCameraSettings()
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
      currentState is CameraBindState.Bound &&
      activeSession != null &&
      !config.requiresRebindComparedTo(activeConfig)
    ) {
      activeConfig = config
      return
    }
    if (sameLifecycle &&
      currentState is CameraBindState.Binding &&
      !config.requiresRebindComparedTo(pendingConfig)
    ) {
      pendingConfig = config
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
          val availableFacings = queryAvailableLensFacings(provider)
          _availableLensFacings.value = availableFacings
          if (config.lensFacing !in availableFacings) {
            pendingConfig = null
            _bindState.value =
              CameraBindState.Unavailable("No matching camera hardware available on this device.")
            return@requestProvider
          }

          provider.unbindAll()
          var isBindCallInProgress = true
          var deferredBindTimeError: Throwable? = null
          val session =
            provider.bindWithMetering(
              lifecycleOwner = lifecycleOwner,
              surfaceProvider = previewView?.surfaceProvider,
              meteringPointFactoryProvider = { lastPreviewViewRef?.get()?.meteringPointFactory },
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

    focusRequestGeneration++
    session.setFlashMode(latestFlashMode)
    session.setAntiFlickerMode(latestAntiFlickerMode)
    val sanitizedManual =
      ManualExposureMath.sanitize(latestManualSettings, session.manualCapabilities)
    latestManualSettings = sanitizedManual
    session.applyManualSettings(sanitizedManual)
    session.setImagingProfile(latestImagingProfile)
    val initialBounds = ZoomLimits.resolveBounds(session.minZoom, session.maxZoom)
    val clampedZoom = latestZoomRatio.coerceIn(initialBounds.minZoom, initialBounds.maxZoom)
    val initialConfirmedZoom =
      ZoomLimits.clamp(session.currentZoomRatio, initialBounds.minZoom, initialBounds.maxZoom)
    latestZoomRatio = clampedZoom
    lastConfirmedZoomRatio = initialConfirmedZoom
    _liveZoomRatio.value = initialConfirmedZoom
    val exposureBounds = ExposureLimits.resolve(session.exposureRange, session.exposureStepEv)
    val clampedExposureEv = ExposureLimits.clampEv(latestExposureEv, exposureBounds)
    latestExposureEv = clampedExposureEv
    session.applyExposureEv(clampedExposureEv)

    val lenses = session.availableRearLenses
    _bindState.value =
      CameraBindState.Bound(
        minZoom = initialBounds.minZoom,
        maxZoom = initialBounds.maxZoom,
        hasFlash = session.hasFlash,
        exposureRange = session.exposureRange,
        exposureStepEv = session.exposureStepEv,
        previewEffectActive = session.previewEffectActive,
        availableRearLenses = lenses,
        activeLens = session.activeLens,
        supportedResolutions = session.supportedResolutions,
        resolvedCaptureResolution = session.resolvedCaptureResolution,
        liveZoomRatio = initialConfirmedZoom,
        hasLogicalSubCameraSwitch = lenses.any { it.isLogicalSubCamera },
        activePhysicalCamera = session.activePhysicalCameraState,
        lensFallbackNotice = session.lensFallbackNotice,
        availableLensFacings = _availableLensFacings.value,
        manualCapabilities = session.manualCapabilities,
      )

    session.observeZoomStateDetails { snapshot ->
      if (generation == bindGeneration && activeSession === session) {
        val nextBounds = ZoomLimits.resolveBounds(snapshot.minZoomRatio, snapshot.maxZoomRatio)
        val current = _bindState.value as? CameraBindState.Bound ?: return@observeZoomStateDetails
        val boundsChanged =
          abs(current.minZoom - nextBounds.minZoom) > 0.001f ||
            abs(current.maxZoom - nextBounds.maxZoom) > 0.001f
        val safeZoom = ZoomLimits.clamp(snapshot.zoomRatio, nextBounds.minZoom, nextBounds.maxZoom)
        lastConfirmedZoomRatio = safeZoom
        if (latestZoomRatio < nextBounds.minZoom || latestZoomRatio > nextBounds.maxZoom) {
          latestZoomRatio = latestZoomRatio.coerceIn(nextBounds.minZoom, nextBounds.maxZoom)
        }
        if (abs(_liveZoomRatio.value - safeZoom) > 0.005f) {
          _liveZoomRatio.value = safeZoom
        }
        val zoomChanged = abs(current.liveZoomRatio - safeZoom) > 0.005f
        if (boundsChanged || zoomChanged) {
          _bindState.value =
            current.copy(
              minZoom = nextBounds.minZoom,
              maxZoom = nextBounds.maxZoom,
              liveZoomRatio = if (zoomChanged) safeZoom else current.liveZoomRatio,
            )
        }
      }
    }

    session.observeActivePhysicalCamera { physicalState ->
      if (generation == bindGeneration && activeSession === session) {
        val current = _bindState.value
        if (current is CameraBindState.Bound && current.activePhysicalCamera != physicalState) {
          _bindState.value = current.copy(activePhysicalCamera = physicalState)
        }
      }
    }

    applyZoomInternal(session = session, zoomRatio = clampedZoom, bindGen = generation)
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
        provider.bindWithMetering(
          lifecycleOwner = lifecycleOwner,
          surfaceProvider = previewView?.surfaceProvider,
          meteringPointFactoryProvider = { lastPreviewViewRef?.get()?.meteringPointFactory },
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

  fun applyManualSettings(settings: ManualCameraSettings) {
    val session = activeSession
    val sanitized =
      if (session != null) ManualExposureMath.sanitize(settings, session.manualCapabilities)
      else settings
    latestManualSettings = sanitized
    session?.applyManualSettings(sanitized)
  }

  fun startFocusAndMetering(
    request: FocusMeteringRequest,
    onResult: (FocusMeteringOutcome) -> Unit,
  ) {
    val session = activeSession
    if (session == null || _bindState.value !is CameraBindState.Bound) {
      onResult(FocusMeteringOutcome.UNSUPPORTED)
      return
    }
    if (!session.manualCapabilities.isFocusMeteringSupported) {
      onResult(FocusMeteringOutcome.UNSUPPORTED)
      return
    }
    val bindGen = bindGeneration
    val focusGen = ++focusRequestGeneration
    session.startFocusAndMetering(request) { outcome ->
      if (bindGen == bindGeneration && focusGen == focusRequestGeneration && activeSession === session) {
        onResult(outcome)
      }
    }
  }

  fun cancelFocusAndMetering() {
    focusRequestGeneration++
    activeSession?.cancelFocusAndMetering()
  }

  fun updateTargetRotation(rotation: Int) {
    activeSession?.setTargetRotation(rotation)
  }

  fun applyZoom(zoomRatio: Float) {
    val session = activeSession
    if (session == null) {
      latestZoomRatio = zoomRatio
      return
    }
    applyZoomInternal(session = session, zoomRatio = zoomRatio, bindGen = bindGeneration)
  }

  private fun applyZoomInternal(
    session: CameraSessionHandle,
    zoomRatio: Float,
    bindGen: Long,
  ) {
    val currentBound = _bindState.value as? CameraBindState.Bound
    val bounds =
      if (currentBound != null) {
        ZoomLimits.resolveBounds(currentBound.minZoom, currentBound.maxZoom)
      } else {
        ZoomLimits.resolveBounds(session.minZoom, session.maxZoom)
      }
    val clamped = ZoomLimits.clamp(zoomRatio, bounds.minZoom, bounds.maxZoom)
    latestZoomRatio = clamped
    val requestGen = ++zoomRequestGeneration

    session.applyZoomWithResult(clamped) { result ->
      if (bindGen != bindGeneration || requestGen != zoomRequestGeneration || activeSession !== session) {
        return@applyZoomWithResult
      }
      val boundNow = _bindState.value as? CameraBindState.Bound
      val latestBounds =
        if (boundNow != null) ZoomLimits.resolveBounds(boundNow.minZoom, boundNow.maxZoom)
        else bounds
      if (result.isSuccess) {
        val confirmed = ZoomLimits.clamp(clamped, latestBounds.minZoom, latestBounds.maxZoom)
        lastConfirmedZoomRatio = confirmed
        _liveZoomRatio.value = confirmed
        if (boundNow != null && abs(boundNow.liveZoomRatio - confirmed) > 0.005f) {
          _bindState.value = boundNow.copy(liveZoomRatio = confirmed)
        }
      } else {
        val rollback =
          ZoomLimits.clamp(lastConfirmedZoomRatio, latestBounds.minZoom, latestBounds.maxZoom)
        latestZoomRatio = rollback
        _liveZoomRatio.value = rollback
        if (boundNow != null && abs(boundNow.liveZoomRatio - rollback) > 0.005f) {
          _bindState.value = boundNow.copy(liveZoomRatio = rollback)
        }
        _zoomFailureRollback.tryEmit(rollback)
      }
    }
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
    zoomRequestGeneration++
    focusRequestGeneration++
    pendingConfig = null
    activeConfig = null
    activeSession?.cancelFocusAndMetering()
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

  private fun queryAvailableLensFacings(provider: CameraProviderHandle): Set<CameraLensFacing> =
    CameraLensFacing.entries.filterTo(mutableSetOf()) { facing ->
      runCatching { provider.hasCamera(facing) }.getOrDefault(false)
    }
}

private fun defaultMainExecutor(): Executor = Executor { runnable ->
  if (Looper.myLooper() == Looper.getMainLooper()) {
    runnable.run()
  } else {
    Handler(Looper.getMainLooper()).post(runnable)
  }
}

internal data class BindAttemptResult(
  val session: CameraSessionHandle,
  val usedSelectorFallback: Boolean,
  val usedEffectFallback: Boolean,
)

/**
 * Separates camera-selector binding failures from genuine GPU / CameraEffect failures.
 *
 * A failed requested [CameraSelector] never invokes [onConfirmedEffectFailure] when the default
 * camera binds cleanly with the preview effect enabled.
 */
internal fun executeSeparatedBind(
  hasRequestedSelector: Boolean,
  requestedSelectorMatchesHardware: Boolean,
  usePreviewEffect: Boolean,
  bindRequestedWithEffect: () -> CameraSessionHandle,
  bindDefaultWithEffect: () -> CameraSessionHandle,
  bindRequestedWithoutEffect: () -> CameraSessionHandle,
  bindDefaultWithoutEffect: () -> CameraSessionHandle,
  cleanupAfterFailedAttempt: () -> Unit,
  onConfirmedEffectFailure: (Throwable) -> Unit,
): BindAttemptResult {
  fun bindDefaultWithEffectFallback(selectorFallback: Boolean): BindAttemptResult {
    if (!usePreviewEffect) {
      return BindAttemptResult(
        session = bindDefaultWithoutEffect(),
        usedSelectorFallback = selectorFallback,
        usedEffectFallback = false,
      )
    }
    return try {
      BindAttemptResult(
        session = bindDefaultWithEffect(),
        usedSelectorFallback = selectorFallback,
        usedEffectFallback = false,
      )
    } catch (effectFailure: Throwable) {
      cleanupAfterFailedAttempt()
      val noEffectSession = bindDefaultWithoutEffect()
      onConfirmedEffectFailure(effectFailure)
      BindAttemptResult(
        session = noEffectSession,
        usedSelectorFallback = selectorFallback,
        usedEffectFallback = true,
      )
    }
  }

  if (!hasRequestedSelector) {
    return bindDefaultWithEffectFallback(selectorFallback = false)
  }

  if (!requestedSelectorMatchesHardware) {
    return bindDefaultWithEffectFallback(selectorFallback = true)
  }

  if (!usePreviewEffect) {
    return try {
      BindAttemptResult(
        session = bindRequestedWithoutEffect(),
        usedSelectorFallback = false,
        usedEffectFallback = false,
      )
    } catch (_: Throwable) {
      cleanupAfterFailedAttempt()
      BindAttemptResult(
        session = bindDefaultWithoutEffect(),
        usedSelectorFallback = true,
        usedEffectFallback = false,
      )
    }
  }

  return try {
    BindAttemptResult(
      session = bindRequestedWithEffect(),
      usedSelectorFallback = false,
      usedEffectFallback = false,
    )
  } catch (requestedFailure: Throwable) {
    cleanupAfterFailedAttempt()
    // First test the default camera WITH the GPU effect still enabled:
    // if it succeeds, the error was strictly a lens/selector failure, NOT a GPU failure.
    try {
      BindAttemptResult(
        session = bindDefaultWithEffect(),
        usedSelectorFallback = true,
        usedEffectFallback = false,
      )
    } catch (defaultEffectFailure: Throwable) {
      cleanupAfterFailedAttempt()
      // Both selectors failed with the effect enabled. Prefer the requested lens without effect
      // if it works; otherwise fall back to the default camera without effect.
      try {
        val requestedNoEffect = bindRequestedWithoutEffect()
        onConfirmedEffectFailure(requestedFailure)
        BindAttemptResult(
          session = requestedNoEffect,
          usedSelectorFallback = false,
          usedEffectFallback = true,
        )
      } catch (_: Throwable) {
        cleanupAfterFailedAttempt()
        val defaultNoEffect = bindDefaultWithoutEffect()
        onConfirmedEffectFailure(defaultEffectFailure)
        BindAttemptResult(
          session = defaultNoEffect,
          usedSelectorFallback = true,
          usedEffectFallback = true,
        )
      }
    }
  }
}

internal data class ResolvedBoundCameraMetadata(
  val activeLens: PhysicalLensInfo?,
  val supportedResolutions: List<SupportedResolution>,
  val resolvedCaptureResolution: ResolvedCaptureResolution,
  val lensFallbackNotice: String?,
)

internal const val LENS_FALLBACK_NOTICE =
  "Requested lens unavailable. Using default rear camera."

internal fun resolveBoundCameraMetadata(
  lensFacing: CameraLensFacing,
  requestedRearCameraId: String?,
  requestedLensWasStandaloneSelector: Boolean,
  actualBoundCameraId: String?,
  discoveredRearLenses: List<PhysicalLensInfo>,
  usedSelectorFallback: Boolean,
  actualSupportedResolutions: List<SupportedResolution>,
  preferredCaptureResolutionKey: String,
  targetAspectRatio: AspectRatioOption,
): ResolvedBoundCameraMetadata {
  val sanitizedResolutions = SheerResolutionResolver.sanitizeSupportedSizes(actualSupportedResolutions)
  val resolvedResolution =
    SheerResolutionResolver.resolvePreference(
      preferredKey = preferredCaptureResolutionKey,
      supportedSizes = sanitizedResolutions,
      targetAspectRatio = targetAspectRatio,
    )

  if (lensFacing != CameraLensFacing.REAR) {
    return ResolvedBoundCameraMetadata(
      activeLens = null,
      supportedResolutions = sanitizedResolutions,
      resolvedCaptureResolution = resolvedResolution,
      lensFallbackNotice = null,
    )
  }

  val activeLens =
    when {
      actualBoundCameraId != null ->
        discoveredRearLenses.firstOrNull {
          !it.isLogicalSubCamera && it.cameraId == actualBoundCameraId
        }
          ?: discoveredRearLenses
            .filter { it.isLogicalSubCamera && it.parentLogicalCameraId == actualBoundCameraId }
            .let { children ->
              children.firstOrNull { it.role == PhysicalLensRole.WIDE } ?: children.firstOrNull()
            }
          ?: discoveredRearLenses.firstOrNull { it.role == PhysicalLensRole.WIDE }
          ?: discoveredRearLenses.firstOrNull()
      else ->
        discoveredRearLenses.firstOrNull { it.role == PhysicalLensRole.WIDE }
          ?: discoveredRearLenses.firstOrNull()
    }

  val mismatchedStandalone =
    requestedLensWasStandaloneSelector &&
      requestedRearCameraId != null &&
      actualBoundCameraId != null &&
      actualBoundCameraId != requestedRearCameraId

  val notice =
    if (usedSelectorFallback || mismatchedStandalone) {
      LENS_FALLBACK_NOTICE
    } else {
      null
    }

  return ResolvedBoundCameraMetadata(
    activeLens = activeLens,
    supportedResolutions = sanitizedResolutions,
    resolvedCaptureResolution = resolvedResolution,
    lensFallbackNotice = notice,
  )
}

private class CameraXBackend(
  private val appContext: Context,
  private val mainExecutor: Executor,
) : CameraBackend {
  override fun requestProvider(
    onSuccess: (CameraProviderHandle) -> Unit,
    onError: (Throwable) -> Unit,
  ) {
    val providerFuture = ProcessCameraProvider.getInstance(appContext)
    providerFuture.addListener(
      {
        try {
          val provider = providerFuture.get()
          onSuccess(CameraXProviderHandle(appContext, provider, mainExecutor))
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
  private val mainExecutor: Executor,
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
  ): CameraSessionHandle =
    bindWithMetering(
      lifecycleOwner = lifecycleOwner,
      surfaceProvider = surfaceProvider,
      meteringPointFactoryProvider = { null },
      config = config,
      flashMode = flashMode,
      imagingProfile = imagingProfile,
      usePreviewEffect = usePreviewEffect,
      onPreviewEffectError = onPreviewEffectError,
    )

  override fun bindWithMetering(
    lifecycleOwner: LifecycleOwner,
    surfaceProvider: Preview.SurfaceProvider?,
    meteringPointFactoryProvider: () -> MeteringPointFactory?,
    config: CameraBindConfig,
    flashMode: FlashMode,
    imagingProfile: ImagingProfileSpec,
    usePreviewEffect: Boolean,
    onPreviewEffectError: (Throwable) -> Unit,
  ): CameraSessionHandle {
    val discoveredRearLenses =
      if (config.lensFacing == CameraLensFacing.REAR) discoverRearLenses() else emptyList()
    val defaultSelector = config.lensFacing.toSelector()
    val targetLens =
      if (config.lensFacing == CameraLensFacing.REAR && config.selectedRearCameraId != null) {
        discoveredRearLenses.firstOrNull { it.cameraId == config.selectedRearCameraId }
      } else {
        null
      }

    val requestedStandaloneSelector =
      if (config.lensFacing == CameraLensFacing.REAR &&
        targetLens != null &&
        targetLens.switchStrategy == LensSwitchStrategy.CAMERA_SELECTOR
      ) {
        selectorForCameraId(targetLens.cameraId)
      } else {
        null
      }

    val requestedSelectorMatchesHardware =
      requestedStandaloneSelector != null &&
        runCatching {
          requestedStandaloneSelector.filter(provider.availableCameraInfos).isNotEmpty()
        }.getOrDefault(false)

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

    // Match ViewPort to the underlying CameraX stream ratio so 4:3 <-> 1:1 profile switches
    // never leave a cropped 1:1 stream behind; 1:1 framing is handled in UI & capture crop.
    val streamAspectOption =
      if (config.streamAspectRatio == AspectRatio.RATIO_16_9) AspectRatioOption.RATIO_16_9
      else AspectRatioOption.RATIO_4_3
    val viewPortRational =
      if (config.isLandscape) {
        Rational(streamAspectOption.portraitHeightUnits, streamAspectOption.portraitWidthUnits)
      } else {
        Rational(streamAspectOption.portraitWidthUnits, streamAspectOption.portraitHeightUnits)
      }

    val viewPort =
      ViewPort.Builder(viewPortRational, config.displayRotation)
        .setScaleType(ViewPort.FILL_CENTER)
        .build()

    fun cameraIdForInfo(info: CameraInfo?): String? =
      info?.let { runCatching { Camera2CameraInfo.from(it).cameraId }.getOrNull() }

    fun logicalChildIdsForCameraId(cameraId: String?): Set<String> {
      if (cameraId == null || config.lensFacing != CameraLensFacing.REAR) return emptySet()
      return discoveredRearLenses
        .filter { it.isLogicalSubCamera && it.parentLogicalCameraId == cameraId }
        .mapTo(mutableSetOf()) { it.cameraId }
    }

    fun resolveCaptureSelectorFor(selector: CameraSelector): ResolutionSelector {
      val info = runCatching { selector.filter(provider.availableCameraInfos).firstOrNull() }.getOrNull()
      val sizes = info?.let { querySupportedJpegSizes(it) } ?: emptyList()
      val resolved =
        SheerResolutionResolver.resolvePreference(
          preferredKey = config.preferredCaptureResolutionKey,
          supportedSizes = sizes,
          targetAspectRatio = config.aspectRatio,
        )
      return ResolutionSelector.Builder()
        .setAspectRatioStrategy(
          AspectRatioStrategy(
            config.aspectRatio.cameraXAspectRatio,
            AspectRatioStrategy.FALLBACK_RULE_AUTO,
          ),
        )
        .apply {
          resolved.selected?.let { chosen ->
            setResolutionStrategy(
              ResolutionStrategy(
                Size(chosen.width, chosen.height),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
              ),
            )
          }
        }
        .build()
    }

    fun buildPreview(tracker: ActivePhysicalCameraTracker): Preview {
      val builder =
        Preview.Builder()
          .setResolutionSelector(previewResolutionSelector)
          .setTargetRotation(config.displayRotation)
      val callback = tracker.captureCallback
      if (callback != null) {
        Camera2Interop.Extender(builder).setSessionCaptureCallback(callback)
      }
      return builder.build().also { it.surfaceProvider = surfaceProvider }
    }

    fun buildImageCapture(captureResolutionSelector: ResolutionSelector): ImageCapture =
      ImageCapture.Builder()
        .setResolutionSelector(captureResolutionSelector)
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
        .setFlashMode(flashMode.cameraXMode)
        .setTargetRotation(config.displayRotation)
        .build()

    fun bindOnce(
      selector: CameraSelector,
      withEffect: Boolean,
      usedSelectorFallback: Boolean,
    ): CameraSessionHandle {
      val expectedInfo =
        runCatching { selector.filter(provider.availableCameraInfos).firstOrNull() }.getOrNull()
      val expectedCameraId = cameraIdForInfo(expectedInfo)
      val expectedChildIds = logicalChildIdsForCameraId(expectedCameraId)
      val tracker =
        ActivePhysicalCameraTracker(
          isLogicalMultiCamera = expectedChildIds.isNotEmpty(),
          knownPhysicalLensIds = expectedChildIds,
          mainExecutor = mainExecutor,
        )
      val glProcessor =
        if (withEffect) SheerGlPreviewProcessor(imagingProfile, onPreviewEffectError) else null
      val previewEffect = glProcessor?.let { SheerPreviewCameraEffect(it) }

      return try {
        val captureSelector = resolveCaptureSelectorFor(selector)
        val preview = buildPreview(tracker)
        val imageCapture = buildImageCapture(captureSelector)
        val groupBuilder =
          UseCaseGroup.Builder()
            .addUseCase(preview)
            .addUseCase(imageCapture)
            .setViewPort(viewPort)
        if (previewEffect != null) {
          groupBuilder.addEffect(previewEffect)
        }
        val camera = provider.bindToLifecycle(lifecycleOwner, selector, groupBuilder.build())
        val actualCameraId = cameraIdForInfo(camera.cameraInfo)
        val actualSupportedResolutions = querySupportedJpegSizes(camera.cameraInfo)
        val manualCapabilities = queryManualCapabilities(camera.cameraInfo)
        val boundMetadata =
          resolveBoundCameraMetadata(
            lensFacing = config.lensFacing,
            requestedRearCameraId = config.selectedRearCameraId,
            requestedLensWasStandaloneSelector = requestedStandaloneSelector != null,
            actualBoundCameraId = actualCameraId,
            discoveredRearLenses = discoveredRearLenses,
            usedSelectorFallback = usedSelectorFallback,
            actualSupportedResolutions = actualSupportedResolutions,
            preferredCaptureResolutionKey = config.preferredCaptureResolutionKey,
            targetAspectRatio = config.aspectRatio,
          )
        val effectiveTracker =
          if (actualCameraId == expectedCameraId) {
            tracker
          } else {
            tracker.release()
            val actualChildIds = logicalChildIdsForCameraId(actualCameraId)
            ActivePhysicalCameraTracker(
              isLogicalMultiCamera = actualChildIds.isNotEmpty(),
              knownPhysicalLensIds = actualChildIds,
              mainExecutor = mainExecutor,
            )
          }
        CameraXSessionHandle(
          appContext = appContext,
          camera = camera,
          imageCapture = imageCapture,
          previewProcessor = glProcessor,
          physicalCameraTracker = effectiveTracker,
          mainExecutor = mainExecutor,
          meteringPointFactoryProvider = meteringPointFactoryProvider,
          availableRearLenses = discoveredRearLenses,
          activeLens = boundMetadata.activeLens,
          supportedResolutions = boundMetadata.supportedResolutions,
          resolvedCaptureResolution = boundMetadata.resolvedCaptureResolution,
          manualCapabilities = manualCapabilities,
          lensFallbackNotice = boundMetadata.lensFallbackNotice,
        )
      } catch (t: Throwable) {
        // Release resources without invoking onPreviewEffectError so selector failures never
        // disable GPU preview effects.
        tracker.release()
        glProcessor?.release()
        throw t
      }
    }

    val requestedSelector = requestedStandaloneSelector
    val result =
      executeSeparatedBind(
        hasRequestedSelector = requestedSelector != null,
        requestedSelectorMatchesHardware = requestedSelectorMatchesHardware,
        usePreviewEffect = usePreviewEffect,
        bindRequestedWithEffect = {
          bindOnce(
            selector = checkNotNull(requestedSelector),
            withEffect = true,
            usedSelectorFallback = false,
          )
        },
        bindDefaultWithEffect = {
          bindOnce(
            selector = defaultSelector,
            withEffect = true,
            usedSelectorFallback = requestedSelector != null,
          )
        },
        bindRequestedWithoutEffect = {
          bindOnce(
            selector = checkNotNull(requestedSelector),
            withEffect = false,
            usedSelectorFallback = false,
          )
        },
        bindDefaultWithoutEffect = {
          bindOnce(
            selector = defaultSelector,
            withEffect = false,
            usedSelectorFallback = requestedSelector != null,
          )
        },
        cleanupAfterFailedAttempt = { runCatching { provider.unbindAll() } },
        onConfirmedEffectFailure = onPreviewEffectError,
      )

    if (result.usedSelectorFallback && result.session.lensFallbackNotice == null) {
      val existing = result.session
      if (existing is CameraXSessionHandle) {
        return existing.withLensFallbackNotice(LENS_FALLBACK_NOTICE)
      }
    }
    return result.session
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
    val cameraManager =
      appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager

    val standaloneSnapshots =
      provider.availableCameraInfos.mapNotNull { info ->
        runCatching {
          val c2 = Camera2CameraInfo.from(info)
          val id = c2.cameraId
          val zoom = info.zoomState.value
          val zoomPair =
            if (zoom != null && zoom.minZoomRatio.isFinite() && zoom.maxZoomRatio.isFinite()) {
              zoom.minZoomRatio to zoom.maxZoomRatio
            } else {
              null
            }
          val snapshot =
            RearLensDiscovery.readSnapshotFromCameraManager(
              cameraManager = cameraManager,
              cameraId = id,
              zoomRange = zoomPair,
            ) ?: readSnapshotFromCamera2Info(id = id, c2 = c2, zoomRange = zoomPair)
          snapshot?.let {
            if (it.hasFlash) it else it.copy(hasFlash = runCatching { info.hasFlashUnit() }.getOrDefault(false))
          }
        }.getOrNull()
      }

    return RearLensDiscovery.discoverFromSnapshots(
      standaloneSnapshots = standaloneSnapshots,
      lookupPhysicalCharacteristics = { physId ->
        RearLensDiscovery.readSnapshotFromCameraManager(
          cameraManager = cameraManager,
          cameraId = physId,
        )
      },
    )
  }

  private fun readSnapshotFromCamera2Info(
    id: String,
    c2: Camera2CameraInfo,
    zoomRange: Pair<Float, Float>?,
  ): CameraCharacteristicsSnapshot? =
    runCatching {
      val map = c2.getCameraCharacteristic(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
      val hasNormalJpeg =
        runCatching { !map?.getOutputSizes(ImageFormat.JPEG).isNullOrEmpty() }.getOrDefault(false)
      val hasHighResJpeg =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
          runCatching { !map?.getHighResolutionOutputSizes(ImageFormat.JPEG).isNullOrEmpty() }
            .getOrDefault(false)
        } else {
          false
        }
      val focal =
        c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
          ?.firstOrNull()
          ?.takeIf { it > 0f && it.isFinite() }
      val sensorWidth =
        c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
          ?.width
          ?.takeIf { it > 0f && it.isFinite() }
      val cfa =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          runCatching {
            c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)
          }.getOrNull()
        } else {
          null
        }
      CameraCharacteristicsSnapshot(
        cameraId = id,
        lensFacing = c2.getCameraCharacteristic(CameraCharacteristics.LENS_FACING),
        capabilities = c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES),
        hasJpegOutput = hasNormalJpeg || hasHighResJpeg,
        focalLengthMm = focal,
        sensorPhysicalWidthMm = sensorWidth,
        minFocusDistanceDiopters =
          c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE),
        hasFlash = c2.getCameraCharacteristic(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
        colorFilterArrangement = cfa,
        physicalCameraIds = emptySet(),
        zoomRange = zoomRange,
      )
    }.getOrNull()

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

  private fun queryManualCapabilities(info: CameraInfo): ManualCameraCapabilities =
    runCatching {
      val c2 = Camera2CameraInfo.from(info)
      ManualCameraCapabilitiesResolver.fromCamera2(
        availableAwbModes = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES),
        availableAeModes = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES),
        availableCapabilities = c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES),
        sensitivityRange = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE),
        exposureTimeRangeNs = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE),
        maxRegionsAf = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_MAX_REGIONS_AF),
        maxRegionsAe = c2.getCameraCharacteristic(CameraCharacteristics.CONTROL_MAX_REGIONS_AE),
      )
    }.getOrDefault(ManualCameraCapabilities())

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
  private val physicalCameraTracker: ActivePhysicalCameraTracker,
  private val mainExecutor: Executor,
  private val meteringPointFactoryProvider: () -> MeteringPointFactory?,
  override val availableRearLenses: List<PhysicalLensInfo>,
  override val activeLens: PhysicalLensInfo?,
  override val supportedResolutions: List<SupportedResolution>,
  override val resolvedCaptureResolution: ResolvedCaptureResolution?,
  override val manualCapabilities: ManualCameraCapabilities = ManualCameraCapabilities(),
  override val lensFallbackNotice: String? = null,
) : CameraSessionHandle {

  private var zoomObserver: Observer<ZoomState>? = null
  private var lastAntiFlickerMode: AntiFlickerMode = AntiFlickerMode.AUTO
  private var lastManualSettings: ManualCameraSettings = ManualCameraSettings()

  fun withLensFallbackNotice(notice: String): CameraXSessionHandle =
    CameraXSessionHandle(
      appContext = appContext,
      camera = camera,
      imageCapture = imageCapture,
      previewProcessor = previewProcessor,
      physicalCameraTracker = physicalCameraTracker,
      mainExecutor = mainExecutor,
      meteringPointFactoryProvider = meteringPointFactoryProvider,
      availableRearLenses = availableRearLenses,
      activeLens = activeLens,
      supportedResolutions = supportedResolutions,
      resolvedCaptureResolution = resolvedCaptureResolution,
      manualCapabilities = manualCapabilities,
      lensFallbackNotice = notice,
    )

  override val activePhysicalCameraState: ActivePhysicalCameraState
    get() = physicalCameraTracker.currentState

  override val minZoom: Float
    get() = camera.cameraInfo.zoomState.value?.minZoomRatio ?: ZoomLimits.DEFAULT_MIN_ZOOM

  override val maxZoom: Float
    get() = camera.cameraInfo.zoomState.value?.maxZoomRatio ?: ZoomLimits.DEFAULT_MAX_ZOOM

  override val hasFlash: Boolean
    get() = camera.cameraInfo.hasFlashUnit()

  override val exposureRange: Range<Int>
    get() {
      val state = camera.cameraInfo.exposureState
      return if (state.isExposureCompensationSupported) state.exposureCompensationRange else Range(0, 0)
    }

  override val exposureStepEv: Float
    get() =
      runCatching { camera.cameraInfo.exposureState.exposureCompensationStep.toFloat() }
        .getOrDefault(0f)
        .let { if (it.isFinite() && it > 0f) it else 0f }

  override val previewEffectActive: Boolean
    get() = previewProcessor?.isActiveAndHealthy() == true

  override val currentZoomRatio: Float
    get() = camera.cameraInfo.zoomState.value?.zoomRatio ?: ZoomLimits.DEFAULT_MIN_ZOOM

  override fun observeZoomState(onZoomChanged: (Float) -> Unit) {
    observeZoomStateDetails { snapshot -> onZoomChanged(snapshot.zoomRatio) }
  }

  override fun observeZoomStateDetails(onZoomChanged: (ZoomStateSnapshot) -> Unit) {
    zoomObserver?.let { existing ->
      runCatching { camera.cameraInfo.zoomState.removeObserver(existing) }
    }
    val observer = Observer<ZoomState> { state ->
      if (state != null &&
        state.zoomRatio.isFinite() &&
        state.minZoomRatio.isFinite() &&
        state.maxZoomRatio.isFinite()
      ) {
        onZoomChanged(
          ZoomStateSnapshot(
            zoomRatio = state.zoomRatio,
            minZoomRatio = state.minZoomRatio,
            maxZoomRatio = state.maxZoomRatio,
          ),
        )
      }
    }
    zoomObserver = observer
    runCatching { camera.cameraInfo.zoomState.observeForever(observer) }
  }

  override fun observeActivePhysicalCamera(onChanged: (ActivePhysicalCameraState) -> Unit) {
    physicalCameraTracker.setListener(onChanged)
  }

  override fun setFlashMode(flashMode: FlashMode) {
    imageCapture.flashMode = flashMode.cameraXMode
  }

  override fun setAntiFlickerMode(mode: AntiFlickerMode) {
    lastAntiFlickerMode = mode
    pushCaptureRequestOptions()
  }

  override fun applyManualSettings(settings: ManualCameraSettings) {
    lastManualSettings = ManualExposureMath.sanitize(settings, manualCapabilities)
    pushCaptureRequestOptions()
  }

  private fun pushCaptureRequestOptions() {
    runCatching {
      val sanitized = ManualExposureMath.sanitize(lastManualSettings, manualCapabilities)
      val builder =
        CaptureRequestOptions.Builder()
          .setCaptureRequestOption(
            CaptureRequest.CONTROL_AE_ANTIBANDING_MODE,
            lastAntiFlickerMode.camera2Mode,
          )
          .setCaptureRequestOption(
            CaptureRequest.CONTROL_AWB_MODE,
            sanitized.whiteBalance.camera2AwbMode,
          )
      val manualAePair = ManualExposureMath.resolveManualAePair(sanitized, manualCapabilities)
      if (manualAePair != null) {
        builder.setCaptureRequestOption(
          CaptureRequest.CONTROL_AE_MODE,
          CaptureRequest.CONTROL_AE_MODE_OFF,
        )
        manualAePair.first?.let { iso ->
          builder.setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, iso)
        }
        manualAePair.second?.let { shutterNs ->
          builder.setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, shutterNs)
        }
      } else {
        builder.setCaptureRequestOption(
          CaptureRequest.CONTROL_AE_MODE,
          CaptureRequest.CONTROL_AE_MODE_ON,
        )
      }
      Camera2CameraControl.from(camera.cameraControl).setCaptureRequestOptions(builder.build())
    }
  }

  override fun startFocusAndMetering(
    request: FocusMeteringRequest,
    onResult: (FocusMeteringOutcome) -> Unit,
  ) {
    val factory = meteringPointFactoryProvider()
    if (factory == null || !manualCapabilities.isFocusMeteringSupported) {
      mainExecutor.execute { onResult(FocusMeteringOutcome.UNSUPPORTED) }
      return
    }
    val point =
      runCatching { factory.createPoint(request.viewX, request.viewY) }
        .getOrElse {
          mainExecutor.execute { onResult(FocusMeteringOutcome.FAILED) }
          return
        }

    fun buildAction(flags: Int): FocusMeteringAction =
      FocusMeteringAction.Builder(point, flags)
        .apply {
          if (request.lockAfAe) {
            disableAutoCancel()
          } else {
            setAutoCancelDuration(3L, TimeUnit.SECONDS)
          }
        }
        .build()

    val afAeAction = buildAction(FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
    val action =
      when {
        runCatching { camera.cameraInfo.isFocusMeteringSupported(afAeAction) }.getOrDefault(false) ->
          afAeAction
        runCatching {
          val aeOnly = buildAction(FocusMeteringAction.FLAG_AE)
          camera.cameraInfo.isFocusMeteringSupported(aeOnly)
        }.getOrDefault(false) -> buildAction(FocusMeteringAction.FLAG_AE)
        else -> {
          mainExecutor.execute { onResult(FocusMeteringOutcome.UNSUPPORTED) }
          return
        }
      }

    val future =
      runCatching { camera.cameraControl.startFocusAndMetering(action) }
        .getOrElse {
          mainExecutor.execute { onResult(FocusMeteringOutcome.FAILED) }
          return
        }
    future.addListener(
      {
        val outcome =
          try {
            val result = future.get()
            if (result.isFocusSuccessful) FocusMeteringOutcome.SUCCESS
            else FocusMeteringOutcome.NOT_FOCUSED
          } catch (e: java.util.concurrent.ExecutionException) {
            val cause = e.cause
            if (cause is CancellationException || cause is CameraControl.OperationCanceledException) {
              FocusMeteringOutcome.CANCELLED
            } else {
              FocusMeteringOutcome.FAILED
            }
          } catch (_: CancellationException) {
            FocusMeteringOutcome.CANCELLED
          } catch (_: Throwable) {
            FocusMeteringOutcome.FAILED
          }
        onResult(outcome)
      },
      mainExecutor,
    )
  }

  override fun cancelFocusAndMetering() {
    runCatching { camera.cameraControl.cancelFocusAndMetering() }
  }

  override fun setTargetRotation(rotation: Int) {
    imageCapture.targetRotation = rotation
  }

  override fun applyZoom(zoomRatio: Float) {
    applyZoomWithResult(zoomRatio) {}
  }

  override fun applyZoomWithResult(
    zoomRatio: Float,
    onResult: (Result<Unit>) -> Unit,
  ) {
    val safeZoom = ZoomLimits.clamp(zoomRatio, minZoom, maxZoom)
    val future =
      runCatching { camera.cameraControl.setZoomRatio(safeZoom) }
        .getOrElse { error ->
          mainExecutor.execute { onResult(Result.failure(error)) }
          return
        }
    future.addListener(
      {
        val outcome =
          try {
            future.get()
            Result.success(Unit)
          } catch (t: Throwable) {
            Result.failure(t)
          }
        onResult(outcome)
      },
      mainExecutor,
    )
  }

  override fun applyExposureEv(targetEv: Float) {
    val exposureState = camera.cameraInfo.exposureState
    if (!exposureState.isExposureCompensationSupported) return
    val bounds =
      ExposureLimits.resolve(
        range = exposureState.exposureCompensationRange,
        stepEv = exposureState.exposureCompensationStep.toFloat(),
      )
    if (!bounds.isSupported || !targetEv.isFinite()) return
    val index = (targetEv / bounds.stepEv).roundToInt().coerceIn(bounds.minIndex, bounds.maxIndex)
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
    physicalCameraTracker.release()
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
