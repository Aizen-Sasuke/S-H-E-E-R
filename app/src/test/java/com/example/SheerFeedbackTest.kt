package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import android.util.Range
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import com.example.camera.CameraBackend
import com.example.camera.CameraBindConfig
import com.example.camera.CameraBindState
import com.example.camera.CameraProviderHandle
import com.example.camera.CameraSessionHandle
import com.example.camera.SheerCameraController
import com.example.data.SheerGalleryRepository
import com.example.data.SheerSettingsRepository
import com.example.feedback.AndroidSoundPoolBackend
import com.example.feedback.DeviceShutterPolicy
import com.example.feedback.SheerHapticCue
import com.example.feedback.SheerHapticFeedback
import com.example.feedback.SheerShutterSoundPlayer
import com.example.feedback.ShutterSoundBackend
import com.example.feedback.ShutterSoundProfile
import com.example.feedback.ShutterSoundResult
import com.example.feedback.HapticBackend
import com.example.imaging.ImagingProfileSpec
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.FlashMode
import com.example.model.SheerPhoto
import com.example.model.SheerPresets
import com.example.model.TimerOption
import com.example.viewmodel.SheerUiState
import com.example.viewmodel.SheerViewModel
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SheerFeedbackTest {

  @get:Rule val tempFolder = TemporaryFolder()

  private class FakeSoundBackend(
    private val customPlaySucceeds: Boolean = true,
    private val systemPlaySucceeds: Boolean = true,
  ) : ShutterSoundBackend {
    val preloaded = mutableListOf<ShutterSoundProfile>()
    val playedCustom = mutableListOf<ShutterSoundProfile>()
    var systemPlayCount = 0
    var stopAllCount = 0
    var releaseCount = 0

    override fun preload(profiles: Iterable<ShutterSoundProfile>) {
      preloaded.addAll(profiles)
    }

    override fun playCustom(profile: ShutterSoundProfile): Boolean {
      playedCustom.add(profile)
      return customPlaySucceeds
    }

    override fun playSystemMandatory(): Boolean {
      systemPlayCount++
      return systemPlaySucceeds
    }

    override fun stopAll() {
      stopAllCount++
    }

    override fun release() {
      releaseCount++
    }
  }

  private class FakeShutterPolicy(
    override var isSystemShutterSoundMandatory: Boolean = false,
    override var isRingerNormal: Boolean = true,
  ) : DeviceShutterPolicy

  private class FakeHapticBackend(
    override var hasVibrator: Boolean = true,
    private val performResult: Boolean = true,
  ) : HapticBackend {
    val performed = mutableListOf<SheerHapticCue>()

    override fun perform(cue: SheerHapticCue): Boolean {
      performed.add(cue)
      return performResult
    }
  }

  private class FakeLifecycleOwner : LifecycleOwner {
    val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    override val lifecycle: Lifecycle
      get() = registry
  }

  private fun writeSampleJpeg(file: File) {
    val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.rgb(110, 125, 140))
    FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out) }
    bitmap.recycle()
  }

  private fun waitForUiState(
    viewModel: SheerViewModel,
    predicate: (SheerUiState) -> Boolean,
  ) {
    for (attempt in 0 until 100) {
      shadowOf(Looper.getMainLooper()).idle()
      if (predicate(viewModel.uiState.value)) return
      Thread.sleep(20L)
    }
    shadowOf(Looper.getMainLooper()).idle()
  }

  @Test
  fun `shutter sound preference persists across DataStore instances`() =
    runBlocking<Unit>(Dispatchers.IO) {
      withTimeout(5_000L) {
        val prefsFile = File(tempFolder.root, "shutter_sound_prefs.preferences_pb")

        val scope1 = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
          val ds1 = PreferenceDataStoreFactory.create(scope = scope1, produceFile = { prefsFile })
          val repo1 = SheerSettingsRepository(ds1)
          assertTrue("Default shutterSound must be true", repo1.settingsFlow.first().shutterSound)
          repo1.updateShutterSound(false)
          assertFalse(repo1.settingsFlow.first().shutterSound)
        } finally {
          scope1.cancel()
        }

        val scope2 = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
          val ds2 = PreferenceDataStoreFactory.create(scope = scope2, produceFile = { prefsFile })
          val repo2 = SheerSettingsRepository(ds2)
          assertFalse(
            "Disabled shutterSound must persist across restart",
            repo2.settingsFlow.first().shutterSound,
          )
          repo2.updateShutterSound(true)
          assertTrue(repo2.settingsFlow.first().shutterSound)
        } finally {
          scope2.cancel()
        }
      }
    }

  @Test
  fun `shutter sound player maps profiles, respects disabled and silent modes, and enforces OS mandatory rule`() {
    var nowMs = 1_000L
    val backend = FakeSoundBackend()
    val policy = FakeShutterPolicy(isSystemShutterSoundMandatory = false, isRingerNormal = true)
    val player =
      SheerShutterSoundPlayer(
        backend = backend,
        policy = policy,
        minIntervalMs = 120L,
        clockMs = { nowMs },
      )

    assertEquals(ShutterSoundProfile.JUNE, ShutterSoundProfile.forPresetId("june"))
    assertEquals(ShutterSoundProfile.JUNE, ShutterSoundProfile.forPresetId("sh_01"))
    assertEquals(ShutterSoundProfile.MABEL, ShutterSoundProfile.forPresetId("mabel"))
    assertEquals(ShutterSoundProfile.FRANKIE, ShutterSoundProfile.forPresetId("frankie"))
    assertEquals(ShutterSoundProfile.FRANKIE, ShutterSoundProfile.forPresetId("sh_03"))
    assertEquals(ShutterSoundProfile.MONO, ShutterSoundProfile.forPresetId("sh_02"))

    player.preload()
    assertEquals(4, backend.preloaded.size)

    // Disabled by user -> no sound played
    assertEquals(
      ShutterSoundResult.SKIPPED_DISABLED,
      player.playCaptureShutter("june", userSoundEnabled = false),
    )
    assertTrue(backend.playedCustom.isEmpty())
    assertEquals(0, backend.systemPlayCount)

    // Ringer silent/vibrate -> no custom sound played
    policy.isRingerNormal = false
    assertEquals(
      ShutterSoundResult.SKIPPED_SILENT,
      player.playCaptureShutter("mabel", userSoundEnabled = true),
    )
    assertTrue(backend.playedCustom.isEmpty())

    // Normal ringer + enabled -> plays matching profile after stopping prior stream
    policy.isRingerNormal = true
    assertEquals(
      ShutterSoundResult.PLAYED_CUSTOM,
      player.playCaptureShutter("mabel", userSoundEnabled = true),
    )
    assertEquals(listOf(ShutterSoundProfile.MABEL), backend.playedCustom)
    assertEquals(1, backend.stopAllCount)

    // Rapid second press within cooldown -> skipped without overlap
    nowMs += 50L
    assertEquals(
      ShutterSoundResult.SKIPPED_COOLDOWN,
      player.playCaptureShutter("june", userSoundEnabled = true),
    )
    assertEquals(1, backend.playedCustom.size)

    // After cooldown -> plays next profile
    nowMs += 100L
    assertEquals(
      ShutterSoundResult.PLAYED_CUSTOM,
      player.playCaptureShutter("sh_02", userSoundEnabled = true),
    )
    assertEquals(listOf(ShutterSoundProfile.MABEL, ShutterSoundProfile.MONO), backend.playedCustom)

    // Mandatory OS/region restriction -> never plays custom audio, even if user toggled sound off
    nowMs += 200L
    policy.isSystemShutterSoundMandatory = true
    policy.isRingerNormal = false
    assertEquals(
      ShutterSoundResult.PLAYED_SYSTEM_MANDATORY,
      player.playCaptureShutter("frankie", userSoundEnabled = false),
    )
    assertEquals(2, backend.playedCustom.size)
    assertEquals(1, backend.systemPlayCount)

    // Release is idempotent and prevents further playback
    player.release()
    player.release()
    assertEquals(1, backend.releaseCount)
    nowMs += 500L
    assertEquals(
      ShutterSoundResult.SKIPPED_ERROR,
      player.playCaptureShutter("june", userSoundEnabled = true),
    )
  }

  @Test
  fun `mandatory shutter sound is never suppressed by custom cooldown during rapid captures`() {
    var nowMs = 2_000L
    val backend = FakeSoundBackend()
    val policy = FakeShutterPolicy(isSystemShutterSoundMandatory = true, isRingerNormal = false)
    val player =
      SheerShutterSoundPlayer(
        backend = backend,
        policy = policy,
        minIntervalMs = 120L,
        clockMs = { nowMs },
      )

    // Back-to-back captures within the 120ms window must all invoke mandatory system playback
    assertEquals(
      ShutterSoundResult.PLAYED_SYSTEM_MANDATORY,
      player.playCaptureShutter("june", userSoundEnabled = false),
    )
    nowMs += 10L
    assertEquals(
      ShutterSoundResult.PLAYED_SYSTEM_MANDATORY,
      player.playCaptureShutter("mabel", userSoundEnabled = true),
    )
    nowMs += 25L
    assertEquals(
      ShutterSoundResult.PLAYED_SYSTEM_MANDATORY,
      player.playCaptureShutter("frankie", userSoundEnabled = true),
    )
    assertEquals(3, backend.systemPlayCount)
    assertTrue("Mandatory mode must never layer custom shutter audio", backend.playedCustom.isEmpty())
    assertEquals(3, backend.stopAllCount)

    // Switching from custom playback to mandatory immediately (<120ms) still fires mandatory sound
    policy.isSystemShutterSoundMandatory = false
    policy.isRingerNormal = true
    nowMs += 200L
    assertEquals(
      ShutterSoundResult.PLAYED_CUSTOM,
      player.playCaptureShutter("sh_02", userSoundEnabled = true),
    )
    assertEquals(listOf(ShutterSoundProfile.MONO), backend.playedCustom)

    // Custom playback immediately after still respects cooldown
    nowMs += 40L
    assertEquals(
      ShutterSoundResult.SKIPPED_COOLDOWN,
      player.playCaptureShutter("june", userSoundEnabled = true),
    )
    assertEquals(1, backend.playedCustom.size)

    // Mandatory mode at the exact same instant (still inside custom cooldown) must NOT be suppressed
    policy.isSystemShutterSoundMandatory = true
    assertEquals(
      ShutterSoundResult.PLAYED_SYSTEM_MANDATORY,
      player.playCaptureShutter("june", userSoundEnabled = false),
    )
    assertEquals(4, backend.systemPlayCount)
    assertEquals(1, backend.playedCustom.size)
  }

  @Test
  fun `missing shutter audio resources fail gracefully and release cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val missingBackend = AndroidSoundPoolBackend(context, resourceProvider = { 0 })
    val policy = FakeShutterPolicy(isSystemShutterSoundMandatory = false, isRingerNormal = true)
    val player =
      SheerShutterSoundPlayer(
        backend = missingBackend,
        policy = policy,
        minIntervalMs = 0L,
      )

    player.preload()
    assertEquals(
      ShutterSoundResult.SKIPPED_MISSING_RESOURCE,
      player.playCaptureShutter("june", userSoundEnabled = true),
    )
    player.release()
    player.release()

    // Confirm all four bundled raw shutter assets exist with non-zero resource IDs.
    ShutterSoundProfile.entries.forEach { profile ->
      val resId = AndroidSoundPoolBackend.defaultRawResourceFor(profile)
      assertTrue("Expected bundled raw resource for $profile", resId != 0)
      context.resources.openRawResource(resId).use { stream ->
        val header = ByteArray(4)
        assertEquals(4, stream.read(header))
        assertEquals("RIFF", String(header))
      }
    }
  }

  @Test
  fun `haptics respect user preference, missing vibrator, and rapid-tap debounce`() {
    var nowMs = 5_000L
    val backend = FakeHapticBackend(hasVibrator = true)
    val haptics = SheerHapticFeedback(backend = backend, clockMs = { nowMs })

    // Disabled by preference
    assertFalse(haptics.perform(SheerHapticCue.SHUTTER_PRESS, enabled = false))
    assertTrue(backend.performed.isEmpty())

    // No vibrator hardware
    backend.hasVibrator = false
    assertFalse(haptics.perform(SheerHapticCue.CAPTURE_SUCCESS, enabled = true))
    assertTrue(backend.performed.isEmpty())

    // Vibrator present & enabled -> plays distinct cues and debounces rapid duplicates
    backend.hasVibrator = true
    assertTrue(haptics.perform(SheerHapticCue.SELECTION_TICK, enabled = true))
    nowMs += 20L
    assertFalse("Rapid duplicate tick must be debounced", haptics.perform(SheerHapticCue.SELECTION_TICK, enabled = true))
    nowMs += 40L
    assertTrue(haptics.perform(SheerHapticCue.SELECTION_TICK, enabled = true))

    // Distinct cues do not block one another
    assertTrue(haptics.perform(SheerHapticCue.CAPTURE_FAILURE, enabled = true))
    assertEquals(
      listOf(
        SheerHapticCue.SELECTION_TICK,
        SheerHapticCue.SELECTION_TICK,
        SheerHapticCue.CAPTURE_FAILURE,
      ),
      backend.performed,
    )
  }

  @Test
  fun `viewModel coordinates shutter sound, distinct capture success and failure haptics, and releases audio on clear`() {
    val application = ApplicationProvider.getApplicationContext<Application>()
    val dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val prefsFile = File(tempFolder.root, "vm_feedback.preferences_pb")
    val settingsRepo =
      SheerSettingsRepository(
        PreferenceDataStoreFactory.create(scope = dsScope, produceFile = { prefsFile }),
      )

    val soundBackend = FakeSoundBackend()
    val soundPolicy = FakeShutterPolicy()
    var fakeNowMs = 10_000L
    val soundPlayer =
      SheerShutterSoundPlayer(
        backend = soundBackend,
        policy = soundPolicy,
        minIntervalMs = 120L,
        clockMs = { fakeNowMs },
      )

    var shouldCaptureFail = false
    var lastTempCaptureFile: File? = null
    val testGalleryRepo =
      object : SheerGalleryRepository(application) {
        override fun createTempCaptureFile(): File =
          super.createTempCaptureFile().also { lastTempCaptureFile = it }
      }
    val fakeSession =
      object : CameraSessionHandle {
        override val minZoom = 1f
        override val maxZoom = 4f
        override val hasFlash = true
        override val exposureRange = Range(-2, 2)
        override val exposureStepEv = 0.5f
        override val previewEffectActive = false

        override fun setFlashMode(flashMode: FlashMode) = Unit
        override fun setTargetRotation(rotation: Int) = Unit
        override fun applyZoom(zoomRatio: Float) = Unit
        override fun applyExposureEv(targetEv: Float) = Unit
        override fun setImagingProfile(profile: ImagingProfileSpec) = Unit
        override fun release() = Unit

        override fun takePicture(
          outputOptions: ImageCapture.OutputFileOptions,
          onSuccess: (Uri?) -> Unit,
          onError: (String) -> Unit,
        ) {
          if (shouldCaptureFail) {
            onError("Camera busy")
          } else {
            val tempFile = lastTempCaptureFile
            if (tempFile != null) {
              writeSampleJpeg(tempFile)
            }
            onSuccess(tempFile?.let { Uri.fromFile(it) })
          }
        }
      }

    val fakeBackend =
      object : CameraBackend {
        override fun requestProvider(
          onSuccess: (CameraProviderHandle) -> Unit,
          onError: (Throwable) -> Unit,
        ) {
          onSuccess(
            object : CameraProviderHandle {
              override fun hasCamera(lensFacing: CameraLensFacing) = true
              override fun unbindAll() = Unit
              override fun bind(
                lifecycleOwner: LifecycleOwner,
                surfaceProvider: Preview.SurfaceProvider?,
                config: CameraBindConfig,
                flashMode: FlashMode,
                imagingProfile: ImagingProfileSpec,
                usePreviewEffect: Boolean,
                onPreviewEffectError: (Throwable) -> Unit,
              ): CameraSessionHandle = fakeSession
            },
          )
        }
      }

    val cameraController = SheerCameraController(fakeBackend, Executor { it.run() })
    val lifecycleOwner = FakeLifecycleOwner()
    cameraController.bindToLifecycle(
      lifecycleOwner = lifecycleOwner,
      previewView = null,
      lensFacing = CameraLensFacing.REAR,
      aspectRatio = AspectRatioOption.RATIO_4_3,
      flashMode = FlashMode.OFF,
      zoomRatio = 1f,
      exposureEv = 0f,
    )
    assertTrue(cameraController.bindState.value is CameraBindState.Bound)

    val viewModel =
      SheerViewModel(
        application = application,
        settingsRepository = settingsRepo,
        galleryRepository = testGalleryRepo,
        cameraController = cameraController,
        refreshOnInit = false,
        shutterSoundPlayer = soundPlayer,
      )

    val emittedCues = mutableListOf<SheerHapticCue>()
    val collectScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    val collectJob =
      collectScope.launch {
        viewModel.hapticEvents.collect { emittedCues.add(it) }
      }

    try {
      // Wait for initial preset load
      waitForUiState(viewModel) { !it.isCapturing }

      // Redundant re-selection of same preset/flash emits NO duplicate tick
      val currentPreset = viewModel.uiState.value.selectedPreset
      viewModel.selectPreset(currentPreset)
      viewModel.selectFlashMode(FlashMode.OFF)
      viewModel.setTimerOption(TimerOption.OFF)
      viewModel.setAspectRatio(currentPreset.recommendedAspect)
      assertTrue("Redundant selections must not emit haptics", emittedCues.isEmpty())

      // Distinct preset/flash/camera switch/zoom emit appropriate cues (zoom emits NONE)
      val otherPreset = SheerPresets.all.first { it.id != currentPreset.id }
      viewModel.selectPreset(otherPreset)
      viewModel.selectFlashMode(FlashMode.ON)
      viewModel.toggleLensFacing()
      viewModel.setZoomRatio(2.0f)
      viewModel.setExposureEv(0.5f)
      assertEquals(
        listOf(
          SheerHapticCue.SELECTION_TICK,
          SheerHapticCue.SELECTION_TICK,
          SheerHapticCue.CAMERA_SWITCH,
        ),
        emittedCues,
      )

      // Capture success plays shutter sound once and emits CAPTURE_SUCCESS
      emittedCues.clear()
      shouldCaptureFail = false
      viewModel.onShutterPressed()
      waitForUiState(viewModel) { !it.isCapturing && it.statusMessage == "Frame saved" }
      assertEquals(1, soundBackend.playedCustom.size)
      assertFalse(viewModel.uiState.value.isStatusError)
      assertEquals(listOf(SheerHapticCue.CAPTURE_SUCCESS), emittedCues)

      // Capture failure sets isStatusError = true and emits distinct CAPTURE_FAILURE
      emittedCues.clear()
      fakeNowMs += 200L
      shouldCaptureFail = true
      viewModel.onShutterPressed()
      waitForUiState(viewModel) { !it.isCapturing && it.statusMessage == "Camera busy" }
      assertTrue(viewModel.uiState.value.isStatusError)
      assertEquals(listOf(SheerHapticCue.CAPTURE_FAILURE), emittedCues)

      // Sound disabled suppresses custom shutter audio on next capture
      val playedBeforeMute = soundBackend.playedCustom.size
      viewModel.updateShutterSound(false)
      fakeNowMs += 200L
      viewModel.onShutterPressed()
      waitForUiState(viewModel) { !it.isCapturing && it.isStatusError }
      assertEquals(playedBeforeMute, soundBackend.playedCustom.size)

      // Favorite toggle and destructive confirm emit distinct cues
      emittedCues.clear()
      val savedPhoto = viewModel.uiState.value.photos.first()
      viewModel.toggleFavorite(savedPhoto)
      viewModel.deletePhoto(savedPhoto)
      waitForUiState(viewModel) { it.photos.isEmpty() }
      assertEquals(
        listOf(SheerHapticCue.FAVORITE_TOGGLE, SheerHapticCue.DESTRUCTIVE_CONFIRM),
        emittedCues,
      )

      // ViewModel cleanup releases shutterSoundPlayer via onCleared
      val onClearedMethod = SheerViewModel::class.java.getDeclaredMethod("onCleared")
      onClearedMethod.isAccessible = true
      onClearedMethod.invoke(viewModel)
      assertEquals(1, soundBackend.releaseCount)
    } finally {
      collectJob.cancel()
      collectScope.cancel()
      cameraController.unbind()
      soundPlayer.release()
      dsScope.cancel()
    }
  }
}
