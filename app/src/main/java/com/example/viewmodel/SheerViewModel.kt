package com.example.viewmodel

import android.app.Application
import android.net.Uri
import androidx.camera.core.ImageCapture
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.camera.CameraBindState
import com.example.camera.SheerCameraController
import com.example.data.SheerGalleryRepository
import com.example.data.SheerSettingsRepository
import com.example.feedback.SheerHapticCue
import com.example.feedback.SheerShutterSoundPlayer
import com.example.imaging.SheerImagingProfiles
import com.example.imaging.SheerLutRepository
import com.example.model.AntiFlickerMode
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.CameraPreset
import com.example.model.CompositionGridMode
import com.example.model.EffectiveFlashState
import com.example.model.ExposureLimits
import com.example.model.FlashMode
import com.example.model.FlashPolicy
import com.example.model.FocusIndicatorState
import com.example.model.FocusMeteringOutcome
import com.example.model.FocusMeteringRequest
import com.example.model.FocusReticlePhase
import com.example.model.GoldenSpiralOrientation
import com.example.model.LensSwitchStrategy
import com.example.model.ManualCameraSettings
import com.example.model.ManualExposureMath
import com.example.model.PhotoComparisonVersion
import com.example.model.PhotoViewerUiState
import com.example.model.PhysicalLensInfo
import com.example.model.SecondaryPanel
import com.example.model.SheerCameraCatalog
import com.example.model.SheerPhoto
import com.example.model.SheerPresets
import com.example.model.SheerResolutionResolver
import com.example.model.SheerSettings
import com.example.model.TimerOption
import com.example.model.WhiteBalancePreset
import com.example.model.ZoomLimits
import com.example.model.ZoomRequestThrottler
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SheerUiState(
  val hasCameraPermission: Boolean = false,
  val lensFacing: CameraLensFacing = CameraLensFacing.REAR,
  val selectedRearCameraId: String? = null,
  val activeLogicalLensId: String? = null,
  val flashMode: FlashMode = FlashMode.OFF,
  val preferredFlashMode: FlashMode = FlashMode.OFF,
  val isFlashExpanded: Boolean = false,
  val aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
  val timerOption: TimerOption = TimerOption.OFF,
  val zoomRatio: Float = 1.0f,
  val exposureEv: Float = 0.0f,
  val focusIndicator: FocusIndicatorState = FocusIndicatorState(),
  val manualSettings: ManualCameraSettings = ManualCameraSettings(),
  val activeSecondaryPanel: SecondaryPanel = SecondaryPanel.NONE,
  val selectedPresetId: String = SheerPresets.all.first().id,
  val isCapturing: Boolean = false,
  val countdownRemaining: Int? = null,
  val shutterBlinkTrigger: Int = 0,
  val statusMessage: String? = null,
  val isStatusError: Boolean = false,
  val photos: List<SheerPhoto> = emptyList(),
  val isGalleryLoading: Boolean = false,
  val favoritePhotoUris: Set<String> = emptySet(),
  val favoriteCameraIds: Set<String> = emptySet(),
  val selectedPhotoIds: Set<Long> = emptySet(),
  val isBulkDeleting: Boolean = false,
  val galleryNotice: String? = null,
  val viewerState: PhotoViewerUiState = PhotoViewerUiState(),
) {
  val selectedPreset: CameraPreset
    get() = SheerPresets.findById(selectedPresetId)

  val latestPhotoUri: Uri?
    get() = photos.firstOrNull()?.uri

  val isSelectionMode: Boolean
    get() = selectedPhotoIds.isNotEmpty()

  fun effectiveFlashState(hardwareHasFlash: Boolean): EffectiveFlashState {
    val camera = SheerCameraCatalog.findByPresetId(selectedPresetId)
    return FlashPolicy.resolve(
      capability = camera.capabilities.flashCapability,
      hardwareHasFlash = hardwareHasFlash,
      preferredMode = preferredFlashMode,
    )
  }
}

