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
import com.example.imaging.SheerImagingProfiles
import com.example.imaging.SheerLutRepository
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.CameraPreset
import com.example.model.FlashMode
import com.example.model.SecondaryPanel
import com.example.model.SheerPhoto
import com.example.model.SheerPresets
import com.example.model.SheerSettings
import com.example.model.TimerOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SheerUiState(
  val hasCameraPermission: Boolean = false,
  val lensFacing: CameraLensFacing = CameraLensFacing.REAR,
  val flashMode: FlashMode = FlashMode.OFF,
  val isFlashExpanded: Boolean = false,
  val aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
  val timerOption: TimerOption = TimerOption.OFF,
  val zoomRatio: Float = 1.0f,
  val exposureEv: Float = 0.0f,
  val activeSecondaryPanel: SecondaryPanel = SecondaryPanel.NONE,
  val selectedPresetId: String = SheerPresets.all.first().id,
  val isCapturing: Boolean = false,
  val countdownRemaining: Int? = null,
  val shutterBlinkTrigger: Int = 0,
  val statusMessage: String? = null,
  val photos: List<SheerPhoto> = emptyList(),
  val isGalleryLoading: Boolean = false,
) {
  val selectedPreset: CameraPreset
    get() = SheerPresets.findById(selectedPresetId)

  val latestPhotoUri: Uri?
    get() = photos.firstOrNull()?.uri
}

class SheerViewModel internal constructor(
  application: Application,
  private val settingsRepository: SheerSettingsRepository,
  private val galleryRepository: SheerGalleryRepository,
  val cameraController: SheerCameraController,
  refreshOnInit: Boolean = true,
  private val lutRepository: SheerLutRepository = SheerImagingProfiles.initialize(application),
) : AndroidViewModel(application) {

  constructor(application: Application) : this(
    application = application,
    settingsRepository = SheerSettingsRepository(application),
    galleryRepository = SheerGalleryRepository(application),
    cameraController = SheerCameraController(application),
    refreshOnInit = true,
    lutRepository = SheerImagingProfiles.initialize(application),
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

  private var timerJob: Job? = null
  private var profileLoadJob: Job? = null

  init {
    viewModelScope.launch {
      val initialSettings = settingsRepository.settingsFlow.first()
      val initialPreset = settingsRepository.selectedPresetIdFlow.first()
      _uiState.update {
        it.copy(
          aspectRatio = initialSettings.defaultAspectRatio,
          selectedPresetId = initialPreset,
        )
      }
      applyPresetProfile(initialPreset)
      launch(Dispatchers.IO) {
        runCatching { lutRepository.preload(SheerImagingProfiles.ALL_LUT_ASSETS) }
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
    _uiState.update { it.copy(isFlashExpanded = !it.isFlashExpanded) }
  }

  fun selectFlashMode(mode: FlashMode) {
    cameraController.setFlashMode(mode)
    _uiState.update { it.copy(flashMode = mode, isFlashExpanded = false) }
  }

  fun toggleLensFacing() {
    val state = _uiState.value
    if (state.isCapturing) return
    cancelPendingTimer()
    _uiState.update {
      val next =
        if (it.lensFacing == CameraLensFacing.REAR) CameraLensFacing.FRONT
        else CameraLensFacing.REAR
      it.copy(
        lensFacing = next,
        zoomRatio = 1.0f,
        exposureEv = 0.0f,
        isFlashExpanded = false,
      )
    }
  }

  fun selectPreset(preset: CameraPreset) {
    if (_uiState.value.isCapturing) return
    _uiState.update {
      it.copy(
        selectedPresetId = preset.id,
        aspectRatio = preset.recommendedAspect,
      )
    }
    viewModelScope.launch { settingsRepository.updateSelectedPresetId(preset.id) }
    applyPresetProfile(preset.id)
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

  fun setZoomRatio(zoom: Float) {
    val bound = cameraBindState.value as? CameraBindState.Bound
    val min = bound?.minZoom ?: 1.0f
    val max = bound?.maxZoom ?: 4.0f
    val clamped = zoom.coerceIn(min, max)
    cameraController.applyZoom(clamped)
    _uiState.update { it.copy(zoomRatio = clamped) }
  }

  fun setExposureEv(ev: Float) {
    val clamped = ev.coerceIn(-2.0f, 2.0f)
    cameraController.applyExposureEv(clamped)
    _uiState.update { it.copy(exposureEv = clamped) }
  }

  fun setTimerOption(option: TimerOption) {
    _uiState.update { it.copy(timerOption = option, activeSecondaryPanel = SecondaryPanel.NONE) }
  }

  fun setAspectRatio(option: AspectRatioOption) {
    if (_uiState.value.isCapturing) return
    _uiState.update { it.copy(aspectRatio = option, activeSecondaryPanel = SecondaryPanel.NONE) }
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
      )
    }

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
              )
            _uiState.update { state ->
              val updated = listOf(savedPhoto) + state.photos.filterNot { it.id == savedPhoto.id }
              state.copy(
                isCapturing = false,
                statusMessage = "Frame saved",
                photos = updated,
              )
            }
          } catch (t: Throwable) {
            tempCaptureFile.delete()
            _uiState.update {
              it.copy(
                isCapturing = false,
                statusMessage =
                  t.localizedMessage?.takeIf { msg -> msg.isNotBlank() }
                    ?: "Unable to process and save ${currentPreset.name} photo.",
              )
            }
          }
        }
      },
      onError = { errorMsg ->
        tempCaptureFile.delete()
        _uiState.update {
          it.copy(
            isCapturing = false,
            statusMessage = errorMsg,
          )
        }
      },
    )
  }

  fun clearStatusMessage() {
    _uiState.update { it.copy(statusMessage = null) }
  }

  fun refreshGallery() {
    viewModelScope.launch {
      _uiState.update { it.copy(isGalleryLoading = true) }
      val loaded = galleryRepository.loadSheerPhotos()
      _uiState.update { it.copy(photos = loaded, isGalleryLoading = false) }
    }
  }

  fun deletePhoto(photo: SheerPhoto, onDeleted: () -> Unit = {}) {
    viewModelScope.launch {
      val removed = galleryRepository.deletePhoto(photo)
      if (removed) {
        _uiState.update { state ->
          state.copy(photos = state.photos.filterNot { it.id == photo.id })
        }
        onDeleted()
      }
    }
  }

  fun updateShowGrid(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.updateShowGrid(enabled) }
  }

  fun updateTactileHaptics(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.updateTactileHaptics(enabled) }
  }

  fun updateShutterBlink(enabled: Boolean) {
    viewModelScope.launch { settingsRepository.updateShutterBlink(enabled) }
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
    cameraController.unbind()
  }
}
