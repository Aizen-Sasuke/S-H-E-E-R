package com.example

import android.app.Application
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.util.Range
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
import com.example.feedback.DeviceShutterPolicy
import com.example.feedback.SheerShutterSoundPlayer
import com.example.feedback.ShutterSoundBackend
import com.example.feedback.ShutterSoundProfile
import com.example.imaging.ImagingProfileSpec
import com.example.model.AspectRatioOption
import com.example.model.CameraLensFacing
import com.example.model.FlashMode
import com.example.model.FocusIndicatorState
import com.example.model.FocusMeteringOutcome
import com.example.model.FocusMeteringRequest
import com.example.model.FocusReticlePhase
import com.example.model.LensSwitchStrategy
import com.example.model.ManualCameraCapabilities
import com.example.model.ManualCameraCapabilitiesResolver
import com.example.model.ManualCameraSettings
import com.example.model.ManualExposureMath
import com.example.model.PhysicalLensInfo
import com.example.model.PhysicalLensRole
import com.example.model.SecondaryPanel
import com.example.model.SheerSettings
import com.example.model.WhiteBalancePreset
import com.example.ui.components.ManualSensorControlsPanel
import com.example.ui.components.SheerFocusReticleOverlay
import com.example.ui.components.SheerSecondaryControlsBar
import com.example.viewmodel.SheerUiState
import com.example.viewmodel.SheerViewModel
import java.io.File
import java.util.concurrent.Executor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SheerManualControlsAndFocusTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val mainDispatcher = StandardTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(mainDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  // -------------------------------------------------------------------------
  // 1. Focus/Metering Requests, Outcomes, Stale Callbacks & Lens-Switch Reset
  // -------------------------------------------------------------------------

  @Test
  fun `focus tap, failure, cancel, long-press AF_AE lock, and lens switch reset behave deterministically`() = runTest {
    val harness = createHarness()
    try {
      harness.bindCamera()
      advanceUntilIdle()
      val session = harness.provider.sessions.single()

      // Single tap -> FOCUSING -> SUCCESS -> FOCUSED -> auto-fade to IDLE
      harness.viewModel.onViewfinderFocusTap(120f, 240f, 0.3f, 0.6f)
      assertEquals(1, session.focusRequests.size)
      assertFalse(session.focusRequests.last().lockAfAe)
      assertEquals(FocusReticlePhase.FOCUSING, harness.viewModel.uiState.value.focusIndicator.phase)
      assertEquals(0.3f, harness.viewModel.uiState.value.focusIndicator.normalizedX, 0.001f)

      session.completeFocusAt(0, FocusMeteringOutcome.SUCCESS)
      assertEquals(FocusReticlePhase.FOCUSED, harness.viewModel.uiState.value.focusIndicator.phase)
      assertFalse(harness.viewModel.uiState.value.focusIndicator.isAfAeLocked)

      advanceTimeBy(1200L)
      advanceUntilIdle()
      assertEquals(FocusReticlePhase.IDLE, harness.viewModel.uiState.value.focusIndicator.phase)

      // Failed focus transitions to FAILED without blocking state, then fades cleanly
      harness.viewModel.onViewfinderFocusTap(100f, 100f, 0.2f, 0.2f)
      session.completeFocusAt(1, FocusMeteringOutcome.NOT_FOCUSED)
      assertEquals(FocusReticlePhase.FAILED, harness.viewModel.uiState.value.focusIndicator.phase)
      assertFalse(harness.viewModel.uiState.value.focusIndicator.isAfAeLocked)
      advanceTimeBy(1000L)
      advanceUntilIdle()
      assertEquals(FocusReticlePhase.IDLE, harness.viewModel.uiState.value.focusIndicator.phase)

      // Cancelled focus clears reticle immediately
      harness.viewModel.onViewfinderFocusTap(200f, 200f, 0.5f, 0.5f)
      session.completeFocusAt(2, FocusMeteringOutcome.CANCELLED)
      assertEquals(FocusReticlePhase.IDLE, harness.viewModel.uiState.value.focusIndicator.phase)

      // Long press locks AF/AE and stays visible past auto-fade window
      harness.viewModel.onViewfinderFocusLongPress(180f, 300f, 0.45f, 0.75f)
      assertTrue(session.focusRequests.last().lockAfAe)
      session.completeFocusAt(3, FocusMeteringOutcome.SUCCESS)
      assertEquals(FocusReticlePhase.LOCKED, harness.viewModel.uiState.value.focusIndicator.phase)
      assertTrue(harness.viewModel.uiState.value.focusIndicator.isAfAeLocked)

      advanceTimeBy(2500L)
      advanceUntilIdle()
      assertTrue(harness.viewModel.uiState.value.focusIndicator.isAfAeLocked)
      assertEquals(FocusReticlePhase.LOCKED, harness.viewModel.uiState.value.focusIndicator.phase)

      // Single tap while locked unlocks and starts fresh unlocked focus request
      harness.viewModel.onViewfinderFocusTap(250f, 250f, 0.6f, 0.5f)
      assertFalse(session.focusRequests.last().lockAfAe)
      assertFalse(harness.viewModel.uiState.value.focusIndicator.isAfAeLocked)
      assertEquals(FocusReticlePhase.FOCUSING, harness.viewModel.uiState.value.focusIndicator.phase)

      // Stale completion for old request (index 3) is ignored
      session.completeFocusAt(3, FocusMeteringOutcome.FAILED)
      assertEquals(FocusReticlePhase.FOCUSING, harness.viewModel.uiState.value.focusIndicator.phase)

      // Complete lock then switch standalone physical lens -> cancels focus & resets lock
      harness.viewModel.onViewfinderFocusLongPress(180f, 300f, 0.45f, 0.75f)
      session.completeFocusAt(5, FocusMeteringOutcome.SUCCESS)
      assertTrue(harness.viewModel.uiState.value.focusIndicator.isAfAeLocked)

      val cancelsBeforeLensSwitch = session.cancelFocusCount
      harness.viewModel.selectPhysicalLens(
        PhysicalLensInfo(
          cameraId = "aux_uw",
          role = PhysicalLensRole.ULTRAWIDE,
          label = "0.6×",
          zoomHint = 0.6f,
          switchStrategy = LensSwitchStrategy.CAMERA_SELECTOR,
        ),
      )
      assertTrue(session.cancelFocusCount > cancelsBeforeLensSwitch)
      assertEquals(FocusReticlePhase.IDLE, harness.viewModel.uiState.value.focusIndicator.phase)
      assertFalse(harness.viewModel.uiState.value.focusIndicator.isAfAeLocked)

      // Flip front/rear also cancels and resets AF/AE lock
      harness.viewModel.onViewfinderFocusLongPress(180f, 300f, 0.45f, 0.75f)
      session.completeFocusAt(6, FocusMeteringOutcome.SUCCESS)
      assertTrue(harness.viewModel.uiState.value.focusIndicator.isAfAeLocked)

      val cancelsBeforeFlip = session.cancelFocusCount
      harness.viewModel.toggleLensFacing()
      assertTrue(session.cancelFocusCount > cancelsBeforeFlip)
      assertEquals(FocusReticlePhase.IDLE, harness.viewModel.uiState.value.focusIndicator.phase)
      assertFalse(harness.viewModel.uiState.value.focusIndicator.isAfAeLocked)
    } finally {
      harness.close()
    }
  }

  // -------------------------------------------------------------------------
  // 2. White Balance Filtering Against CONTROL_AWB_AVAILABLE_MODES
  // -------------------------------------------------------------------------

  @Test
  fun `white balance presets filter strictly against reported CONTROL_AWB_AVAILABLE_MODES and apply without rebinding`() = runTest {
    val limitedCaps =
      ManualCameraCapabilitiesResolver.fromCamera2(
        availableAwbModes =
          intArrayOf(
            CaptureRequest.CONTROL_AWB_MODE_AUTO,
            CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
            CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT,
          ),
        availableAeModes = intArrayOf(CaptureRequest.CONTROL_AE_MODE_ON),
        availableCapabilities = intArrayOf(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE),
        sensitivityRange = null,
        exposureTimeRangeNs = null,
      )
    assertEquals(
      listOf(WhiteBalancePreset.AUTO, WhiteBalancePreset.DAYLIGHT, WhiteBalancePreset.TUNGSTEN),
      limitedCaps.supportedWhiteBalancePresets,
    )
    assertFalse(limitedCaps.supportsManualAe)

    val harness = createHarness(capabilities = limitedCaps)
    try {
      harness.bindCamera()
      advanceUntilIdle()
      val bindsBefore = harness.provider.bindCallCount

      // Supported preset applies dynamically with zero CameraX rebinds
      harness.viewModel.setWhiteBalance(WhiteBalancePreset.DAYLIGHT)
      advanceUntilIdle()
      assertEquals(WhiteBalancePreset.DAYLIGHT, harness.viewModel.uiState.value.manualSettings.whiteBalance)
      assertEquals(WhiteBalancePreset.DAYLIGHT, harness.provider.sessions.last().lastManualSettings?.whiteBalance)
      assertEquals(bindsBefore, harness.provider.bindCallCount)

      // Unreported preset (CLOUDY) is rejected and falls back honestly to AUTO
      harness.viewModel.setWhiteBalance(WhiteBalancePreset.CLOUDY)
      advanceUntilIdle()
      assertEquals(WhiteBalancePreset.AUTO, harness.viewModel.uiState.value.manualSettings.whiteBalance)
      assertEquals(WhiteBalancePreset.AUTO, harness.provider.sessions.last().lastManualSettings?.whiteBalance)
    } finally {
      harness.close()
    }
  }

  // -------------------------------------------------------------------------
  // 3. Manual ISO & Shutter Gating and Range Clamping
  // -------------------------------------------------------------------------

  @Test
  fun `manual ISO and shutter require CONTROL_AE_MODE_OFF plus MANUAL_SENSOR and clamp to reported ranges`() = runTest {
    // Missing MANUAL_SENSOR capability -> manual AE stays disabled even with AE_MODE_OFF + ranges
    val missingCap =
      ManualCameraCapabilitiesResolver.fromCamera2(
        availableAwbModes = intArrayOf(CaptureRequest.CONTROL_AWB_MODE_AUTO),
        availableAeModes = intArrayOf(CaptureRequest.CONTROL_AE_MODE_ON, CaptureRequest.CONTROL_AE_MODE_OFF),
        availableCapabilities = intArrayOf(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE),
        sensitivityRange = Range(100, 3200),
        exposureTimeRangeNs = Range(1_000_000L, 1_000_000_000L),
      )
    assertFalse(missingCap.supportsManualAe)
    assertFalse(missingCap.supportsManualIso)
    assertFalse(missingCap.supportsManualShutter)

    // Missing CONTROL_AE_MODE_OFF -> manual AE stays disabled
    val missingAeOff =
      ManualCameraCapabilitiesResolver.fromCamera2(
        availableAwbModes = intArrayOf(CaptureRequest.CONTROL_AWB_MODE_AUTO),
        availableAeModes = intArrayOf(CaptureRequest.CONTROL_AE_MODE_ON),
        availableCapabilities = intArrayOf(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR),
        sensitivityRange = Range(100, 3200),
        exposureTimeRangeNs = Range(1_000_000L, 1_000_000_000L),
      )
    assertFalse(missingAeOff.supportsManualAe)

    // Full manual AE supported
    val fullCaps =
      ManualCameraCapabilitiesResolver.fromCamera2(
        availableAwbModes =
          intArrayOf(
            CaptureRequest.CONTROL_AWB_MODE_AUTO,
            CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
            CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
          ),
        availableAeModes = intArrayOf(CaptureRequest.CONTROL_AE_MODE_ON, CaptureRequest.CONTROL_AE_MODE_OFF),
        availableCapabilities = intArrayOf(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR),
        sensitivityRange = Range(100, 3200),
        exposureTimeRangeNs = Range(500_000L, 500_000_000L),
      )
    assertTrue(fullCaps.supportsManualAe)
    assertTrue(fullCaps.supportsManualIso)
    assertTrue(fullCaps.supportsManualShutter)

    val pair = ManualExposureMath.resolveManualAePair(ManualCameraSettings(iso = 400), fullCaps)
    assertNotNull(pair)
    assertEquals(400, pair?.first)
    assertEquals(ManualExposureMath.DEFAULT_FALLBACK_SHUTTER_NS, pair?.second)
    assertEquals("1/60s", ManualExposureMath.formatShutterSpeed(16_666_667L))
    assertEquals("0.5s", ManualExposureMath.formatShutterSpeed(500_000_000L))

    val harness = createHarness(capabilities = fullCaps)
    try {
      harness.bindCamera()
      advanceUntilIdle()
      val bindsBefore = harness.provider.bindCallCount

      // Clamp ISO > 3200 down to 3200 and shutter < 500_000ns up to 500_000ns without rebinding
      harness.viewModel.setManualIso(12800)
      harness.viewModel.setManualShutterSpeed(100_000L)
      advanceUntilIdle()
      assertEquals(3200, harness.viewModel.uiState.value.manualSettings.iso)
      assertEquals(500_000L, harness.viewModel.uiState.value.manualSettings.shutterSpeedNs)
      assertEquals(bindsBefore, harness.provider.bindCallCount)

      // Reset to Auto restores fully automatic state
      harness.viewModel.resetManualSettings()
      advanceUntilIdle()
      assertNull(harness.viewModel.uiState.value.manualSettings.iso)
      assertNull(harness.viewModel.uiState.value.manualSettings.shutterSpeedNs)
      assertEquals(WhiteBalancePreset.AUTO, harness.viewModel.uiState.value.manualSettings.whiteBalance)

      // Re-validation sanitizes unsupported manual values cleanly
      val sanitized =
        ManualExposureMath.sanitize(
          ManualCameraSettings(whiteBalance = WhiteBalancePreset.CLOUDY, iso = 800, shutterSpeedNs = 8_000_000L),
          missingCap,
        )
      assertEquals(WhiteBalancePreset.AUTO, sanitized.whiteBalance)
      assertNull(sanitized.iso)
      assertNull(sanitized.shutterSpeedNs)
    } finally {
      harness.close()
    }
  }

  // -------------------------------------------------------------------------
  // 4. Focus Reticle UI & Manual Controls Disabling on Unsupported Hardware
  // -------------------------------------------------------------------------

  @Test
  fun `focus reticle displays AF_AE lock badge and manual controls disable honestly on unsupported hardware`() {
    val unsupportedBound =
      CameraBindState.Bound(
        minZoom = 1.0f,
        maxZoom = 4.0f,
        hasFlash = true,
        exposureRange = Range(-4, 4),
        exposureStepEv = 0.5f,
        manualCapabilities = ManualCameraCapabilities(), // Auto WB only, no manual AE
      )

    composeTestRule.setContent {
      SheerSecondaryControlsBar(
        uiState = SheerUiState(hasCameraPermission = true, activeSecondaryPanel = SecondaryPanel.NONE),
        settings = SheerSettings(),
        bindState = unsupportedBound,
        onToggleSecondaryPanel = {},
        onZoomChange = {},
        onExposureChange = {},
        onTimerSelected = {},
        onAspectRatioSelected = {},
        onSelectCompositionGrid = {},
        onCycleGoldenSpiralOrientation = {},
        onSelectCaptureResolution = {},
      )
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("secondary_pro_chip").assertIsNotEnabled()
  }

  @Test
  fun `focus reticle renders lock indicator when AF_AE is locked`() {
    composeTestRule.setContent {
      SheerFocusReticleOverlay(
        focusState =
          FocusIndicatorState(
            normalizedX = 0.5f,
            normalizedY = 0.5f,
            phase = FocusReticlePhase.LOCKED,
            isAfAeLocked = true,
          ),
      )
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("focus_reticle").assertIsDisplayed()
    composeTestRule.onNodeWithTag("focus_lock_badge").assertIsDisplayed()
  }

  @Test
  fun `manual panel separates WB-only controls from unsupported manual AE`() {
    val wbOnlyCaps =
      ManualCameraCapabilities(
        supportedWhiteBalancePresets = listOf(WhiteBalancePreset.AUTO, WhiteBalancePreset.DAYLIGHT),
        supportsManualAe = false,
      )
    composeTestRule.setContent {
      ManualSensorControlsPanel(
        capabilities = wbOnlyCaps,
        settings = ManualCameraSettings(whiteBalance = WhiteBalancePreset.DAYLIGHT),
        enabled = true,
        onSelectWhiteBalance = {},
        onSelectIso = {},
        onSelectShutterSpeed = {},
        onResetManualSettings = {},
      )
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("manual_wb_auto").assertIsEnabled()
    composeTestRule.onNodeWithTag("manual_wb_daylight").assertIsEnabled()
    composeTestRule.onNodeWithTag("manual_wb_cloudy").assertDoesNotExist()
    composeTestRule.onNodeWithTag("manual_ae_unsupported_notice").assertIsDisplayed()
    composeTestRule.onNodeWithTag("manual_iso_auto").assertDoesNotExist()
    composeTestRule.onNodeWithTag("manual_shutter_auto").assertDoesNotExist()
    composeTestRule.onNodeWithTag("manual_reset_button").assertIsEnabled()
  }

  // -------------------------------------------------------------------------
  // Helpers
  // -------------------------------------------------------------------------

  private data class Harness(
    val viewModel: SheerViewModel,
    val controller: SheerCameraController,
    val provider: FakeProviderHandle,
    val scope: CoroutineScope,
    val tempFile: File,
    val lifecycle: TestLifecycleOwner,
  ) {
    fun bindCamera() {
      controller.bindToLifecycle(
        lifecycleOwner = lifecycle,
        previewView = null,
        lensFacing = CameraLensFacing.REAR,
        aspectRatio = AspectRatioOption.RATIO_4_3,
        flashMode = FlashMode.OFF,
        zoomRatio = 1.0f,
        exposureEv = 0.0f,
      )
    }

    fun close() {
      lifecycle.destroy()
      scope.cancel()
      tempFile.delete()
    }
  }

  private fun TestScope.createHarness(
    capabilities: ManualCameraCapabilities = ManualCameraCapabilities(),
  ): Harness {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val tempFile = File.createTempFile("sheer_manual_test_", ".preferences_pb")
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { tempFile })
    val settingsRepo = SheerSettingsRepository(dataStore)
    val galleryRepo = SheerGalleryRepository(app)
    val provider = FakeProviderHandle(capabilities = capabilities)
    val controller = SheerCameraController(FakeCameraBackend(provider), Executor { it.run() })
    val silentSoundPlayer =
      SheerShutterSoundPlayer(
        backend =
          object : ShutterSoundBackend {
            override fun preload(profiles: Iterable<ShutterSoundProfile>) {}
            override fun playCustom(profile: ShutterSoundProfile): Boolean = true
            override fun playSystemMandatory(): Boolean = true
            override fun stopAll() {}
            override fun release() {}
          },
        policy =
          object : DeviceShutterPolicy {
            override val isSystemShutterSoundMandatory: Boolean = false
            override val isRingerNormal: Boolean = true
          },
      )
    val viewModel =
      SheerViewModel(
        application = app,
        settingsRepository = settingsRepo,
        galleryRepository = galleryRepo,
        cameraController = controller,
        refreshOnInit = false,
        shutterSoundPlayer = silentSoundPlayer,
      )
    advanceUntilIdle()
    return Harness(viewModel, controller, provider, scope, tempFile, TestLifecycleOwner())
  }

  private class TestLifecycleOwner : LifecycleOwner {
    private val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    override val lifecycle: Lifecycle
      get() = registry

    fun destroy() {
      registry.currentState = Lifecycle.State.DESTROYED
    }
  }

  private class FakeCameraBackend(
    private val provider: FakeProviderHandle,
  ) : CameraBackend {
    override fun requestProvider(
      onSuccess: (CameraProviderHandle) -> Unit,
      onError: (Throwable) -> Unit,
    ) {
      onSuccess(provider)
    }
  }

  private class FakeProviderHandle(
    var capabilities: ManualCameraCapabilities,
  ) : CameraProviderHandle {
    var bindCallCount = 0
    val sessions = mutableListOf<FakeManualSessionHandle>()

    override fun hasCamera(lensFacing: CameraLensFacing): Boolean = true

    override fun unbindAll() {}

    override fun bind(
      lifecycleOwner: LifecycleOwner,
      surfaceProvider: Preview.SurfaceProvider?,
      config: CameraBindConfig,
      flashMode: FlashMode,
      imagingProfile: ImagingProfileSpec,
      usePreviewEffect: Boolean,
      onPreviewEffectError: (Throwable) -> Unit,
    ): CameraSessionHandle {
      bindCallCount++
      val session = FakeManualSessionHandle(manualCapabilities = capabilities)
      sessions.add(session)
      return session
    }
  }

  private class FakeManualSessionHandle(
    override val minZoom: Float = 1.0f,
    override val maxZoom: Float = 4.0f,
    override val hasFlash: Boolean = true,
    override val exposureRange: Range<Int> = Range(-4, 4),
    override val exposureStepEv: Float = 0.5f,
    override val manualCapabilities: ManualCameraCapabilities = ManualCameraCapabilities(),
    override val previewEffectActive: Boolean = true,
  ) : CameraSessionHandle {
    val focusRequests = mutableListOf<FocusMeteringRequest>()
    private val focusCallbacks = mutableListOf<(FocusMeteringOutcome) -> Unit>()
    var cancelFocusCount = 0
    var lastManualSettings: ManualCameraSettings? = null

    override fun startFocusAndMetering(
      request: FocusMeteringRequest,
      onResult: (FocusMeteringOutcome) -> Unit,
    ) {
      focusRequests.add(request)
      focusCallbacks.add(onResult)
    }

    fun completeFocusAt(index: Int, outcome: FocusMeteringOutcome) {
      focusCallbacks[index](outcome)
    }

    override fun cancelFocusAndMetering() {
      cancelFocusCount++
    }

    override fun applyManualSettings(settings: ManualCameraSettings) {
      lastManualSettings = settings
    }

    override fun setFlashMode(flashMode: FlashMode) {}

    override fun setTargetRotation(rotation: Int) {}

    override fun applyZoom(zoomRatio: Float) {}

    override fun applyExposureEv(targetEv: Float) {}

    override fun setImagingProfile(profile: ImagingProfileSpec) {}

    override fun release() {}

    override fun takePicture(
      outputOptions: ImageCapture.OutputFileOptions,
      onSuccess: (Uri?) -> Unit,
      onError: (String) -> Unit,
    ) {
      onSuccess(null)
    }
  }
}
