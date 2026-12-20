package com.example

import android.app.Application
import android.net.Uri
import android.util.Range
import androidx.camera.core.AspectRatio
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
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
import com.example.model.ExposureLimits
import com.example.model.FlashMode
import com.example.model.LensSwitchStrategy
import com.example.model.PhysicalLensInfo
import com.example.model.PhysicalLensRole
import com.example.model.SecondaryPanel
import com.example.model.SheerPresets
import com.example.model.SheerSettings
import com.example.ui.components.SheerSecondaryControlsBar
import com.example.ui.screens.CameraScreen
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
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class SheerHardwareBehaviorTest {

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
  // 1. Stream-Ratio Rebind Keying (4:3 <-> 1:1 skips rebind; 16:9 <-> 4:3 rebinds)
  // -------------------------------------------------------------------------

  @Test
  fun `switching between 4_3 and 1_1 skips rebind and keeps GL session alive while 16_9 still rebinds`() {
    val provider = FakeProviderHandle()
    val backend = FakeCameraBackend(provider)
    val controller = SheerCameraController(backend, Executor { it.run() })
    val lifecycle = TestLifecycleOwner()

    try {
      // Initial bind at 4:3
      controller.bindToLifecycle(
        lifecycleOwner = lifecycle,
        previewView = null,
        lensFacing = CameraLensFacing.REAR,
        aspectRatio = AspectRatioOption.RATIO_4_3,
        flashMode = FlashMode.OFF,
        zoomRatio = 1.0f,
        exposureEv = 0.0f,
      )
      assertEquals(1, provider.bindCallCount)
      assertEquals(1, provider.unbindAllCount)
      val firstSession = provider.sessions.single()
      assertEquals(0, firstSession.releasedCount)
      assertEquals(AspectRatio.RATIO_4_3, provider.boundConfigs.last().streamAspectRatio)

      // 4:3 -> 1:1 must NOT rebind or release the active session/GL processor
      controller.bindToLifecycle(
        lifecycleOwner = lifecycle,
        previewView = null,
        lensFacing = CameraLensFacing.REAR,
        aspectRatio = AspectRatioOption.RATIO_1_1,
        flashMode = FlashMode.OFF,
        zoomRatio = 1.0f,
        exposureEv = 0.0f,
      )
      assertEquals(1, provider.bindCallCount)
      assertEquals(1, provider.unbindAllCount)
      assertEquals(0, firstSession.releasedCount)

      // 1:1 -> 4:3 must NOT rebind or release either
      controller.bindToLifecycle(
        lifecycleOwner = lifecycle,
        previewView = null,
        lensFacing = CameraLensFacing.REAR,
        aspectRatio = AspectRatioOption.RATIO_4_3,
        flashMode = FlashMode.OFF,
        zoomRatio = 1.0f,
        exposureEv = 0.0f,
      )
      assertEquals(1, provider.bindCallCount)
      assertEquals(1, provider.unbindAllCount)
      assertEquals(0, firstSession.releasedCount)

      // 4:3 -> 16:9 MUST rebind (underlying stream ratio changes to RATIO_16_9)
      controller.bindToLifecycle(
        lifecycleOwner = lifecycle,
        previewView = null,
        lensFacing = CameraLensFacing.REAR,
        aspectRatio = AspectRatioOption.RATIO_16_9,
        flashMode = FlashMode.OFF,
        zoomRatio = 1.0f,
        exposureEv = 0.0f,
      )
      assertEquals(2, provider.bindCallCount)
      assertEquals(2, provider.unbindAllCount)
      assertEquals(1, firstSession.releasedCount)
      assertEquals(AspectRatio.RATIO_16_9, provider.boundConfigs.last().streamAspectRatio)

      val secondSession = provider.sessions.last()
      assertEquals(0, secondSession.releasedCount)

      // 16:9 -> 1:1 MUST rebind (stream ratio changes back to RATIO_4_3)
      controller.bindToLifecycle(
        lifecycleOwner = lifecycle,
        previewView = null,
        lensFacing = CameraLensFacing.REAR,
        aspectRatio = AspectRatioOption.RATIO_1_1,
        flashMode = FlashMode.OFF,
        zoomRatio = 1.0f,
        exposureEv = 0.0f,
      )
      assertEquals(3, provider.bindCallCount)
      assertEquals(3, provider.unbindAllCount)
      assertEquals(1, secondSession.releasedCount)
      assertEquals(AspectRatio.RATIO_4_3, provider.boundConfigs.last().streamAspectRatio)
    } finally {
      lifecycle.destroy()
    }
  }

  // -------------------------------------------------------------------------
  // 2. Hardware-Driven Exposure Compensation Controls
  // -------------------------------------------------------------------------

  @Test
  fun `exposure slider uses hardware range and step and clamps ViewModel EV updates`() = runTest {
    val harness =
      createHarness(
        exposureRange = Range(-6, 6),
        exposureStepEv = 0.25f,
      )
    try {
      harness.bindCamera()
      advanceUntilIdle()

      // Range(-6, 6) * 0.25 EV = -1.5..1.5 EV (12 intervals -> 11 intermediate steps)
      val bounds = ExposureLimits.resolve(Range(-6, 6), 0.25f)
      assertTrue(bounds.isSupported)
      assertEquals(-1.5f, bounds.minEv, 0.001f)
      assertEquals(1.5f, bounds.maxEv, 0.001f)
      assertEquals(11, bounds.sliderSteps)

      // ViewModel clamps requested EV to hardware max and snaps to step
      harness.viewModel.setExposureEv(2.0f)
      advanceUntilIdle()
      assertEquals(1.5f, harness.viewModel.uiState.value.exposureEv, 0.001f)
      assertEquals(1.5f, harness.provider.sessions.last().lastExposureEv ?: 99f, 0.001f)

      harness.viewModel.setExposureEv(-0.3f)
      advanceUntilIdle()
      assertEquals(-0.25f, harness.viewModel.uiState.value.exposureEv, 0.001f)

      // Flip camera resets EV to 0f
      harness.viewModel.toggleLensFacing()
      advanceUntilIdle()
      assertEquals(0.0f, harness.viewModel.uiState.value.exposureEv, 0.001f)

      // UI slider reflects actual hardware ProgressBarRangeInfo (-1.5..1.5, steps = 11)
      val boundState = harness.controller.bindState.value as CameraBindState.Bound
      composeTestRule.setContent {
        SheerSecondaryControlsBar(
          uiState = SheerUiState(hasCameraPermission = true, activeSecondaryPanel = SecondaryPanel.EXPOSURE, exposureEv = 0.5f),
          settings = SheerSettings(),
          bindState = boundState,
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
      composeTestRule.onNodeWithTag("secondary_ev_chip").assertIsEnabled()
      val sliderNode = composeTestRule.onNodeWithTag("exposure_slider").assertIsEnabled().fetchSemanticsNode()
      val rangeInfo: ProgressBarRangeInfo = sliderNode.config[SemanticsProperties.ProgressBarRangeInfo]
      assertEquals(-1.5f, rangeInfo.range.start, 0.001f)
      assertEquals(1.5f, rangeInfo.range.endInclusive, 0.001f)
      assertEquals(11, rangeInfo.steps)
    } finally {
      harness.close()
    }
  }

  @Test
  fun `exposure controls disable cleanly on zero, inverted, and NaN hardware ranges`() {
    assertFalse(ExposureLimits.resolve(null, 0.5f).isSupported)
    assertFalse(ExposureLimits.resolve(Range(0, 0), 0.5f).isSupported)
    assertFalse(ExposureLimits.resolve(Range(-4, 4), 0.0f).isSupported)
    assertFalse(ExposureLimits.resolve(Range(-4, 4), -0.5f).isSupported)
    assertFalse(ExposureLimits.resolve(Range(-4, 4), Float.NaN).isSupported)
    assertFalse(ExposureLimits.resolve(Range(-4, 4), Float.POSITIVE_INFINITY).isSupported)
    assertFalse(ExposureLimits.resolve(Range(Int.MIN_VALUE, Int.MAX_VALUE), Float.MAX_VALUE).isSupported)
    assertEquals(0f, ExposureLimits.clampEv(1.5f, ExposureLimits.resolve(Range(-4, 4), Float.NaN)), 0.001f)

    val nanBound =
      CameraBindState.Bound(
        minZoom = 1.0f,
        maxZoom = 4.0f,
        hasFlash = true,
        exposureRange = Range(-4, 4),
        exposureStepEv = Float.NaN,
      )
    composeTestRule.setContent {
      SheerSecondaryControlsBar(
        uiState = SheerUiState(hasCameraPermission = true, activeSecondaryPanel = SecondaryPanel.EXPOSURE, exposureEv = 1.0f),
        settings = SheerSettings(),
        bindState = nanBound,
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
    composeTestRule.onNodeWithTag("secondary_ev_chip").assertIsNotEnabled()
    composeTestRule.onNodeWithTag("exposure_slider").assertIsNotEnabled()
  }

  // -------------------------------------------------------------------------
  // 3. Front / Rear Camera Availability Check
  // -------------------------------------------------------------------------

  @Test
  fun `flip button disables and toggleLensFacing is ignored when opposite camera facing is unavailable`() = runTest {
    val harness = createHarness(availableFacings = setOf(CameraLensFacing.REAR))
    try {
      harness.bindCamera()
      advanceUntilIdle()

      val bound = harness.controller.bindState.value as CameraBindState.Bound
      assertEquals(setOf(CameraLensFacing.REAR), bound.availableLensFacings)

      // ViewModel refuses to switch to unavailable FRONT facing
      harness.viewModel.toggleLensFacing()
      advanceUntilIdle()
      assertEquals(CameraLensFacing.REAR, harness.viewModel.uiState.value.lensFacing)

      // Compose flip button is disabled on rear-only device
      composeTestRule.setContent {
        CameraScreen(
          uiState = SheerUiState(hasCameraPermission = true, lensFacing = CameraLensFacing.REAR),
          settings = SheerSettings(),
          bindState = bound,
          cameraController = harness.controller,
          onPermissionResult = {},
          onToggleFlashExpanded = {},
          onSelectFlashMode = {},
          onToggleLensFacing = {},
          onSelectPreset = {},
          onToggleSecondaryPanel = {},
          onZoomChange = {},
          onExposureChange = {},
          onTimerSelected = {},
          onAspectRatioSelected = {},
          onShutterClick = {},
          onClearStatus = {},
          onOpenCollection = {},
          onOpenGallery = {},
          onOpenSettings = {},
        )
      }
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("switch_camera_button").assertIsNotEnabled()
    } finally {
      harness.close()
    }
  }

  // -------------------------------------------------------------------------
  // 4. Per-Lens Flash State Alignment
  // -------------------------------------------------------------------------

  @Test
  fun `standalone lens with hasFlash false disables flash control even when CameraInfo reports flash`() = runTest {
    val flashlessStandalone =
      PhysicalLensInfo(
        cameraId = "aux_uw",
        role = PhysicalLensRole.ULTRAWIDE,
        label = "0.6×",
        zoomHint = 0.6f,
        hasFlash = false,
        switchStrategy = LensSwitchStrategy.CAMERA_SELECTOR,
      )
    val harness =
      createHarness(
        hasFlash = true, // Simulate CameraInfo.hasFlashUnit() returning true on standalone lens
        activeLens = flashlessStandalone,
      )
    try {
      harness.bindCamera()
      advanceUntilIdle()

      val bound = harness.controller.bindState.value as CameraBindState.Bound
      assertTrue(bound.hasFlash)
      assertFalse(bound.effectiveHasFlash)

      // Even if user previously preferred FlashMode.ON, effective flash must stay OFF and disabled
      harness.viewModel.selectFlashMode(FlashMode.ON)
      advanceUntilIdle()
      assertEquals(FlashMode.OFF, harness.viewModel.uiState.value.flashMode)
      assertFalse(harness.viewModel.uiState.value.isFlashExpanded)

      harness.viewModel.toggleFlashExpanded()
      advanceUntilIdle()
      assertFalse(harness.viewModel.uiState.value.isFlashExpanded)

      val flashState = harness.viewModel.uiState.value.effectiveFlashState(bound.effectiveHasFlash)
      assertEquals(FlashMode.OFF, flashState.effectiveMode)
      assertFalse(flashState.isControlEnabled)
      assertEquals(listOf(FlashMode.OFF), flashState.allowedModes)

      // Selecting a preset that supports flash must not re-enable flash on a flashless standalone lens
      harness.viewModel.selectPreset(SheerPresets.findById("june"))
      advanceUntilIdle()
      assertEquals(FlashMode.OFF, harness.viewModel.uiState.value.flashMode)

      // Logical sub-camera delegates to CameraInfo.hasFlashUnit()
      val logicalWithFlash =
        bound.copy(
          activeLens =
            flashlessStandalone.copy(
              switchStrategy = LensSwitchStrategy.LOGICAL_ZOOM_TARGET,
              hasFlash = false,
            ),
        )
      assertTrue(logicalWithFlash.effectiveHasFlash)
    } finally {
      harness.close()
    }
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
    availableFacings: Set<CameraLensFacing> = setOf(CameraLensFacing.REAR, CameraLensFacing.FRONT),
    hasFlash: Boolean = true,
    exposureRange: Range<Int> = Range(-4, 4),
    exposureStepEv: Float = 0.5f,
    activeLens: PhysicalLensInfo? = null,
  ): Harness {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val tempFile = File.createTempFile("sheer_hw_test_", ".preferences_pb")
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { tempFile })
    val settingsRepo = SheerSettingsRepository(dataStore)
    val galleryRepo = SheerGalleryRepository(app)
    val provider =
      FakeProviderHandle(
        availableFacings = availableFacings,
        hasFlash = hasFlash,
        exposureRange = exposureRange,
        exposureStepEv = exposureStepEv,
        activeLens = activeLens,
      )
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
    var availableFacings: Set<CameraLensFacing> = setOf(CameraLensFacing.REAR, CameraLensFacing.FRONT),
    var hasFlash: Boolean = true,
    var exposureRange: Range<Int> = Range(-4, 4),
    var exposureStepEv: Float = 0.5f,
    var activeLens: PhysicalLensInfo? = null,
  ) : CameraProviderHandle {
    var bindCallCount = 0
    var unbindAllCount = 0
    val boundConfigs = mutableListOf<CameraBindConfig>()
    val sessions = mutableListOf<FakeSessionHandle>()

    override fun hasCamera(lensFacing: CameraLensFacing): Boolean = lensFacing in availableFacings

    override fun unbindAll() {
      unbindAllCount++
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
      bindCallCount++
      boundConfigs.add(config)
      val session =
        FakeSessionHandle(
          hasFlash = hasFlash,
          exposureRange = exposureRange,
          exposureStepEv = exposureStepEv,
          activeLens = activeLens,
          previewEffectActive = usePreviewEffect,
        )
      sessions.add(session)
      return session
    }
  }

  private class FakeSessionHandle(
    override val minZoom: Float = 1.0f,
    override val maxZoom: Float = 4.0f,
    override val hasFlash: Boolean = true,
    override val exposureRange: Range<Int> = Range(-4, 4),
    override val exposureStepEv: Float = 0.5f,
    override val activeLens: PhysicalLensInfo? = null,
    override val previewEffectActive: Boolean = true,
  ) : CameraSessionHandle {
    var releasedCount = 0
    var lastExposureEv: Float? = null
    var lastFlashMode: FlashMode? = null

    override fun setFlashMode(flashMode: FlashMode) {
      lastFlashMode = flashMode
    }

    override fun setTargetRotation(rotation: Int) {}

    override fun applyZoom(zoomRatio: Float) {}

    override fun applyExposureEv(targetEv: Float) {
      lastExposureEv = targetEv
    }

    override fun setImagingProfile(profile: ImagingProfileSpec) {}

    override fun release() {
      releasedCount++
    }

    override fun takePicture(
      outputOptions: ImageCapture.OutputFileOptions,
      onSuccess: (Uri?) -> Unit,
      onError: (String) -> Unit,
    ) {
      onSuccess(null)
    }
  }
}
