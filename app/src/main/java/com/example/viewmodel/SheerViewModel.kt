package com.example.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.camera.CameraBindState
import com.example.camera.SheerCameraController
import com.example.data.SheerGalleryRepository
import com.example.data.SheerSettingsRepository
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.CameraPreset
import com.example.model.FlashMode
import com.example.model.SecondaryPanel
import com.example.model.SheerPhoto
import com.example.model.SheerPresets
import com.example.model.SheerSettings
import com.example.model.TimerOption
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

class SheerViewModel(application: Application) : AndroidViewModel(application) {

  private val settingsRepository = SheerSettingsRepository(application)
  private val galleryRepository = SheerGalleryRepository(application)
  val cameraController = SheerCameraController(application)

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
    }
    refreshGallery()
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
    _uiState.update {
      val next =
        if (it.lensFacing == CameraLensFacing.REAR) CameraLensFacing.FRONT
        else CameraLensFacing.REAR
      it.copy(lensFacing = next, zoomRatio = 1.0f, isFlashExpanded = false)
    }
  }

  fun selectPreset(preset: CameraPreset) {
    viewModelScope.launch { settingsRepository.updateSelectedPresetId(preset.id) }
    _uiState.update {
      it.copy(
        selectedPresetId = preset.id,
        aspectRatio = preset.recommendedAspect,
      )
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
    _uiState.update { it.copy(aspectRatio = option, activeSecondaryPanel = SecondaryPanel.NONE) }
  }

  fun onShutterPressed() {
    val state = _uiState.value
    if (state.isCapturing || cameraBindState.value !is CameraBindState.Bound) return

    if (state.countdownRemaining != null) {
      timerJob?.cancel()
      _uiState.update { it.copy(countdownRemaining = null) }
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
          executeCapture()
        }
    } else {
      executeCapture()
    }
  }

  private fun executeCapture() {
    val currentPreset = _uiState.value.selectedPreset
    _uiState.update {
      it.copy(
        isCapturing = true,
        shutterBlinkTrigger = it.shutterBlinkTrigger + 1,
        statusMessage = null,
      )
    }

    val outputOptions = galleryRepository.createOutputFileOptions(currentPreset.code)
    cameraController.capturePhoto(
      outputOptions = outputOptions,
      onSuccess = {
        _uiState.update {
          it.copy(
            isCapturing = false,
            statusMessage = "Frame saved",
          )
        }
        refreshGallery()
      },
      onError = { errorMsg ->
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
    cameraController.unbind()
  }
}