class SheerViewModel internal constructor(
  application: Application,
  private val settingsRepository: SheerSettingsRepository,
  private val galleryRepository: SheerGalleryRepository,
  val cameraController: SheerCameraController,
  refreshOnInit: Boolean = true,
  private val lutRepository: SheerLutRepository = SheerImagingProfiles.initialize(application),
  private val shutterSoundPlayer: SheerShutterSoundPlayer = SheerShutterSoundPlayer(application),
) : AndroidViewModel(application) {

  constructor(application: Application) : this(
    application = application,
    settingsRepository = SheerSettingsRepository(application),
    galleryRepository = SheerGalleryRepository(application),
    cameraController = SheerCameraController(application),
    refreshOnInit = true,
    lutRepository = SheerImagingProfiles.initialize(application),
    shutterSoundPlayer = SheerShutterSoundPlayer(application),
  )

  val settings: StateFlow<SheerSettings> =
    settingsRepository.settingsFlow.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5_000),
      initialValue = SheerSettings(),
    )

  val cameraBindState: StateFlow<CameraBindState> = cameraController.bindState

  private val _uiState = MutableStateFlow(SheerUiState())
  val uiState: StateFlow<SheerUiState> = _uiState.asStateFlow()

  private val _hapticEvents =
    MutableSharedFlow<SheerHapticCue>(
      extraBufferCapacity = 8,
      onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
  val hapticEvents: SharedFlow<SheerHapticCue> = _hapticEvents.asSharedFlow()

  val isSystemShutterSoundMandatory: Boolean
    get() = shutterSoundPlayer.isSystemShutterSoundMandatory

  @Volatile private var latestShutterSoundEnabled: Boolean = true
  @Volatile private var latestPhotoSavingMode: com.example.model.PhotoSavingMode =
    com.example.model.PhotoSavingMode.SAVE_BOTH
  @Volatile private var hasUserSelectedPreset: Boolean = false
  private val zoomThrottler = ZoomRequestThrottler()
  private var lastGoodRearCameraId: String? = null
  private var lastReportedResolutionFallback: String? = null
  private var lastReportedLensFallback: String? = null

  private var timerJob: Job? = null
  private var profileLoadJob: Job? = null
  private var viewerLoadJob: Job? = null
  private var focusDismissJob: Job? = null
  private var focusIndicatorSequence: Long = 0L

  init {
    viewModelScope.launch {
      settingsRepository.settingsFlow.collect { latest ->
        latestShutterSoundEnabled = latest.shutterSound
        latestPhotoSavingMode = latest.photoSavingMode
        cameraController.setAntiFlickerMode(latest.antiFlickerMode)
      }
    }
    viewModelScope.launch {
      settingsRepository.favoritePhotoUrisFlow.collect { favorites ->
        _uiState.update { it.copy(favoritePhotoUris = favorites) }
      }
    }
    viewModelScope.launch {
      settingsRepository.favoriteCameraIdsFlow.collect { favorites ->
        _uiState.update { it.copy(favoriteCameraIds = favorites) }
      }
    }
    viewModelScope.launch {
      val initialSettings = settingsRepository.settingsFlow.first()
      latestShutterSoundEnabled = initialSettings.shutterSound
      latestPhotoSavingMode = initialSettings.photoSavingMode
      val initialPreset = settingsRepository.selectedPresetIdFlow.first()
      if (!hasUserSelectedPreset) {
        _uiState.update {
          it.copy(
            aspectRatio = initialSettings.defaultAspectRatio,
            selectedPresetId = initialPreset,
          )
        }
        applyPresetProfile(initialPreset)
      }
      launch(Dispatchers.IO) {
        SheerImagingProfiles.lutAssetPathForPresetId(initialPreset)?.let { path ->
          runCatching { lutRepository.loadLut(path) }
        }
      }
      launch(Dispatchers.IO) {
        shutterSoundPlayer.preload()
      }
    }
    viewModelScope.launch {
      cameraController.bindState.collect { bind ->
        when (bind) {
          is CameraBindState.Bound -> {
            val lensFallbackNotice = bind.lensFallbackNotice
            val shouldNotifyLensFallback =
              lensFallbackNotice != null && lensFallbackNotice != lastReportedLensFallback
            if (shouldNotifyLensFallback) {
              lastReportedLensFallback = lensFallbackNotice
            } else if (lensFallbackNotice == null) {
              lastReportedLensFallback = null
            }
            lastGoodRearCameraId =
              if (lensFallbackNotice != null) null else _uiState.value.selectedRearCameraId
            val effectiveFlash = _uiState.value.effectiveFlashState(bind.effectiveHasFlash)
            cameraController.setFlashMode(effectiveFlash.effectiveMode)
            val exposureBounds = ExposureLimits.resolve(bind.exposureRange, bind.exposureStepEv)
            val fallbackNotice = bind.resolvedCaptureResolution?.fallbackNotice
            val shouldNotifyFallback =
              fallbackNotice != null && fallbackNotice != lastReportedResolutionFallback
            if (shouldNotifyFallback) {
              lastReportedResolutionFallback = fallbackNotice
            } else if (fallbackNotice == null) {
              lastReportedResolutionFallback = null
            }
            val confirmedLogicalLensId =
              if (bind.hasLogicalSubCameraSwitch) bind.activePhysicalCamera.matchedLensId else null
            _uiState.update { state ->
              val clampedZoom = state.zoomRatio.coerceIn(bind.minZoom, bind.maxZoom)
              val sanitizedManual =
                ManualExposureMath.sanitize(state.manualSettings, bind.manualCapabilities)
              val clampedEv = ExposureLimits.clampEv(state.exposureEv, exposureBounds)
              val nextNotice =
                when {
                  shouldNotifyLensFallback -> lensFallbackNotice
                  shouldNotifyFallback -> fallbackNotice
                  else -> state.statusMessage
                }
              state.copy(
                activeLogicalLensId = confirmedLogicalLensId,
                flashMode = effectiveFlash.effectiveMode,
                isFlashExpanded = if (!effectiveFlash.isControlEnabled) false else state.isFlashExpanded,
                zoomRatio = clampedZoom,
                exposureEv = clampedEv,
                manualSettings = sanitizedManual,
                activeSecondaryPanel =
                  if (state.activeSecondaryPanel == SecondaryPanel.EXPOSURE &&
                    (!exposureBounds.isSupported || sanitizedManual.isManualExposureActive)
                  ) {
                    SecondaryPanel.NONE
                  } else {
                    state.activeSecondaryPanel
                  },
                statusMessage = nextNotice,
                isStatusError =
                  if (shouldNotifyLensFallback || shouldNotifyFallback) false
                  else state.isStatusError,
              )
            }
          }
          is CameraBindState.Unavailable -> {
            val failedRearId = _uiState.value.selectedRearCameraId
            if (failedRearId != null && failedRearId != lastGoodRearCameraId) {
              val fallbackId = lastGoodRearCameraId
              _uiState.update {
                it.copy(
                  selectedRearCameraId = fallbackId,
                  activeLogicalLensId = null,
                  zoomRatio = 1.0f,
                  statusMessage = "Selected lens unavailable. Reverted to default lens.",
                  isStatusError = true,
                )
              }
            }
          }
          else -> Unit
        }
      }
    }
    viewModelScope.launch {
      cameraController.liveZoomRatio.collect { liveZoom ->
        val bound = cameraBindState.value as? CameraBindState.Bound ?: return@collect
        val clamped = ZoomLimits.clamp(liveZoom, bound.minZoom, bound.maxZoom)
        _uiState.update { state ->
          if (abs(state.zoomRatio - clamped) > 0.02f) {
            state.copy(zoomRatio = clamped)
          } else {
            state
          }
        }
      }
    }
    viewModelScope.launch {
      cameraController.zoomFailureRollback.collect { rollbackZoom ->
        val bound = cameraBindState.value as? CameraBindState.Bound ?: return@collect
        val clamped = ZoomLimits.clamp(rollbackZoom, bound.minZoom, bound.maxZoom)
        zoomThrottler.reset(clamped)
        _uiState.update { state -> state.copy(zoomRatio = clamped) }
      }
    }
    if (refreshOnInit) {
      refreshGallery()
    }
  }

  fun onCameraPermissionResult(granted: Boolean) {
    _uiState.update { it.copy(hasCameraPermission = granted) }
  }

  fun toggleFlashExpanded() {
    val hardwareHasFlash = (cameraBindState.value as? CameraBindState.Bound)?.effectiveHasFlash ?: false
    val effective = _uiState.value.effectiveFlashState(hardwareHasFlash)
    if (!effective.isControlEnabled) {
      _uiState.update { it.copy(isFlashExpanded = false) }
      return
    }
    _uiState.update { it.copy(isFlashExpanded = !it.isFlashExpanded) }
  }

  fun selectFlashMode(mode: FlashMode) {
    val hardwareHasFlash = (cameraBindState.value as? CameraBindState.Bound)?.effectiveHasFlash ?: false
    val state = _uiState.value
    val camera = SheerCameraCatalog.findByPresetId(state.selectedPresetId)
    val allowed =
      FlashPolicy.resolve(
        capability = camera.capabilities.flashCapability,
        hardwareHasFlash = hardwareHasFlash,
        preferredMode = mode,
      )
    if (!allowed.isControlEnabled) {
      cameraController.setFlashMode(FlashMode.OFF)
      _uiState.update { it.copy(flashMode = FlashMode.OFF, isFlashExpanded = false) }
      return
    }
    val changed = state.flashMode != allowed.effectiveMode
    cameraController.setFlashMode(allowed.effectiveMode)
    _uiState.update {
      it.copy(
        preferredFlashMode = mode,
        flashMode = allowed.effectiveMode,
        isFlashExpanded = false,
      )
    }
    if (changed) {
      _hapticEvents.tryEmit(SheerHapticCue.SELECTION_TICK)
    }
  }

  fun toggleLensFacing() {
    val state = _uiState.value
    if (state.isCapturing) return
    val next =
      if (state.lensFacing == CameraLensFacing.REAR) CameraLensFacing.FRONT
      else CameraLensFacing.REAR
    val knownFacings =
      (cameraBindState.value as? CameraBindState.Bound)?.availableLensFacings
        ?: cameraController.availableLensFacings.value
    if (knownFacings.isNotEmpty() && next !in knownFacings) {
      return
    }
    cancelPendingTimer()
    resetFocusState()
    zoomThrottler.reset(1.0f)
    cameraController.applyExposureEv(0.0f)
    _uiState.update {
      it.copy(
        lensFacing = next,
        selectedRearCameraId = null,
        activeLogicalLensId = null,
        zoomRatio = 1.0f,
        exposureEv = 0.0f,
        isFlashExpanded = false,
      )
    }
    _hapticEvents.tryEmit(SheerHapticCue.CAMERA_SWITCH)
  }

  fun selectPhysicalLens(lens: PhysicalLensInfo) {
    val state = _uiState.value
    if (state.isCapturing || state.lensFacing != CameraLensFacing.REAR) return
    val bound = cameraBindState.value as? CameraBindState.Bound ?: return
    cancelPendingTimer()
    resetFocusState()
    if (lens.switchStrategy == LensSwitchStrategy.LOGICAL_ZOOM_TARGET) {
      val bounds = ZoomLimits.resolveBounds(bound.minZoom, bound.maxZoom)
      val targetZoom = ZoomLimits.clamp(lens.zoomHint, bounds.minZoom, bounds.maxZoom)
      zoomThrottler.reset(targetZoom)
      cameraController.applyZoom(targetZoom)
      // Do not claim the requested sensor is active until CaptureResult confirms it.
      _uiState.update {
        it.copy(
          activeLogicalLensId = bound.activePhysicalCamera.matchedLensId,
          zoomRatio = targetZoom,
          isFlashExpanded = false,
        )
      }
    } else {
      zoomThrottler.reset(1.0f)
      cameraController.applyExposureEv(0.0f)
      _uiState.update {
        it.copy(
          selectedRearCameraId = lens.cameraId,
          activeLogicalLensId = null,
          zoomRatio = 1.0f,
          exposureEv = 0.0f,
          isFlashExpanded = false,
        )
      }
    }
    _hapticEvents.tryEmit(SheerHapticCue.CAMERA_SWITCH)
  }

  fun selectPreset(preset: CameraPreset) {
    if (_uiState.value.isCapturing) return
    hasUserSelectedPreset = true
    val state = _uiState.value
    val changed = state.selectedPresetId != preset.id
    val bound = cameraBindState.value as? CameraBindState.Bound
    val camera = SheerCameraCatalog.findByPresetId(preset.id)
    val effectiveFlash =
      FlashPolicy.resolve(
        capability = camera.capabilities.flashCapability,
        hardwareHasFlash = bound?.effectiveHasFlash ?: false,
        preferredMode = state.preferredFlashMode,
      )
    val preservedZoom =
      if (bound != null) state.zoomRatio.coerceIn(bound.minZoom, bound.maxZoom)
      else state.zoomRatio

    // Update flash mode directly on the active ImageCapture session without rebinding CameraX.
    cameraController.setFlashMode(effectiveFlash.effectiveMode)

    _uiState.update {
      it.copy(
        selectedPresetId = preset.id,
        aspectRatio = preset.recommendedAspect,
        flashMode = effectiveFlash.effectiveMode,
        isFlashExpanded = if (!effectiveFlash.isControlEnabled) false else it.isFlashExpanded,
        zoomRatio = preservedZoom,
      )
    }
    viewModelScope.launch { settingsRepository.updateSelectedPresetId(preset.id) }
    applyPresetProfile(preset.id)
    if (changed) {
      _hapticEvents.tryEmit(SheerHapticCue.SELECTION_TICK)
    }
  }

  fun toggleFavoriteCamera(cameraId: String) {
    _hapticEvents.tryEmit(SheerHapticCue.FAVORITE_TOGGLE)
    viewModelScope.launch {
      settingsRepository.toggleFavoriteCamera(cameraId)
    }
  }

  private fun applyPresetProfile(presetId: String) {
    profileLoadJob?.cancel()
    if (SheerImagingProfiles.isCached(presetId, lutRepository)) {
      try {
        cameraController.setImagingProfile(SheerImagingProfiles.forPresetId(presetId, lutRepository))
      } catch (t: Throwable) {
        _uiState.update {
          it.copy(
            statusMessage =
              t.localizedMessage?.takeIf { msg -> msg.isNotBlank() }
                ?: "Unable to load camera imaging profile.",
            isStatusError = true,
          )
        }
      }
      return
    }

    profileLoadJob =
      viewModelScope.launch {
        try {
          val resolved =
            withContext(Dispatchers.IO) {
              SheerImagingProfiles.forPresetId(presetId, lutRepository)
            }
          if (_uiState.value.selectedPresetId == presetId) {
            cameraController.setImagingProfile(resolved)
          }
        } catch (t: Throwable) {
          if (_uiState.value.selectedPresetId == presetId) {
            _uiState.update {
              it.copy(
                statusMessage =
                  t.localizedMessage?.takeIf { msg -> msg.isNotBlank() }
                    ?: "Unable to load camera imaging profile.",
                isStatusError = true,
              )
            }
          }
        }
      }
  }

  fun toggleSecondaryPanel(panel: SecondaryPanel) {
    _uiState.update {
      it.copy(
        activeSecondaryPanel =
          if (it.activeSecondaryPanel == panel) SecondaryPanel.NONE else panel,
        isFlashExpanded = false,
      )
    }
  }

  fun setZoomRatio(zoom: Float, force: Boolean = true) {
    val bound = cameraBindState.value as? CameraBindState.Bound
    val bounds =
      ZoomLimits.resolveBounds(
        reportedMinZoom = bound?.minZoom ?: ZoomLimits.DEFAULT_MIN_ZOOM,
        reportedMaxZoom = bound?.maxZoom ?: ZoomLimits.DEFAULT_MAX_ZOOM,
      )
    val clamped = ZoomLimits.clamp(zoom, bounds.minZoom, bounds.maxZoom)
    if (zoomThrottler.shouldDispatch(clamped, force = force)) {
      cameraController.applyZoom(clamped)
    }
    _uiState.update { state ->
      val confirmedLogicalLens =
        if (bound != null && bound.hasLogicalSubCameraSwitch) {
          bound.activePhysicalCamera.matchedLensId
        } else {
          state.activeLogicalLensId
        }
      state.copy(zoomRatio = clamped, activeLogicalLensId = confirmedLogicalLens)
    }
  }

  fun setExposureEv(ev: Float) {
    val bound = cameraBindState.value as? CameraBindState.Bound
    val bounds = ExposureLimits.resolve(bound?.exposureRange, bound?.exposureStepEv ?: 0f)
    if (!bounds.isSupported || _uiState.value.manualSettings.isManualExposureActive) {
      if (!bounds.isSupported) {
        _uiState.update { it.copy(exposureEv = 0.0f) }
      }
      return
    }
    val clamped = ExposureLimits.clampEv(ev, bounds)
    cameraController.applyExposureEv(clamped)
    _uiState.update { it.copy(exposureEv = clamped) }
  }

  fun onViewfinderFocusTap(
    viewX: Float,
    viewY: Float,
    normalizedX: Float,
    normalizedY: Float,
  ) {
    triggerFocusMetering(
      FocusMeteringRequest(
        viewX = viewX,
        viewY = viewY,
        normalizedX = normalizedX.coerceIn(0f, 1f),
        normalizedY = normalizedY.coerceIn(0f, 1f),
        lockAfAe = false,
      ),
    )
  }

  fun onViewfinderFocusLongPress(
    viewX: Float,
    viewY: Float,
    normalizedX: Float,
    normalizedY: Float,
  ) {
    triggerFocusMetering(
      FocusMeteringRequest(
        viewX = viewX,
        viewY = viewY,
        normalizedX = normalizedX.coerceIn(0f, 1f),
        normalizedY = normalizedY.coerceIn(0f, 1f),
        lockAfAe = true,
      ),
    )
  }

  private fun triggerFocusMetering(request: FocusMeteringRequest) {
    val bound = cameraBindState.value as? CameraBindState.Bound ?: return
    focusDismissJob?.cancel()
    val requestId = ++focusIndicatorSequence

    if (!bound.manualCapabilities.isFocusMeteringSupported) {
      _uiState.update {
        it.copy(
          focusIndicator =
            FocusIndicatorState(
              normalizedX = request.normalizedX,
              normalizedY = request.normalizedY,
              phase = FocusReticlePhase.FAILED,
              isAfAeLocked = false,
              requestId = requestId,
            ),
        )
      }
      scheduleFocusReticleFade(requestId, delayMs = 700L)
      return
    }

    _uiState.update {
      it.copy(
        focusIndicator =
          FocusIndicatorState(
            normalizedX = request.normalizedX,
            normalizedY = request.normalizedY,
            phase = FocusReticlePhase.FOCUSING,
            isAfAeLocked = false,
            requestId = requestId,
          ),
      )
    }

    cameraController.startFocusAndMetering(request) { outcome ->
      if (_uiState.value.focusIndicator.requestId != requestId) return@startFocusAndMetering
      when (outcome) {
        FocusMeteringOutcome.SUCCESS -> {
          if (request.lockAfAe) {
            _uiState.update {
              it.copy(
                focusIndicator =
                  it.focusIndicator.copy(
                    phase = FocusReticlePhase.LOCKED,
                    isAfAeLocked = true,
                  ),
              )
            }
            _hapticEvents.tryEmit(SheerHapticCue.SELECTION_TICK)
          } else {
            _uiState.update {
              it.copy(
                focusIndicator =
                  it.focusIndicator.copy(
                    phase = FocusReticlePhase.FOCUSED,
                    isAfAeLocked = false,
                  ),
              )
            }
            scheduleFocusReticleFade(requestId, delayMs = 950L)
          }
        }
        FocusMeteringOutcome.CANCELLED -> {
          _uiState.update { it.copy(focusIndicator = FocusIndicatorState()) }
        }
        FocusMeteringOutcome.NOT_FOCUSED,
        FocusMeteringOutcome.UNSUPPORTED,
        FocusMeteringOutcome.FAILED,
        -> {
          _uiState.update {
            it.copy(
              focusIndicator =
                it.focusIndicator.copy(
                  phase = FocusReticlePhase.FAILED,
                  isAfAeLocked = false,
                ),
            )
          }
          scheduleFocusReticleFade(requestId, delayMs = 750L)
        }
      }
    }
  }

  private fun scheduleFocusReticleFade(requestId: Long, delayMs: Long) {
    focusDismissJob?.cancel()
    focusDismissJob =
      viewModelScope.launch {
        delay(delayMs)
        _uiState.update { state ->
          if (state.focusIndicator.requestId == requestId && !state.focusIndicator.isAfAeLocked) {
            state.copy(focusIndicator = FocusIndicatorState())
          } else {
            state
          }
        }
      }
  }

  fun resetFocusState() {
    focusDismissJob?.cancel()
    focusDismissJob = null
    focusIndicatorSequence++
    cameraController.cancelFocusAndMetering()
    _uiState.update { state ->
      if (state.focusIndicator.isVisible || state.focusIndicator.isAfAeLocked) {
        state.copy(focusIndicator = FocusIndicatorState())
      } else {
        state
      }
    }
  }

  fun setWhiteBalance(preset: WhiteBalancePreset) {
    val bound = cameraBindState.value as? CameraBindState.Bound ?: return
    val allowed =
      if (preset in bound.manualCapabilities.supportedWhiteBalancePresets) preset
      else WhiteBalancePreset.AUTO
    val updated = _uiState.value.manualSettings.copy(whiteBalance = allowed)
    cameraController.applyManualSettings(updated)
    _uiState.update { it.copy(manualSettings = updated) }
  }

  fun setManualIso(iso: Int?) {
    val bound = cameraBindState.value as? CameraBindState.Bound ?: return
    val caps = bound.manualCapabilities
    if (!caps.supportsManualIso && iso != null) return
    val safeIso = iso?.let { ManualExposureMath.clampIso(it, caps) }
    val updated = _uiState.value.manualSettings.copy(iso = safeIso)
    cameraController.applyManualSettings(updated)
    _uiState.update { it.copy(manualSettings = updated) }
  }

  fun setManualShutterSpeed(shutterNs: Long?) {
    val bound = cameraBindState.value as? CameraBindState.Bound ?: return
    val caps = bound.manualCapabilities
    if (!caps.supportsManualShutter && shutterNs != null) return
    val safeShutter = shutterNs?.let { ManualExposureMath.clampShutterNs(it, caps) }
    val updated = _uiState.value.manualSettings.copy(shutterSpeedNs = safeShutter)
    cameraController.applyManualSettings(updated)
    _uiState.update { it.copy(manualSettings = updated) }
  }

  fun resetManualSettings() {
    val reset = ManualCameraSettings()
    cameraController.applyManualSettings(reset)
    _uiState.update { it.copy(manualSettings = reset) }
  }

  fun setTimerOption(option: TimerOption) {
    val changed = _uiState.value.timerOption != option
    _uiState.update { it.copy(timerOption = option, activeSecondaryPanel = SecondaryPanel.NONE) }
    if (changed) {
      _hapticEvents.tryEmit(SheerHapticCue.SELECTION_TICK)
    }
  }

  fun setAspectRatio(option: AspectRatioOption) {
    if (_uiState.value.isCapturing) return
    val changed = _uiState.value.aspectRatio != option
    _uiState.update { it.copy(aspectRatio = option, activeSecondaryPanel = SecondaryPanel.NONE) }
    if (changed) {
      _hapticEvents.tryEmit(SheerHapticCue.SELECTION_TICK)
    }
  }

  fun cancelPendingTimer() {
    timerJob?.cancel()
    timerJob = null
    _uiState.update { it.copy(countdownRemaining = null) }
  }

  fun onShutterPressed() {
    val state = _uiState.value
    if (state.isCapturing || cameraBindState.value !is CameraBindState.Bound) return

    if (state.countdownRemaining != null) {
      cancelPendingTimer()
      return
    }

    val seconds = state.timerOption.seconds
    if (seconds > 0) {
      timerJob?.cancel()
      timerJob =
        viewModelScope.launch {
          for (remaining in seconds downTo 1) {
            _uiState.update { it.copy(countdownRemaining = remaining) }
            delay(1000L)
          }
          _uiState.update { it.copy(countdownRemaining = null) }
          if (cameraBindState.value is CameraBindState.Bound) {
            executeCapture()
          }
        }
    } else {
      executeCapture()
    }
  }

  private fun executeCapture() {
    val snapshot = _uiState.value
    val currentPreset = snapshot.selectedPreset
    val captureAspect = snapshot.aspectRatio

    _uiState.update {
      it.copy(
        isCapturing = true,
        shutterBlinkTrigger = it.shutterBlinkTrigger + 1,
        statusMessage = null,
        isStatusError = false,
      )
    }
    shutterSoundPlayer.playCaptureShutter(
      presetId = currentPreset.id,
      userSoundEnabled = latestShutterSoundEnabled,
    )

    val tempCaptureFile = galleryRepository.createTempCaptureFile()
    val outputOptions = ImageCapture.OutputFileOptions.Builder(tempCaptureFile).build()

    cameraController.capturePhoto(
      outputOptions = outputOptions,
      onSuccess = {
        viewModelScope.launch {
          try {
            val captureProfile =
              withContext(Dispatchers.IO) {
                SheerImagingProfiles.forPresetId(currentPreset.id, lutRepository)
              }
            val savedPhoto =
              galleryRepository.finalizeCapturedPhoto(
                tempCaptureFile = tempCaptureFile,
                presetCode = currentPreset.code,
                presetName = currentPreset.name,
                targetAspectRatio = captureAspect,
                imagingProfile = captureProfile,
                photoSavingMode = latestPhotoSavingMode,
              )
            _uiState.update { state ->
              val updated = listOf(savedPhoto) + state.photos.filterNot { it.id == savedPhoto.id }
              state.copy(
                isCapturing = false,
                statusMessage = "Frame saved",
                isStatusError = false,
                photos = updated,
              )
            }
            _hapticEvents.tryEmit(SheerHapticCue.CAPTURE_SUCCESS)
          } catch (cancel: kotlinx.coroutines.CancellationException) {
            tempCaptureFile.delete()
            throw cancel
          } catch (t: Throwable) {
            tempCaptureFile.delete()
            _uiState.update {
              it.copy(
                isCapturing = false,
                statusMessage =
                  t.localizedMessage?.takeIf { msg -> msg.isNotBlank() }
                    ?: "Unable to process and save ${currentPreset.name} photo.",
                isStatusError = true,
              )
            }
            _hapticEvents.tryEmit(SheerHapticCue.CAPTURE_FAILURE)
          }
        }
      },
      onError = { errorMsg ->
        tempCaptureFile.delete()
        _uiState.update {
          it.copy(
            isCapturing = false,
            statusMessage = errorMsg,
            isStatusError = true,
          )
        }
        _hapticEvents.tryEmit(SheerHapticCue.CAPTURE_FAILURE)
      },
    )
  }

  fun clearStatusMessage() {
    _uiState.update { it.copy(statusMessage = null, isStatusError = false) }
  }

  fun clearGalleryNotice() {
    _uiState.update { it.copy(galleryNotice = null) }
  }

  fun toggleFavorite(photo: SheerPhoto) {
    _hapticEvents.tryEmit(SheerHapticCue.FAVORITE_TOGGLE)
    viewModelScope.launch {
      settingsRepository.toggleFavoritePhoto(photo.uri.toString())
    }
  }

  fun enterSelectionMode(photo: SheerPhoto) {
    _uiState.update { state ->
      state.copy(
        selectedPhotoIds = state.selectedPhotoIds + photo.id,
        galleryNotice = null,
      )
    }
  }

  fun togglePhotoSelection(photo: SheerPhoto) {
    _uiState.update { state ->
      val updated =
        if (photo.id in state.selectedPhotoIds) {
          state.selectedPhotoIds - photo.id
        } else {
          state.selectedPhotoIds + photo.id
        }
      state.copy(selectedPhotoIds = updated)
    }
  }

  fun selectAllPhotos() {
    _uiState.update { state ->
      state.copy(selectedPhotoIds = state.photos.map { it.id }.toSet())
    }
  }

  fun clearPhotoSelection() {
    _uiState.update { it.copy(selectedPhotoIds = emptySet()) }
  }

  fun refreshGallery() {
    viewModelScope.launch {
      _uiState.update { it.copy(isGalleryLoading = true) }
      val loaded = galleryRepository.loadSheerPhotos()
      _uiState.update { state ->
        val validIds = loaded.map { it.id }.toSet()
        state.copy(
          photos = loaded,
          selectedPhotoIds = state.selectedPhotoIds.intersect(validIds),
          isGalleryLoading = false,
        )
      }
    }
  }

  fun loadViewerPhoto(photo: SheerPhoto?) {
    viewerLoadJob?.cancel()
    if (photo == null) {
      _uiState.update { it.copy(viewerState = PhotoViewerUiState()) }
      return
    }
    val targetId = photo.id
    _uiState.update {
      it.copy(
        viewerState =
          PhotoViewerUiState(
            photoId = targetId,
            isLoadingInfo = true,
            captureInfo = null,
            selectedVersion = PhotoComparisonVersion.SHEER,
            originalLoadFailed = false,
          ),
      )
    }
    viewerLoadJob =
      viewModelScope.launch {
        val info = galleryRepository.loadPhotoCaptureInfo(photo)
        _uiState.update { state ->
          if (state.viewerState.photoId != targetId) {
            state
          } else {
            state.copy(
              viewerState =
                state.viewerState.copy(
                  isLoadingInfo = false,
                  captureInfo = info,
                  selectedVersion = PhotoComparisonVersion.SHEER,
                  originalLoadFailed = false,
                ),
            )
          }
        }
      }
  }

  fun selectViewerVersion(version: PhotoComparisonVersion) {
    _uiState.update { state ->
      val viewer = state.viewerState
      if (version == PhotoComparisonVersion.ORIGINAL) {
        val info = viewer.captureInfo
        if (info == null || !info.hasOriginalBackup || info.originalBackupUri == null) {
          return@update state
        }
      }
      state.copy(
        viewerState =
          viewer.copy(
            selectedVersion = version,
            originalLoadFailed = false,
          ),
      )
    }
  }

  fun onOriginalImageLoadFailed(photoId: Long) {
    _uiState.update { state ->
      val viewer = state.viewerState
      if (viewer.photoId != photoId) {
        return@update state
      }
      val updatedInfo =
        viewer.captureInfo?.copy(
          hasOriginalBackup = false,
          originalBackupUri = null,
        )
      state.copy(
        viewerState =
          viewer.copy(
            captureInfo = updatedInfo,
            selectedVersion = PhotoComparisonVersion.SHEER,
            originalLoadFailed = true,
          ),
      )
    }
  }

  fun clearViewerComparisonNotice() {
    _uiState.update { state ->
      state.copy(viewerState = state.viewerState.copy(originalLoadFailed = false))
    }
  }

  fun clearViewerState() {
    viewerLoadJob?.cancel()
    viewerLoadJob = null
    _uiState.update { it.copy(viewerState = PhotoViewerUiState()) }
  }

  fun deletePhoto(photo: SheerPhoto, onDeleted: () -> Unit = {}) {
    _hapticEvents.tryEmit(SheerHapticCue.DESTRUCTIVE_CONFIRM)
    viewModelScope.launch {
      val removed = galleryRepository.deletePhoto(photo)
      if (removed) {
        settingsRepository.removeFavoritePhotos(listOf(photo.uri.toString()))
        _uiState.update { state ->
          val nextViewer =
            if (state.viewerState.photoId == photo.id) PhotoViewerUiState()
            else state.viewerState
          state.copy(
            photos = state.photos.filterNot { it.id == photo.id },
            selectedPhotoIds = state.selectedPhotoIds - photo.id,
            galleryNotice = null,
            viewerState = nextViewer,
          )
        }
        onDeleted()
      } else {
        _uiState.update {
          it.copy(
            galleryNotice =
              "Could not delete ${photo.displayName}. The frame remains in your gallery.",
          )
        }
      }
    }
  }

  fun deleteSelectedPhotos() {
    val snapshot = _uiState.value
    if (snapshot.isBulkDeleting) return
    val selectedIds = snapshot.selectedPhotoIds
    if (selectedIds.isEmpty()) return
    val targets = snapshot.photos.filter { it.id in selectedIds }
    if (targets.isEmpty()) {
      clearPhotoSelection()
      return
    }

    _hapticEvents.tryEmit(SheerHapticCue.DESTRUCTIVE_CONFIRM)
    _uiState.update { it.copy(isBulkDeleting = true, galleryNotice = null) }
    viewModelScope.launch {
      val result = galleryRepository.deletePhotos(targets)
      val deletedIds = result.deletedPhotos.map { it.id }.toSet()
      val deletedUris = result.deletedPhotos.map { it.uri.toString() }
      if (deletedUris.isNotEmpty()) {
        settingsRepository.removeFavoritePhotos(deletedUris)
      }

      val notice =
        when {
          result.allSucceeded -> {
            val count = result.deletedCount
            if (count == 1) "Deleted 1 frame" else "Deleted $count frames"
          }
          result.deletedCount == 0 -> {
            val count = result.failedCount
            val label = if (count == 1) "1 frame" else "$count frames"
            "Could not delete $label. No frames were removed."
          }
          else -> {
            val deletedLabel =
              if (result.deletedCount == 1) "1 frame" else "${result.deletedCount} frames"
            val failedLabel =
              if (result.failedCount == 1) "1 frame" else "${result.failedCount} frames"
            "Deleted $deletedLabel; $failedLabel could not be deleted and remain in your gallery."
          }
        }

      _uiState.update { state ->
        state.copy(
          photos = state.photos.filterNot { it.id in deletedIds },
          selectedPhotoIds = emptySet(),
          isBulkDeleting = false,
          galleryNotice = notice,
        )
      }
    }
  }

  fun updateShowGrid(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.updateShowGrid(enabled) }
  }

  fun updateCompositionGrid(mode: CompositionGridMode) {
    viewModelScope.launch { settingsRepository.updateCompositionGrid(mode) }
    _hapticEvents.tryEmit(SheerHapticCue.SELECTION_TICK)
  }

  fun cycleGoldenSpiralOrientation() {
    val next = settings.value.goldenSpiralOrientation.next()
    viewModelScope.launch { settingsRepository.updateGoldenSpiralOrientation(next) }
    _hapticEvents.tryEmit(SheerHapticCue.SELECTION_TICK)
  }

  fun updateGoldenSpiralOrientation(orientation: GoldenSpiralOrientation) {
    viewModelScope.launch { settingsRepository.updateGoldenSpiralOrientation(orientation) }
    _hapticEvents.tryEmit(SheerHapticCue.SELECTION_TICK)
  }

  fun updatePreferredCaptureResolution(resolutionKey: String) {
    val bound = cameraBindState.value as? CameraBindState.Bound
    val resolved =
      if (bound != null && bound.supportedResolutions.isNotEmpty()) {
        SheerResolutionResolver.resolvePreference(
          preferredKey = resolutionKey,
          supportedSizes = bound.supportedResolutions,
          targetAspectRatio = _uiState.value.aspectRatio,
        )
      } else {
        null
      }
    if (resolved != null && resolved.usedFallback && resolved.fallbackNotice != null) {
      _uiState.update {
        it.copy(statusMessage = resolved.fallbackNotice, isStatusError = false)
      }
      return
    }
    lastReportedResolutionFallback = null
    viewModelScope.launch { settingsRepository.updatePreferredCaptureResolution(resolutionKey) }
    _hapticEvents.tryEmit(SheerHapticCue.SELECTION_TICK)
  }

  fun updateTactileHaptics(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.updateTactileHaptics(enabled) }
  }

  fun updateShutterSound(enabled: Boolean) {
    latestShutterSoundEnabled = enabled
    viewModelScope.launch { settingsRepository.updateShutterSound(enabled) }
  }

  fun updateShutterBlink(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.updateShutterBlink(enabled) }
  }

  fun updateAntiFlickerMode(mode: AntiFlickerMode) {
    cameraController.setAntiFlickerMode(mode)
    viewModelScope.launch { settingsRepository.updateAntiFlickerMode(mode) }
    _hapticEvents.tryEmit(SheerHapticCue.SELECTION_TICK)
  }

  fun updatePhotoSavingMode(mode: com.example.model.PhotoSavingMode) {
    latestPhotoSavingMode = mode
    viewModelScope.launch { settingsRepository.updatePhotoSavingMode(mode) }
    _hapticEvents.tryEmit(SheerHapticCue.SELECTION_TICK)
  }

  fun updateDefaultAspectRatio(option: AspectRatioOption) {
    viewModelScope.launch {
      settingsRepository.updateDefaultAspectRatio(option)
      _uiState.update { it.copy(aspectRatio = option) }
    }
  }

  fun updateIvoryGallerySurface(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.updateIvoryGallerySurface(enabled) }
  }

  override fun onCleared() {
    super.onCleared()
    timerJob?.cancel()
    profileLoadJob?.cancel()
    viewerLoadJob?.cancel()
    shutterSoundPlayer.release()
    cameraController.unbind()
  }
}
